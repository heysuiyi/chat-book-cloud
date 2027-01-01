package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.client.engine.request.RequestBudget;
import com.putl.agentservice.client.engine.response.ChatPreviewDecoder;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.RequiredArgsConstructor;
import online.putl.harness.ConversationStore;
import online.putl.harness.Harness;
import online.putl.harness.agent.Agent;
import online.putl.harness.agent.AgentDefinition;
import online.putl.harness.approval.ToolOutcome;
import online.putl.harness.client.TurnRequest;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.model.ModelClient;
import online.putl.harness.model.ModelOutput;
import online.putl.harness.model.ModelRequest;
import online.putl.harness.model.message.AssistantMessage;
import online.putl.harness.model.message.ResponseInfo;
import online.putl.harness.model.message.Usage;
import online.putl.harness.runtime.observation.Observation;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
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

    public record Request(ConversationStore history, String prompt, String receipt, NotebookSummary notebook,
                          AgentModelSelection selection, String approvalMode, String requestedTool) {
        @Override public String toString() { return "Request[redacted]"; }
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

    public static List<AgentMessageDO> transcript(ConversationStore history) {
        return WritingContext.messages(history.load().projection().messages());
    }

    public Turn respond(Request request, Actions actions, Output output, StreamingControl control) {
        control.throwIfCancelled();
        var workspace = new WritingWorkspace(control, actions, webSearch, DiscussionChatTask.notebookFact(request.notebook()));
        var pending = request.history().load().continuation();
        var exchange = new Exchange(request, workspace, output, control, pending.isEmpty() && request.receipt() != null);
        try (var chat = exchange.harness().conversation(request.history(), workspace)) {
            var run = new HarnessRun(control);
            if (pending.isPresent()) {
                String ref = pending.get().reference();
                if (request.receipt() == null) throw new IllegalArgumentException("请先处理待确认的操作");
                chat.recordToolResults(ref, List.of(ToolOutcome.success(0, request.receipt())));
                var settled = request.history().load().continuation().orElseThrow().turn();
                workspace.resume(settled.lastBatch().get(0).call());
                return exchange.finish(run.execute(chat.resume(ref).onProgress(exchange::deliver)));
            }
            WritingContext.compact(chat, request.history().load().projection());
            String task = request.receipt() == null ? request.prompt() : "[TOOL_RESULT 数据]\n" + request.receipt();
            var call = chat.prompt(task).approvalMode(request.approvalMode()).onProgress(exchange::deliver);
            return exchange.finish(run.execute(call));
        }
    }

    /** 每条消息独享渠道选择、预览流及工具状态，读稿或检索后的续答沿用首次选定的渠道。 */
    @RequiredArgsConstructor
    private final class Exchange {
        private final Request request;
        private final WritingWorkspace workspace;
        private final Output output;
        private final StreamingControl control;
        private final boolean legacyReceipt;
        private final AtomicReference<ModelTarget> route = new AtomicReference<>();
        private ModelReceipt total;
        private Consumer<String> preview;

        private Harness harness() {
            var builder = Harness.builder().agent(DEFINITION).workspace(WritingModules.CHAT).standardApprovals()
                    .maxTurns(8).maxToolCalls(7).maxCallsPerTurn(1).maxConflictReplans(0)
                    .contextBudget(65_536).stopOnToolFailure().model(ModelClient.of(this::generate));
            if (request.requestedTool() == null) {
                engine.budget(request.selection(), discussion.taskCode(), discussion.outputTokens())
                        .ifPresent(budget -> builder.contextBudget(Math.max(1, Math.min(65_536, budget.available())))
                                .requestBudget(budget.window(), budget.reservedOutput(), this::estimate));
            }
            return builder.build();
        }

        private Turn finish(RunResult result) {
            if (result.status() == RunResult.Status.DENIED) throw new IllegalStateException("本次操作未获授权，请检查写作权限和稿件状态");
            if (total == null && request.requestedTool() == null) {
                throw new IllegalStateException("写作任务未取得模型调用记录：" + result.status());
            }
            var outcome = result.value(WritingOutcome.class).orElse(null);
            DraftProposal proposal = null;
            var reply = switch (result.status()) {
                case COMPLETED -> workspace.answer() != null ? workspace.answer() : text(result.message());
                case NEEDS_INPUT -> {
                    try {
                        proposal = workspace.activate(result);
                        yield AgentAssistantMessage.builder().messageType(TOOL_CALL).build();
                    } catch (IllegalArgumentException invalid) {
                        // 业务校验未产生卡片，结束这次暂停，避免下一条消息被悬空的引用拦住。
                        var store = request.history();
                        try (var writer = store.acquire()) {
                            writer.commit(store.load().version(), ConversationStore.Change.append(List.of()));
                        }
                        yield text(Objects.requireNonNullElse(invalid.getMessage(), "工具请求缺少必要参数"));
                    }
                }
                case CONFLICT -> text(result.observations().stream().filter(o -> o.status() == Observation.Status.CONFLICT)
                        .map(Observation::text).findFirst().orElse("工作区已变化，请刷新后重试。"));
                case DUPLICATE_CALL -> text("这次无法继续读取稿件。你可以贴出希望讨论的段落。");
                default -> throw new IllegalStateException("写作任务未正常完成：" + result.status());
            };
            boolean read = workspace.didRead();
            if (total == null) return new Turn(new AiInvocationResult<>(reply, 0, 0, 0, null),
                    false, null, null, proposal, outcome);
            return new Turn(total.usage().withData(reply), read, workspace.draft(), total.previewMode(), proposal, outcome);
        }

        private DiscussionChatTask.Input input(TurnRequest turn, ModelRequest model) {
            var messages = WritingContext.messages(model.messages());
            if (legacyReceipt) {
                var last = messages.get(messages.size() - 1);
                last.setRole(AgentMessageRole.SYSTEM);
                last.setMessageType(TOOL_RESULT);
                last.setContent(request.receipt());
            }
            return new DiscussionChatTask.Input(messages, request.selection(),
                    route, workspace.view(turn));
        }

        private long estimate(TurnRequest turn) {
            return RequestBudget.estimate(discussion.prepare(input(turn, turn.modelInput().orElseThrow())));
        }

        private AssistantMessage generate(ModelRequest model, ModelOutput stream) {
            if (request.requestedTool() != null) {
                var call = new DraftToolCall(request.requestedTool(), null);
                return workspace.respond(AgentAssistantMessage.builder().messageType(TOOL_CALL).toolCall(call).build());
            }
            preview = output.startPreview();
            var decoder = new ChatPreviewDecoder(stream::text);
            var response = engine.execute(discussion, input(workspace.current(), model), decoder, control);
            if (response == null || response.getData() == null) {
                throw new IllegalStateException("模型未返回完整的聊天回复");
            }
            var receipt = new ModelReceipt(response.withData(null), decoder.mode());
            total = total == null ? receipt : total.combine(receipt);
            var answer = workspace.respond(response.getData());
            var target = route.get();
            var info = target == null ? ResponseInfo.unknown() : ResponseInfo.of(target.providerId(), target.modelId());
            var cache = response.getCacheUsage();
            var usage = new Usage(tokens(response.getTokenInput()), tokens(response.getTokenOutput()),
                    tokens(cache == null ? null : cache.readTokens()), tokens(cache == null ? null : cache.writeTokens()),
                    OptionalLong.empty());
            return new AssistantMessage(answer.content(), answer.stopReason(), usage, info);
        }

        private static OptionalLong tokens(Number amount) {
            return amount == null || amount.longValue() < 0 ? OptionalLong.empty() : OptionalLong.of(amount.longValue());
        }

        private void deliver(StreamDelta delta) {
            if (delta.source() == StreamDelta.Source.MODEL) preview.accept(delta.text());
            else {
                output.draftProgress(delta.text(), workspace.draft() == null ? null : workspace.draft().getTitle());
            }
        }
    }

    private static AgentAssistantMessage text(String content) {
        return AgentAssistantMessage.builder().messageType(TEXT).content(content).build();
    }

    /** 累加用量，窗口、缓存、预览都取最后一轮。模型原始命令不进入元数据。 */
    private record ModelReceipt(AiInvocationResult<Void> usage, String previewMode) {
        ModelReceipt combine(ModelReceipt last) {
            AiInvocationResult<Void> total = last.usage.withData(null);
            total.setTokenInput(sum(usage.getTokenInput(), total.getTokenInput()));
            total.setTokenOutput(sum(usage.getTokenOutput(), total.getTokenOutput()));
            total.setLatencyMs(sum(usage.getLatencyMs(), total.getLatencyMs()));
            return new ModelReceipt(total, last.previewMode);
        }
        private static Integer sum(Integer first, Integer second) {
            return first == null || second == null ? null : first + second;
        }
    }
}
