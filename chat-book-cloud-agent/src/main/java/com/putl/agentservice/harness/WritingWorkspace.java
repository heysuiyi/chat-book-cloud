package com.putl.agentservice.harness;

import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.DraftReadObservation.Status;
import com.putl.agentservice.tool.ApprovalConflict;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import online.putl.harness.Communication;
import online.putl.harness.ContextAssembler.Block;
import online.putl.harness.Role;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.approval.ApprovalDecision;
import online.putl.harness.approval.PendingBatch;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.core.RunResult;
import online.putl.harness.core.StreamDelta;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.Tool;
import online.putl.harness.runtime.workspace.TextSnapshot;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;
import static com.putl.agentservice.harness.WritingModules.*;

/** 仅在一条消息内共享的运行数据和模型协议映射。 */
final class WritingWorkspace implements Communication {
    private final HarnessRun run;
    private final ChatAgent.Actions actions;
    private final WebSearch webSearch;
    private final Integer target;
    private WritingResources resources;
    private DraftDetailDTO draft;
    private DraftReadObservation read;
    private boolean searched;
    private Pending pending;
    private record Pending(String reference, DraftToolCall call, WritingResources.DraftVersion version) {}

    WritingWorkspace(HarnessRun run, ChatAgent.Actions actions, WebSearch webSearch) {
        this.run = run;
        this.actions = actions;
        this.webSearch = webSearch;
        this.target = actions.target().get();
        this.resources = actions.resources();
    }

    void prepare(WorkspaceContext context) {
        context.communication(this);
        context.data((view, role, task) -> facts());
        context.authorizingRequests(request -> bound() && request.observations().stream().allMatch(item ->
                item.status() == Observation.Status.SUCCESS
                        || (!linked() && item.call().equals(READ_ONCE) && item.status() == Observation.Status.DENIED)));
    }

    private boolean bound() {
        return Objects.equals(target, actions.target().get());
    }

    private List<Block> facts() {
        var facts = new ArrayList<Block>();
        if (actions.projectFiles()) {
            facts.add(Block.data("project-files", "本条消息已附项目资料，仅供本轮项目改稿使用。", 0, true));
        }
        if (read == null) {
            String state = linked() ? "当前会话已关联文章。" : "当前会话尚未关联文章。";
            facts.add(Block.data("draft-state", state, 0, true));
        }
        if (resources != null) {
            String plan = resources.hasPlan() ? "当前会话已保存写作计划。" : "当前会话尚无已保存的写作计划。";
            facts.add(Block.data("plan-state", plan, 0, true));
            if (resources.draftState() != WritingResources.DraftState.UNBOUND) {
                facts.add(Block.data("article-status", "当前文章状态为 " + resources.draftState() + "。", 0, true));
            }
        }
        return facts;
    }

    boolean linked() {
        return target != null && target > 0;
    }

    boolean canInspect() {
        return read == null && !searched && bound();
    }

    boolean searched() {
        return searched;
    }

    boolean hasOperations() {
        return actions.propose() != null || actions.execute() != null;
    }

    boolean available(WritingTool tool) {
        return !searched && bound() && tool.isAvailable(resources);
    }

    String targetKey() { return Objects.toString(target, "unbound"); }
    boolean searchConfigured() { return webSearch.configured(); }

    @Override public boolean cancelled() { return run.cancelled(); }
    @Override public void progress(Role actor, StreamDelta delta) { run.progress(actor, delta); }

    Observation.Output readDraft(Consumer<String> progress) {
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

    DiscussionChatTask.View view(ModelRequest request) {
        var facts = new ArrayList<String>();
        for (var block : request.messages()) {
            if ("plan-state".equals(block.source()) || "project-files".equals(block.source())
                    || "article-status".equals(block.source())
                    || ("draft-state".equals(block.source()) && read == null)) {
                facts.add(block.text());
            }
        }
        var tools = request.tools().stream().filter(spec -> !READ.equals(spec)).map(HarnessRun::describe).toList();
        var internalRead = request.tools().contains(READ) ? HarnessRun.describe(READ) : null;
        DraftReadObservation selected = null;
        for (var item : request.observations()) {
            if (item.call().equals(READ_ONCE)) selected = checkedRead(item);
            if (item.call().equals(SEARCH_ONCE)) facts.add("网页搜索摘要（未读取原文）：\n" + item.text());
        }
        return new DiscussionChatTask.View(HarnessRun.instructions(request), List.copyOf(facts), tools, selected,
                internalRead, resources != null && resources.hasPlan(), searched);
    }

    Decision decide(ModelRequest request, AgentAssistantMessage message) {
        if (searched) {
            if (!TEXT.equals(message.getMessageType())) return rejection("本轮检索后未能形成有效回答，请重试。");
            // 检索续答只交付正文，网页摘要不能触发会话偏好更新。
            return new Decision.Finish("").withValue(AgentAssistantMessage.builder()
                    .messageType(TEXT).content(message.getContent()).build());
        }
        if (READ_CURRENT_DRAFT.equals(message.getMessageType())) return new Decision.Use(READ_ONCE);
        if (INTERACTIVE_FORM.equals(message.getMessageType())) {
            String question = Objects.toString(message.getContent(), "").strip();
            return new Decision.Ask(question.isEmpty() ? "请补充写作要求" : question);
        }
        var call = switch (Objects.toString(message.getMessageType(), "")) {
            case TOOL_CALL -> message.getToolCall();
            case PROJECT_CANDIDATE -> new DraftToolCall(WritingTool.PROJECT_REVISION.id(),
                    actions.instruction());
            default -> null;
        };
        if (call == null) return new Decision.Finish("").withValue(message);
        if (READ.name().equals(call.name()) || request.tools().stream().noneMatch(t -> t.name().equals(call.name()))) {
            return rejection("当前会话的资源状态不支持此工具");
        }
        if (SEARCH.name().equals(call.name())) {
            if (request.turn() != 1 || !WebSearch.validQuery(call.instruction())) {
                return rejection("未能生成有效的公开检索词，请补充要查询的主题。");
            }
            return new Decision.Use(SEARCH_ONCE).withInput(call.instruction().strip());
        }
        return new Decision.Use(new Tool.Call("writing-" + request.turn(), call.name(), Map.of())).withInput(call);
    }

    // 手动模式只在内存中暂存原命令。任务取消、交付失败或引用不匹配都不会创建可确认的审批。
    @Override
    public Optional<String> deferTools(PendingBatch batch) {
        if (pending != null || actions.propose() == null || batch.items().size() != 1 || cancelled()) return Optional.empty();
        var item = batch.items().get(0);
        if (item.index() != 0 || item.decision() != ApprovalDecision.PENDING) return Optional.empty();
        var command = item.command().orElseThrow();
        var call = command.input(DraftToolCall.class).orElseThrow();
        if (!command.call().name().equals(call.name()) || command.target().filter(targetKey()::equals).isEmpty()
                || !available(WritingTool.require(call.name()))) return Optional.empty();
        pending = new Pending(UUID.randomUUID().toString(), call, resources.version());
        return Optional.of(pending.reference());
    }

    DraftProposal activate(RunResult result) {
        var saved = pending;
        pending = null;
        run.control().throwIfCancelled();
        if (result.status() != RunResult.Status.NEEDS_INPUT || saved == null
                || result.pauseReference().filter(saved.reference()::equals).isEmpty()
                || !available(WritingTool.require(saved.call().name()))
                || !Objects.equals(saved.version(), resources.version())) {
            throw new IllegalStateException("审批与当前会话不匹配，请重新读取");
        }
        var proposal = actions.propose().apply(saved.call(), saved.version());
        run.control().throwIfCancelled();
        if (proposal == null || !saved.call().name().equals(proposal.tool()) || !StringUtils.hasText(proposal.approvalId())
                || !bound()) throw new IllegalStateException("未取得匹配的工具审批结果");
        return proposal;
    }

    Tool.Result execute(DraftToolCall call) {
        if (actions.execute() == null || !available(WritingTool.require(call.name()))) return Tool.Result.denied();
        run.control().throwIfCancelled();
        try {
            var outcome = actions.execute().apply(call, resources.version());
            if (!outcome.tool().matches(call.name())) throw new IllegalStateException("工具回执不匹配");
            return Tool.Result.complete(new Decision.Finish("").withValue(outcome));
        } catch (ApprovalConflict conflict) {
            return Tool.Result.conflict(conflict.getMessage());
        } catch (IllegalArgumentException invalid) {
            return Tool.Result.complete(rejection(Objects.requireNonNullElse(invalid.getMessage(), "工具请求缺少必要参数")));
        }
    }

    private static Decision.Finish rejection(String reason) {
        return new Decision.Finish("").withValue(AgentAssistantMessage.builder().messageType(TEXT).content(reason).build());
    }

    DraftDetailDTO draft() { return draft; }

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
