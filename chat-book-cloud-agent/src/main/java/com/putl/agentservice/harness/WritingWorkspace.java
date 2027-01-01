package com.putl.agentservice.harness;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.DraftReadObservation.Status;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.tool.ApprovalConflict;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import online.putl.harness.Communication;
import online.putl.harness.ContextAssembler;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.WorkspaceView;
import online.putl.harness.approval.ApprovalDecision;
import online.putl.harness.approval.PendingBatch;
import online.putl.harness.client.Decision;
import online.putl.harness.client.TurnRequest;
import online.putl.harness.core.RunResult;
import online.putl.harness.model.content.JsonObject;
import online.putl.harness.model.content.TextBlock;
import online.putl.harness.model.content.ToolCallBlock;
import online.putl.harness.model.message.AssistantMessage;
import online.putl.harness.model.message.StopReason;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.Tool;
import online.putl.harness.runtime.workspace.TextSnapshot;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;
import static com.putl.agentservice.harness.WritingModules.*;

/** 仅在一条消息内共享的运行数据和模型协议映射。 */
final class WritingWorkspace implements Communication {
    private final StreamingControl control;
    private final ChatAgent.Actions actions;
    private final WebSearch webSearch;
    private final Integer target;
    private final String notebook;
    private Tool.Call receipt;
    private WritingResources resources;
    private DraftDetailDTO draft;
    private DraftReadObservation read;
    private boolean searched;
    private PendingBatch.Command pending;
    private TurnRequest current;
    private DraftToolCall command;
    private Tool.Call currentRead;
    private AgentAssistantMessage answer;

    WritingWorkspace(StreamingControl control, ChatAgent.Actions actions, WebSearch webSearch, String notebook) {
        this.notebook = notebook;
        this.control = control;
        this.actions = actions;
        this.webSearch = webSearch;
        this.target = actions.target().get();
        this.resources = actions.resources();
    }

    void prepare(WorkspaceContext context) {
        context.communication(this);
        context.contribute(this::facts);
        context.guard(invocation -> bound());
        context.authorizingRequests(request -> {
            current = request;
            // 续推必须看见当前审批的真实回执，预算丢弃它时不能再发起相同操作。
            if (receipt != null && request.observations().stream().noneMatch(item -> receipt.equals(item.call()))) return false;
            return bound() && request.observations().stream().allMatch(item ->
                    item.status() == Observation.Status.SUCCESS
                            || (!linked() && READ.name().equals(item.call().name()) && item.status() == Observation.Status.DENIED));
        });
    }

    void resume(Tool.Call settled) { receipt = settled; }
    TurnRequest current() { return current; }
    AgentAssistantMessage answer() { return answer; }
    Optional<DraftToolCall> command(String name) {
        return Optional.ofNullable(command).filter(call -> name.equals(call.name()));
    }

    private boolean bound() {
        return Objects.equals(target, actions.target().get());
    }

    private void facts(WorkspaceView view) {
        if (!notebook.isEmpty()) view.fact("notebook", notebook);
        if (actions.projectFiles()) {
            view.fact("project-files", "本条消息已附项目资料，仅供本轮项目改稿使用。");
        }
        if (read == null) {
            view.fact("draft-state", linked() ? "当前会话已关联文章。" : "当前会话尚未关联文章。");
        }
        if (resources != null) {
            view.fact("plan-state", resources.hasPlan() ? "当前会话已保存写作计划。" : "当前会话尚无已保存的写作计划。");
            if (resources.draftState() != WritingResources.DraftState.UNBOUND) {
                view.fact("article-status", "当前文章状态为 " + resources.draftState() + "。");
            }
        }
    }

    boolean linked() {
        return target != null && target > 0;
    }

    boolean canInspect() {
        return read == null && !searched;
    }

    boolean searched() {
        return searched;
    }

    boolean hasOperations() {
        return actions.propose() != null || actions.execute() != null;
    }

    boolean available(WritingTool tool) {
        return !searched && tool.isAvailable(resources);
    }

    String targetKey() {
        var version = resources == null ? null : resources.version();
        return Objects.toString(target, "unbound") + (version == null ? "" : "/" + version.draftId() + "/" + version.versionNo());
    }
    boolean searchConfigured() { return webSearch.configured(); }

    @Override public boolean cancelled() { return control.isCancelled(); }

    Observation.Output readDraft(Tool.Call call, Consumer<String> progress) {
        currentRead = call;
        progress.accept("running");
        draft = loadDraft();
        read = excerpt(draft);
        if (resources != null) resources = resources.afterRead(draft);
        progress.accept(draft == null ? "failed" : "completed");
        return observation(read);
    }

    Tool.Result search(String query) {
        // 一旦取得外部摘要或检索失败，仅允许续答。
        searched = true;
        String result;
        try {
            var hits = webSearch.search(query);
            result = hits.isEmpty() ? "未找到匹配的网页" : JsonUtil.toJsonString(hits);
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            result = "检索服务暂不可用";
        }
        return Tool.Result.next(new Observation.Output(result));
    }

    private DraftDetailDTO loadDraft() {
        if (!bound()) throw new IllegalStateException("会话关联稿件已变化，请重新读取");
        var loaded = actions.read().get();
        if (!bound() || (loaded != null && !target.equals(loaded.getDraftId()))) {
            throw new IllegalStateException("会话关联稿件已变化，请重新读取");
        }
        return loaded;
    }

    private static List<Tool.Spec> visibleTools(TurnRequest request) {
        var sent = request.modelInput().orElseThrow().tools();
        return request.tools().stream().filter(spec -> sent.stream().anyMatch(t -> t.name().equals(spec.name()))).toList();
    }

    DiscussionChatTask.View view(TurnRequest request) {
        var facts = new ArrayList<String>();
        var instructions = new ArrayList<String>();
        for (var block : request.messages()) {
            if (block.kind() == ContextAssembler.Kind.INSTRUCTION) {
                instructions.add(block.text());
            } else if (block.source().startsWith("@fact/")) {
                facts.add(block.text());
            }
        }
        var visible = visibleTools(request);
        var tools = visible.stream().filter(spec -> !READ.equals(spec)).toList();
        var internalRead = visible.contains(READ) ? READ : null;
        DraftReadObservation selected = null;
        for (var item : request.observations()) {
            if (item.call().equals(currentRead) || (!linked() && READ.name().equals(item.call().name())
                    && item.status() == Observation.Status.DENIED)) selected = checkedRead(item);
            if (SEARCH.name().equals(item.call().name())) facts.add("网页搜索摘要（未读取原文）：\n" + item.text());
        }
        String prompt = instructions.isEmpty() ? null : String.join("\n\n", instructions);
        return new DiscussionChatTask.View(prompt, List.copyOf(facts), tools, selected,
                internalRead, resources != null && resources.hasPlan(), searched);
    }

    // 模型协议只持有调用名和关联 ID。含正文的业务参数由 Tool.prepared 在本次授权内捕获。
    AssistantMessage respond(AgentAssistantMessage message) {
        answer = null;
        command = null;
        if (searched) {
            return AssistantMessage.text(TEXT.equals(message.getMessageType())
                    ? Objects.toString(message.getContent(), "") : "本轮检索后未能形成有效回答，请重试。");
        }
        if (READ_CURRENT_DRAFT.equals(message.getMessageType())) {
            if (!canInspect() || (linked() && !visibleTools(current).contains(READ)) || current.observations().stream().anyMatch(o ->
                    READ.name().equals(o.call().name()) && o.status() == Observation.Status.DENIED)) {
                return AssistantMessage.text("这次无法继续读取稿件。你可以贴出希望讨论的段落。");
            }
            return invoke(READ.name());
        }
        var call = switch (Objects.toString(message.getMessageType(), "")) {
            case TOOL_CALL -> message.getToolCall();
            case PROJECT_CANDIDATE -> new DraftToolCall(WritingTool.PROJECT_REVISION.id(), actions.instruction());
            default -> null;
        };
        if (call == null) {
            answer = message;
            return AssistantMessage.text(Objects.toString(message.getContent(), ""));
        }
        if (READ.name().equals(call.name()) || visibleTools(current).stream().noneMatch(t -> t.name().equals(call.name()))) {
            return AssistantMessage.text("当前会话的资源状态不支持此工具");
        }
        if (SEARCH.name().equals(call.name()) && (current.turn() != 1 || !WebSearch.validQuery(call.instruction()))) {
            return AssistantMessage.text("未能生成有效的公开检索词，请补充要查询的主题。");
        }
        command = call;
        return invoke(call.name());
    }

    private AssistantMessage invoke(String name) {
        // 预览使用第 0 个文本块。提案尚未执行，历史中不保留模型预告的成功描述。
        return new AssistantMessage(List.of(TextBlock.of(""), new ToolCallBlock(UUID.randomUUID().toString(), name, JsonObject.empty())),
                StopReason.TOOL_USE);
    }

    // 手动模式只在内存中暂存原命令。任务取消、交付失败或引用不匹配都不会创建可确认的审批。
    @Override
    public Optional<String> deferTools(PendingBatch batch) {
        if (pending != null || actions.propose() == null || batch.items().size() != 1 || cancelled()) return Optional.empty();
        var item = batch.items().get(0);
        if (item.index() != 0 || item.decision() != ApprovalDecision.PENDING) return Optional.empty();
        pending = item.command().orElseThrow();
        return Optional.of(pending.call().id());
    }

    DraftProposal activate(RunResult result) {
        var saved = pending;
        pending = null;
        control.throwIfCancelled();
        if (result.status() != RunResult.Status.NEEDS_INPUT || saved == null || !bound()
                || result.pauseReference().filter(saved.call().id()::equals).isEmpty()
                || !available(WritingTool.require(saved.call().name()))
                || saved.target().filter(targetKey()::equals).isEmpty()) {
            throw new IllegalStateException("审批与当前会话不匹配，请重新读取");
        }
        var proposal = actions.propose().apply(saved.input(DraftToolCall.class).orElseThrow(), resources.version());
        control.throwIfCancelled();
        if (proposal == null || !saved.call().name().equals(proposal.tool()) || !StringUtils.hasText(proposal.approvalId())
                || !bound()) throw new IllegalStateException("未取得匹配的工具审批结果");
        return proposal;
    }

    Tool.Result execute(DraftToolCall call) {
        if (actions.execute() == null || !bound()) return Tool.Result.denied();
        control.throwIfCancelled();
        try {
            var outcome = actions.execute().apply(call, resources.version());
            if (!outcome.tool().matches(call.name())) throw new IllegalStateException("工具回执不匹配");
            return Tool.Result.complete(new Decision.Finish(outcome.summary()).withValue(outcome));
        } catch (ApprovalConflict conflict) {
            return Tool.Result.conflict(conflict.getMessage());
        } catch (IllegalArgumentException invalid) {
            return Tool.Result.complete(new Decision.Finish(Objects.requireNonNullElse(invalid.getMessage(), "工具请求缺少必要参数")));
        }
    }

    DraftDetailDTO draft() { return draft; }
    boolean didRead() { return currentRead != null; }

    // 网关使用结构化 DTO，只允许转发 Harness 本轮实际选入的同版、同范围正文。
    private DraftReadObservation checkedRead(Observation selected) {
        // 未关联稿件时没有注册读取工具，模型擅自请求读取只会收到不可用回执。
        if (selected.status() == Observation.Status.DENIED) return excerpt(null);
        var expected = observation(read);
        if (!read.equals(excerpt(draft))
                || !expected.evidence().equals(selected.evidence()) || !expected.text().equals(selected.text())) {
            throw new IllegalStateException("稿件摘录或版本已变化，请重新读取");
        }
        return read;
    }

    static DraftReadObservation excerpt(DraftDetailDTO draft) {
        if (draft == null) {
            return new DraftReadObservation(Status.UNAVAILABLE, null, null, null, null, null, 0, 0);
        }
        String content = Objects.toString(draft.getContent(), "");
        var part = TextSnapshot.Excerpt.slice(content, 0, null, 12_000);
        Status status = part.end() == content.length() ? Status.FOUND : Status.PARTIAL;
        return new DraftReadObservation(status, draft.getDraftId(), draft.getCurrentVersionNo(), draft.getTitle(),
                draft.getSummary(), part.text(), part.start(), part.end());
    }

    private static Observation.Output observation(DraftReadObservation read) {
        String text = Objects.toString(read.excerpt(), "");
        if (text.isEmpty() || read.draftId() == null || read.versionNo() == null) return new Observation.Output(text);
        var evidence = new TextEvidence("draft/" + read.draftId(), read.versionNo().toString(), "text",
                read.startOffset(), read.endOffset(), 0);
        return new Observation.Output(text, List.of(evidence));
    }
}
