package com.putl.agentservice.harness;

import com.putl.agentservice.client.task.DiscussionChatTask;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftReadObservation;
import com.putl.agentservice.model.vo.DraftReadObservation.Status;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import online.putl.harness.ContextAssembler.Block;
import online.putl.harness.Workspace;
import online.putl.harness.WorkspaceContext;
import online.putl.harness.client.Decision;
import online.putl.harness.client.ModelRequest;
import online.putl.harness.runtime.observation.Observation;
import online.putl.harness.runtime.observation.TextEvidence;
import online.putl.harness.runtime.tool.Tool;
import online.putl.harness.runtime.workspace.TextSnapshot;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.INTERACTIVE_FORM;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.PROJECT_CANDIDATE;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TOOL_CALL;

/** 每条聊天消息打开一个工作区。模型可以读取当前稿件或申请审批，不能直接写入。 */
final class WritingWorkspace implements Workspace {
    private static final Tool.Spec READ = new Tool.Spec(READ_CURRENT_DRAFT, "读取当前会话的稿件", Map.of());
    private static final Tool.Call READ_ONCE = new Tool.Call(READ.name(), READ.name(), Map.of());
    private static final String READ_INSTRUCTIONS = """
            仅当回答用户的稿件问题需要参考原文时，可先请求一次内部只读摘录。
            此时只输出 <agent_final>{"messageType":"%s"}</agent_final>，省略预览和其他字段。
            用户要求显式查看稿件或执行操作时，仍按工具目录发起审批。
            """.formatted(READ.name());

    private final HarnessRun run;
    private final ChatAgent.Actions actions;
    private final Integer target;
    private WritingResources resources;
    private DraftDetailDTO draft;
    private DraftReadObservation read;
    private DraftProposal proposal;

    WritingWorkspace(HarnessRun run, ChatAgent.Actions actions) {
        this.run = run;
        this.actions = actions;
        this.target = actions.target().get();
        this.resources = actions.resources();
    }

    @Override
    public void prepare(WorkspaceContext context) {
        context.communication(run);
        boolean linked = target != null && target > 0;
        context.data((view, role, task) -> facts(linked));
        if (linked) registerRead(context);
        if (actions.propose() != null) registerApprovals(context);
        context.authorizingRequests(request -> bound() && request.observations().stream().allMatch(item ->
                item.status() == Observation.Status.SUCCESS
                        || (!linked && item.call().equals(READ_ONCE) && item.status() == Observation.Status.DENIED)));
    }

    private boolean bound() {
        return Objects.equals(target, actions.target().get());
    }

    private List<Block> facts(boolean linked) {
        var facts = new ArrayList<Block>();
        if (read == null) {
            String state = linked ? "当前会话已关联文章。" : "当前会话尚未关联工作区稿件。";
            facts.add(Block.data("draft-state", state, 0, true));
        }
        if (resources != null && resources.hasPlan()) {
            facts.add(Block.data("plan-state", "当前会话已有写作计划，可在工具调用中沿用。", 0, true));
        }
        return facts;
    }

    private void registerRead(WorkspaceContext context) {
        context.tool(new Tool(READ, invocation -> bound(), (Tool.StreamingHandler) (invocation, progress) -> {
            progress.accept("running");
            draft = loadDraft();
            read = excerpt(draft);
            if (resources != null) resources = resources.afterRead(draft);
            progress.accept(draft == null ? "failed" : "completed");
            return observation(read);
        }));
        context.contribute(view -> {
            if (read != null || !bound()) {
                view.disable(READ.name());
            } else {
                view.target(READ.name(), target.toString());
                view.instruction("read-current-draft", READ_INSTRUCTIONS);
            }
        });
    }

    private void registerApprovals(WorkspaceContext context) {
        for (var operation : WritingTool.values()) {
            var spec = new Tool.Spec(operation.id(), operation.description(), Map.of());
            context.tool(Tool.bound(spec, DraftToolCall.class, call -> operation.matches(call.name()),
                    (invocation, call) -> bound() && operation.isAvailable(resources),
                    (invocation, call, progress) -> requestApproval(call)));
        }
        context.contribute(view -> {
            boolean active = bound();
            for (var operation : WritingTool.values()) {
                if (!active || !operation.isAvailable(resources)) view.disable(operation.id());
                else view.target(operation.id(), Objects.toString(target, "unbound"));
            }
        });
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
        var facts = request.messages().stream()
                .filter(block -> "plan-state".equals(block.source())
                        || ("draft-state".equals(block.source()) && request.observations().isEmpty()))
                .map(Block::text).toList();
        var tools = request.tools().stream().filter(spec -> !READ.equals(spec)).map(HarnessRun::describe).toList();
        var selected = request.observations().isEmpty() ? null : checkedRead(request.observations().get(0));
        return new DiscussionChatTask.View(HarnessRun.instructions(request), facts, tools, selected);
    }

    Decision decide(ModelRequest request, AgentAssistantMessage message) {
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
        return new Decision.Use(new Tool.Call("approval", call.name(), Map.of())).withInput(call);
    }

    private Tool.Result requestApproval(DraftToolCall call) {
        try {
            proposal = actions.propose().apply(call);
        } catch (IllegalArgumentException invalid) {
            return Tool.Result.complete(rejection(Objects.requireNonNullElse(invalid.getMessage(), "工具请求缺少必要参数")));
        }
        if (proposal == null || !call.name().equals(proposal.tool()) || !StringUtils.hasText(proposal.approvalId())) {
            throw new IllegalStateException("未取得匹配的工具审批结果");
        }
        return Tool.Result.pause(proposal.approvalId());
    }

    private static Decision.Finish rejection(String reason) {
        return new Decision.Finish("").withValue(AgentAssistantMessage.builder().messageType(TEXT).content(reason).build());
    }

    DraftProposal proposal(String reference) {
        if (proposal == null || !proposal.approvalId().equals(reference) || !bound()) {
            throw new IllegalStateException("审批与当前会话不匹配，请重新读取");
        }
        return proposal;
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
