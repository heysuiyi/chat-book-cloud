package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.RequiredArgsConstructor;
import online.putl.harness.Harness;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.client.StreamingModelClient;
import online.putl.harness.core.StreamDelta;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;

@Component
@RequiredArgsConstructor
public final class ChatAgent {
    private final ModelTaskExecutor engine;
    private final DiscussionChatTask discussion;

    public record Request(List<AgentMessageDO> messages, NotebookSummary notebook, AgentModelSelection selection) {}

    public record Actions(Supplier<Integer> target, Supplier<DraftDetailDTO> read, WritingResources resources,
                          String instruction, Function<DraftToolCall, DraftProposal> propose) {}

    public interface Output {
        Consumer<String> startPreview();
        default void draftProgress(String status, String title) {}
    }

    public record Turn(AiInvocationResult<AgentAssistantMessage> reply, boolean draftRead, DraftDetailDTO draft,
                       String previewMode, DraftProposal proposal) {}

    public Turn respond(Request request, Actions actions, Output output, StreamingControl control) {
        return new Exchange(request, actions, output, control).run();
    }

    /** 每条消息独享渠道选择、预览流及工具状态，读稿后的续答沿用首次选定的渠道。 */
    private final class Exchange implements StreamingModelClient {
        private final Request request;
        private final Output output;
        private final StreamingControl control;
        private final HarnessRun run;
        private final WritingWorkspace workspace;
        private final AtomicReference<ModelTarget> route = new AtomicReference<>();
        private AiInvocationResult<AgentAssistantMessage> reply;
        private Consumer<String> preview;
        private String previewMode;

        Exchange(Request request, Actions actions, Output output, StreamingControl control) {
            this.request = request;
            this.output = output;
            this.control = control;
            this.run = new HarnessRun(control, this::deliver);
            this.workspace = new WritingWorkspace(run, actions);
        }

        Turn run() {
            // 两次模型决策，外加一次本地审批回执。回执不得再次发送给模型。
            var agent = Harness.builder().workspace(workspace).model(this).maxTurns(3).contextBudget(16_384).build();
            var result = run.execute(agent, "写作对话");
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
            boolean read = result.observations().stream().anyMatch(o -> READ_CURRENT_DRAFT.equals(o.call().name()));
            return new Turn(reply, read, workspace.draft(), previewMode, workspace.proposal());
        }

        @Override
        public Decision stream(ModelRequest turn, Consumer<String> emit) {
            return run.invoke(() -> {
                if (workspace.awaitingReceipt()) return workspace.afterProposal();
                var input = new DiscussionChatTask.Input(request.messages(), request.notebook(), request.selection(),
                        route, workspace.view(turn));
                preview = output.startPreview();
                var decoder = new ChatPreviewDecoder(emit);
                var response = engine.execute(discussion, input, decoder, control);
                if (response == null || response.getData() == null) {
                    throw new IllegalStateException("模型未返回完整的聊天回复");
                }
                previewMode = decoder.mode();
                reply = combine(reply, response);
                return workspace.decide(turn, reply.getData());
            });
        }

        private void deliver(StreamDelta delta) {
            switch (delta.source()) {
                case MODEL -> preview.accept(delta.text());
                case TOOL -> output.draftProgress(delta.text(), workspace.draft() == null ? null : workspace.draft().getTitle());
            }
        }

        private void text(String text) {
            reply.setData(AgentAssistantMessage.builder().messageType(TEXT).content(text).build());
        }
    }

    private static <T> AiInvocationResult<T> combine(AiInvocationResult<T> first, AiInvocationResult<T> last) {
        if (first == null) return last;
        return new AiInvocationResult<>(last.getData(), sum(first.getTokenInput(), last.getTokenInput()),
                sum(first.getTokenOutput(), last.getTokenOutput()), sum(first.getLatencyMs(), last.getLatencyMs()),
                last.getModel(), last.getContextUsage(), last.getCacheUsage());
    }

    private static Integer sum(Integer first, Integer second) {
        return first == null || second == null ? null : first + second;
    }
}
