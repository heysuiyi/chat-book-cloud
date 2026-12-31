package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.workspace.WritingPermissions;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.RequiredArgsConstructor;
import online.putl.harness.Harness;
import online.putl.harness.agent.Agent;
import online.putl.harness.agent.AgentDefinition;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.client.StreamingModelClient;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.runtime.observation.Observation;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;

@Agent("writing")
@Component
@RequiredArgsConstructor
public final class ChatAgent {
    private static final AgentDefinition DEFINITION = AgentDefinition.from(ChatAgent.class);

    private final ModelTaskExecutor engine;
    private final DiscussionChatTask discussion;
    private final WebSearch webSearch;

    public record Request(List<AgentMessageDO> messages, NotebookSummary notebook, AgentModelSelection selection,
                          String approvalMode, String requestedTool) {
        public Request(List<AgentMessageDO> messages, NotebookSummary notebook, AgentModelSelection selection) {
            this(messages, notebook, selection, WritingPermissions.MANUAL, null);
        }
    }

    public record Actions(Supplier<Integer> target, Supplier<DraftDetailDTO> read, WritingResources resources,
                          String instruction, BiFunction<DraftToolCall, DraftVersion, DraftProposal> propose,
                          BiFunction<DraftToolCall, DraftVersion, WritingOutcome> execute, boolean projectFiles) {
        public Actions(Supplier<Integer> target, Supplier<DraftDetailDTO> read, WritingResources resources,
                       String instruction, BiFunction<DraftToolCall, DraftVersion, DraftProposal> propose) {
            this(target, read, resources, instruction, propose, null, false);
        }
    }

    public interface Output {
        Consumer<String> startPreview();
        default void draftProgress(String status, String title) {}
    }

    public record Turn(AiInvocationResult<AgentAssistantMessage> reply, boolean draftRead, DraftDetailDTO draft,
                       String previewMode, DraftProposal proposal, WritingOutcome outcome) {}

    public Turn respond(Request request, Actions actions, Output output, StreamingControl control) {
        return new Exchange(request, actions, output, control).run();
    }

    /** 每条消息独享渠道选择、预览流及工具状态，读稿或检索后的续答沿用首次选定的渠道。 */
    private final class Exchange implements StreamingModelClient {
        private final Request request;
        private final Output output;
        private final StreamingControl control;
        private final WritingWorkspace workspace;
        private final AtomicReference<ModelTarget> route = new AtomicReference<>();
        private Consumer<String> preview;

        Exchange(Request request, Actions actions, Output output, StreamingControl control) {
            this.request = request;
            this.output = output;
            this.control = control;
            this.workspace = new WritingWorkspace(new HarnessRun(control, this::deliver), actions, webSearch);
        }

        Turn run() {
            control.throwIfCancelled();
            var builder = Harness.builder().agent(DEFINITION).workspace(WritingModules.CHAT).standardApprovals()
                    .maxTurns(2).maxToolCalls(2).maxCallsPerTurn(1).maxConflictReplans(0)
                    .contextBudget(16_384).stopOnToolFailure();
            if (request.requestedTool() == null) {
                builder.model(this);
                engine.budget(request.selection(), discussion.taskCode(), discussion.outputTokens())
                        .ifPresent(budget -> builder.requestBudget(budget.window(), budget.reservedOutput(), this::estimate));
            } else {
                // 菜单提供确定的动作意图，仍经过同一份工具目录、授权和执行前审批。
                var call = new DraftToolCall(request.requestedTool(), null);
                builder.model(turn -> workspace.decide(turn, AgentAssistantMessage.builder()
                        .messageType(TOOL_CALL).toolCall(call).build()));
            }
            var result = HarnessRun.chat(builder.build(), workspace, request.approvalMode());
            if (result.status() == RunResult.Status.DENIED) throw new IllegalStateException("本次操作未获授权，请检查写作权限和稿件状态");
            var total = result.metadata(Call.class).stream().reduce(Call::combine).orElse(null);
            if (total == null && request.requestedTool() == null) {
                throw new IllegalStateException("写作任务未取得模型调用记录：" + result.status());
            }
            var outcome = result.value(WritingOutcome.class).orElse(null);
            DraftProposal proposal = null;
            var reply = switch (result.status()) {
                case COMPLETED -> outcome == null ? result.value(AgentAssistantMessage.class).orElseThrow()
                        : AgentAssistantMessage.builder().messageType(TEXT).content(outcome.summary()).build();
                case NEEDS_INPUT -> {
                    if (result.pauseReference().isEmpty()) yield waiting(total);
                    try {
                        proposal = workspace.activate(result);
                        yield AgentAssistantMessage.builder().messageType(TOOL_CALL).build();
                    } catch (IllegalArgumentException invalid) {
                        yield AgentAssistantMessage.builder().messageType(TEXT)
                                .content(Objects.requireNonNullElse(invalid.getMessage(), "工具请求缺少必要参数")).build();
                    }
                }
                case CONFLICT -> AgentAssistantMessage.builder().messageType(TEXT)
                        .content(result.observations().stream().filter(o -> o.status() == Observation.Status.CONFLICT)
                                .map(Observation::text).findFirst().orElse("工作区已变化，请刷新后重试。")).build();
                case DUPLICATE_CALL -> AgentAssistantMessage.builder().messageType(TEXT)
                        .content("这次无法继续读取稿件。你可以贴出希望讨论的段落。").build();
                default -> throw new IllegalStateException("写作任务未正常完成：" + result.status());
            };
            boolean read = result.observations().stream().anyMatch(o -> READ_CURRENT_DRAFT.equals(o.call().name()));
            if (total == null) return new Turn(new AiInvocationResult<>(reply, null, null, null, null),
                    false, null, null, proposal, outcome);
            return new Turn(total.reply(reply), read, workspace.draft(), total.previewMode(), proposal, outcome);
        }

        private AgentAssistantMessage waiting(Call last) {
            if (last == null || last.waiting() == null || !INTERACTIVE_FORM.equals(last.waiting().getMessageType())) {
                throw new IllegalStateException("未取得交互问题");
            }
            return last.waiting();
        }

        private DiscussionChatTask.Input input(ModelRequest turn) {
            return new DiscussionChatTask.Input(request.messages(), request.notebook(), request.selection(),
                    route, workspace.view(turn));
        }

        private long estimate(ModelRequest turn) {
            return RequestBudget.estimate(discussion.prepare(input(turn)));
        }

        @Override
        public Decision stream(ModelRequest turn, Consumer<String> emit) {
            var input = input(turn);
            preview = output.startPreview();
            var decoder = new ChatPreviewDecoder(emit);
            var response = engine.execute(discussion, input, decoder, control);
            if (response == null || response.getData() == null) {
                throw new IllegalStateException("模型未返回完整的聊天回复");
            }
            var decision = workspace.decide(turn, response.getData());
            return decision.withMetadata(Call.from(response, decoder.mode(), decision));
        }

        private void deliver(StreamDelta delta) {
            switch (delta.source()) {
                case MODEL -> preview.accept(delta.text());
                case TOOL -> output.draftProgress(delta.text(), workspace.draft() == null ? null : workspace.draft().getTitle());
            }
        }
    }

    /** 用量随真实模型调用累计。待确认时只保留展示内容，工具私有参数不进入元数据。 */
    private record Call(Integer input, Integer output, Integer latency, String model, AiInvocationResult.ContextUsage window,
                        AiInvocationResult.CacheUsage cache, String previewMode, AgentAssistantMessage waiting) {
        static Call from(AiInvocationResult<AgentAssistantMessage> reply, String mode, Decision decision) {
            var message = reply.getData();
            AgentAssistantMessage waiting = null;
            if (decision instanceof Decision.Ask) {
                waiting = AgentAssistantMessage.builder().messageType(message.getMessageType()).content(message.getContent())
                        .payload(message.getPayload()).updateNotebook(message.isUpdateNotebook()).build();
            }
            return new Call(reply.getTokenInput(), reply.getTokenOutput(), reply.getLatencyMs(), reply.getModel(),
                    reply.getContextUsage(), reply.getCacheUsage(), mode, waiting);
        }

        Call combine(Call last) {
            return new Call(sum(input, last.input), sum(output, last.output), sum(latency, last.latency),
                    last.model, last.window, last.cache, last.previewMode, last.waiting);
        }

        private static Integer sum(Integer first, Integer second) {
            return first == null || second == null ? null : first + second;
        }

        AiInvocationResult<AgentAssistantMessage> reply(AgentAssistantMessage message) {
            return new AiInvocationResult<>(message, input, output, latency, model, window, cache);
        }
    }
}
