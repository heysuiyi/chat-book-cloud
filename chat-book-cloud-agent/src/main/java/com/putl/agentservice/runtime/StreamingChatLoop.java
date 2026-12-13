package com.putl.agentservice.runtime;

import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.client.Decision;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.Tool;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;

/** 一次聊天允许一次内部读稿。其他工具请求作为完整消息交给原有审批流程。 */
final class StreamingChatLoop {
    private static final Tool.Spec READ = new Tool.Spec(READ_CURRENT_DRAFT, "读取当前会话的稿件", Map.of());
    private static final Tool.Call READ_ONCE = new Tool.Call(READ.name(), READ.name(), Map.of());
    private static final String READ_INSTRUCTIONS = """
            仅当回答用户的稿件问题需要参考原文时，可先请求一次内部只读摘录。
            此时只输出 <agent_final>{"messageType":"%s"}</agent_final>，省略预览和其他字段。
            用户要求显式查看稿件或执行操作时，仍按工具目录发起审批。
            """.formatted(READ.name());

    private final ModelTaskGateway gateway;
    private final StreamingControl control;
    private final WritingAgentRuntime.ChatOutput output;
    private Consumer<String> preview;
    private String previewMode;
    private DraftDetailDTO draft;
    private DraftReadObservation read;
    private AiInvocationResult<AgentAssistantMessage> reply;

    StreamingChatLoop(ModelTaskGateway gateway, StreamingControl control, WritingAgentRuntime.ChatOutput output) {
        this.gateway = gateway;
        this.control = control;
        this.output = output;
    }

    WritingAgentRuntime.ChatTurn run(SceneDecision scene, ModelTaskContext.ModelTaskContextBuilder context,
                                     Supplier<Integer> currentDraftId, Supplier<DraftDetailDTO> readDraft) {
        var stream = new WritingStream(control, this::deliver);
        var result = stream.run("写作对话", 2,
                (workspace, run) -> bindReader(workspace, run, currentDraftId, readDraft),
                (request, emit) -> {
                    context.runtimeInstructions(request.tools().contains(READ) ? READ_INSTRUCTIONS : null);
                    if (!request.observations().isEmpty()) {
                        context.draftReadObservation(checkedRead(request.observations().get(0)));
                    }
                    return chat(context.build(), emit);
                });
        if (result.status() == RunResult.Status.DUPLICATE_CALL) {
            reply.setData(AgentAssistantMessage.builder().messageType(TEXT)
                    .content("这次无法继续读取稿件。你可以贴出希望讨论的段落。").build());
        }
        return new WritingAgentRuntime.ChatTurn(scene, reply, !result.observations().isEmpty(), draft, previewMode);
    }

    private void bindReader(WorkspaceContext workspace, HarnessRun run, Supplier<Integer> currentDraftId,
                            Supplier<DraftDetailDTO> readDraft) {
        Integer target = currentDraftId.get();
        if (target == null || target <= 0) return;

        // 首轮锁定会话目标。执行前 Harness 会再次获取视图，续轮发送摘录前还须复核绑定。
        workspace.contribute(view -> {
            Integer current = currentDraftId.get();
            if (read != null || current == null) view.disable(READ.name());
            else view.target(READ.name(), current.toString());
        });
        workspace.authorizingRequests(request -> target.equals(currentDraftId.get())
                && request.observations().stream().allMatch(item -> item.status() == Observation.Status.SUCCESS));
        Tool.StreamingHandler reader = (invocation, progress) -> {
            progress.accept("running");
            draft = run.invoke(() -> {
                if (!target.equals(currentDraftId.get())) throw new IllegalStateException("会话关联稿件已变化，请重新读取");
                var loaded = readDraft.get();
                if (!target.equals(currentDraftId.get()) || (loaded != null && !target.equals(loaded.getDraftId()))) {
                    throw new IllegalStateException("会话关联稿件已变化，请重新读取");
                }
                return loaded;
            });
            read = DraftReadObservation.from(draft);
            progress.accept(draft == null ? "failed" : "completed");
            return observation(read);
        };
        workspace.tool(new Tool(READ, invocation -> true, reader));
    }

    private Decision chat(ModelTaskContext context, Consumer<String> emit) {
        preview = output.startPreview();
        var decoder = new ChatPreviewDecoder(emit);
        var previous = reply;
        reply = gateway.chat(context, decoder, control);
        if (reply == null || reply.getData() == null) throw new IllegalStateException("模型未返回完整的聊天回复");
        previewMode = decoder.mode();
        if (previous != null) {
            reply.setTokenInput(sum(previous.getTokenInput(), reply.getTokenInput()));
            reply.setTokenOutput(sum(previous.getTokenOutput(), reply.getTokenOutput()));
            reply.setLatencyMs(sum(previous.getLatencyMs(), reply.getLatencyMs()));
        }
        var message = reply.getData();
        if (READ_CURRENT_DRAFT.equals(message.getMessageType())) return new Decision.Use(READ_ONCE);
        return new Decision.Finish(Objects.toString(message.getContent(), ""));
    }

    private void deliver(StreamDelta delta) {
        switch (delta.source()) {
            case MODEL -> preview.accept(delta.text());
            case TOOL -> output.draftProgress(delta.text(), draft == null ? null : draft.getTitle());
        }
    }

    // 网关使用结构化 DTO，只允许转发 Harness 本轮实际选入的同版、同范围正文。
    private DraftReadObservation checkedRead(Observation selected) {
        // 未关联稿件时没有注册读取工具，模型擅自请求读取只会收到不可用回执。
        if (selected.status() == Observation.Status.DENIED) return DraftReadObservation.from(null);
        var expected = observation(read);
        if (!read.equals(DraftReadObservation.from(draft))
                || !expected.evidence().equals(selected.evidence()) || !expected.text().equals(selected.text())) {
            throw new IllegalStateException("稿件摘录或版本已变化，请重新读取");
        }
        return read;
    }

    private static Observation.Output observation(DraftReadObservation read) {
        String text = Objects.toString(read.excerpt(), "");
        if (text.isEmpty() || read.draftId() == null || read.versionNo() == null) return new Observation.Output(text);
        var evidence = new TextEvidence("draft/" + read.draftId(), read.versionNo().toString(), "text",
                read.startOffset(), read.endOffset(), 0);
        return new Observation.Output(text, List.of(evidence));
    }

    private static Integer sum(Integer first, Integer second) {
        return first == null || second == null ? null : first + second;
    }
}
