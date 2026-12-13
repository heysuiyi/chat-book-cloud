package com.putl.agentservice.runtime;

import com.putl.agentservice.client.ModelTaskGateway;
import com.putl.agentservice.client.engine.ModelTaskContext;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.Harness;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.client.StreamingModelClient;
import online.putl.harness.core.StreamDelta;

import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.INTERACTIVE_FORM;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;

final class StreamingChatLoop {
    private final ModelTaskGateway gateway;
    private final StreamingControl control;
    private final WritingAgentRuntime.ChatOutput output;
    private final ModelTaskContext.ModelTaskContextBuilder context;
    private final WritingWorkspace workspace;
    private final HarnessRun run = new HarnessRun();
    private Consumer<String> preview;
    private String previewMode;
    private AiInvocationResult<AgentAssistantMessage> reply;

    StreamingChatLoop(ModelTaskGateway gateway, StreamingControl control, WritingAgentRuntime.ChatOutput output,
                      ModelTaskContext.ModelTaskContextBuilder context, Supplier<Integer> currentDraftId,
                      Supplier<DraftDetailDTO> readDraft, WritingAgentRuntime.ChatActions actions) {
        this.gateway = gateway;
        this.control = control;
        this.output = output;
        this.context = context;
        this.workspace = new WritingWorkspace(run, currentDraftId, readDraft, actions);
    }

    WritingAgentRuntime.ChatTurn run(SceneDecision scene) {
        StreamingModelClient model = (request, emit) -> run.invoke(() -> chat(request, emit));
        // 最多两次真实请求。第三步只消费审批回执，返回 NEEDS_INPUT 或结束。
        var harness = Harness.builder().workspace(workspace).model(model).maxTurns(3).contextBudget(16_384).build();
        var result = run.execute(harness, "写作对话", new WritingStream(control, this::deliver));
        switch (result.status()) {
            case DUPLICATE_CALL -> text("这次无法继续读取稿件。你可以贴出希望讨论的段落。");
            case NEEDS_INPUT -> {
                if (workspace.proposal() == null && !INTERACTIVE_FORM.equals(reply.getData().getMessageType())) {
                    throw new IllegalStateException("未取得工具审批结果");
                }
            }
            case COMPLETED -> {
                if (workspace.rejection() != null) text(workspace.rejection());
            }
            default -> throw new IllegalStateException("写作任务未正常完成：" + result.status());
        }
        boolean read = result.observations().stream().anyMatch(item -> READ_CURRENT_DRAFT.equals(item.call().name()));
        return new WritingAgentRuntime.ChatTurn(scene, reply, read, workspace.draft(), previewMode, workspace.proposal());
    }

    private void text(String text) {
        reply.setData(AgentAssistantMessage.builder().messageType(TEXT).content(text).build());
    }

    private Decision chat(ModelRequest request, Consumer<String> emit) {
        if (request.observations().stream().anyMatch(item -> !READ_CURRENT_DRAFT.equals(item.call().name()))) {
            return workspace.afterProposal();
        }
        workspace.apply(request, context);
        preview = output.startPreview();
        var decoder = new ChatPreviewDecoder(emit);
        var previous = reply;
        reply = gateway.chat(context.build(), decoder, control);
        if (reply == null || reply.getData() == null) throw new IllegalStateException("模型未返回完整的聊天回复");
        previewMode = decoder.mode();
        if (previous != null) {
            reply.setTokenInput(sum(previous.getTokenInput(), reply.getTokenInput()));
            reply.setTokenOutput(sum(previous.getTokenOutput(), reply.getTokenOutput()));
            reply.setLatencyMs(sum(previous.getLatencyMs(), reply.getLatencyMs()));
        }
        return workspace.decide(request, reply.getData());
    }

    private void deliver(StreamDelta delta) {
        switch (delta.source()) {
            case MODEL -> preview.accept(delta.text());
            case TOOL -> output.draftProgress(delta.text(), workspace.draft() == null ? null : workspace.draft().getTitle());
        }
    }

    private static Integer sum(Integer first, Integer second) {
        return first == null || second == null ? null : first + second;
    }
}
