package com.putl.agentservice.chat;

import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.client.task.NotebookSummaryTask;
import com.putl.agentservice.draft.DraftDetailRead;
import com.putl.agentservice.harness.ChatAgent;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.model.vo.WritingNotebook;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.tool.DirectTools;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.workspace.ProjectInputs;
import com.putl.agentservice.workspace.WritingPermissions;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.function.Consumer;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatConversation {
    private final ConversationTurns turns;
    private final WritingPlanService plans;
    private final ChatTranscript transcript;
    private final ChatNotebook notebooks;
    private final ChatAgent agent;
    private final ToolExecutor tools;
    private final ArticleClient articles;
    private final WritingPermissions permissions;
    private final DirectTools direct;
    private final ProjectInputs projectInputs;

    public record Events(Consumer<String> delta, Consumer<ChatActivity.Change> activity) {
        public static final Events SILENT = new Events(ignored -> {}, ignored -> {});
    }

    public record Result(AgentMessageDO user, AgentMessageDO assistant, SceneDecision scene, WritingNotebook notebook,
                         AiInvocationResult.ContextUsage usage, boolean direct, boolean replacePreview, boolean fallback) {}

    public Result respond(String user, AgentChatRequest request, StreamingControl control, Events events) {
        control.throwIfCancelled();
        if (request.getRequestedTool() != null) validateMenuSelection(request);
        if (request.getToolResultApprovalId() != null && (!StringUtils.hasText(request.getToolResultApprovalId())
                || request.getInteractionResponse() != null || request.replacesMessage() || StringUtils.hasText(request.getContent()))) {
            throw new IllegalArgumentException("请单独提交审批回执");
        }
        var mode = permissions.verify(user, request.getApprovalMode());
        if (request.getProjectInputId() != null && (request.getToolResultApprovalId() != null
                || request.getInteractionResponse() != null || request.getRequestedTool() != null)) {
            throw new IllegalArgumentException("项目资料只能随写作消息发送");
        }
        var turn = turns.begin(user, request);
        turns.watch(turn);
        boolean completed = false;
        try {
            var result = execute(user, request, turn, mode, control, events);
            completed = true;
            return result;
        } finally {
            turns.finish(turn, completed);
        }
    }

    private Result execute(String user, AgentChatRequest request, ConversationTurns.Turn submission, String mode,
                           StreamingControl control, Events events) {
        control.throwIfCancelled();
        var metrics = new ChatMetrics();
        var session = plans.requireOwnedSession(request.getSessionId(), user);
        int id = session.getId();
        var files = request.getProjectInputId() == null ? List.<ProjectFile>of()
                : projectInputs.take(user, id, request.getProjectInputId());
        var snapshot = submission.history().load();
        var pending = snapshot.continuation();
        var settled = pending.map(p -> snapshot.receipts().get(p.reference()));
        var receipt = settled.isPresent()
                ? new ToolExecutor.ToolResult(settled.get().outcomes().get(0).text(), null, null)
                : StringUtils.hasText(request.getToolResultApprovalId())
                ? tools.resultForModel(user, id, request.getToolResultApprovalId(), metrics.toolResult) : null;
        var writing = plans.snapshot(session);
        var state = notebooks.load(session);
        var input = transcript.begin(request, submission, receipt == null ? null : receipt.content(), control);
        if (pending.isEmpty() && receipt != null && receipt.confirmation() != null) {
            var saved = transcript.confirmLegacy(input, receipt.confirmation(), control);
            events.delta().accept(receipt.confirmation());
            return new Result(input.message(), saved, state.scene(), writing, null, false, false, false);
        }
        var preflight = tools.preflight(user, session, receipt == null ? null : receipt.draft(), metrics.preflight);
        metrics.reusedReceipt = preflight.reusedToolResultDraft();
        if (request.getRequestedTool() != null) {
            WritingTool.requireAvailable(request.getRequestedTool(), preflight.resources());
        }
        boolean enabled = request.getInteractionResponse() == null;
        // 旧审批的自动续答没有新的用户指令。切换权限也不能让它自动执行下一次写入。
        String runMode = receipt == null ? mode : WritingPermissions.MANUAL;
        var scope = new DirectTools.Input(user, id, submission.requestId(), request.getModelSelection(),
                files, control, metrics.proposal);
        var progress = new ChatProgress(control, events, metrics);
        var prompt = pending.map(p -> p.task().text()).orElse(input.message().getContent());
        var actions = new ChatAgent.Actions(session::getTargetDraftId, () -> read(session, preflight.draft(), metrics),
                preflight.resources(), prompt,
                enabled ? (call, version) -> tools.propose(call, user, id, version, metrics.proposal, files) : null,
                enabled && WritingPermissions.FULL_ACCESS.equals(runMode) ? (call, version) -> {
                    submission.history().requireWriter();
                    progress.beginOperation(WritingTool.require(call.name()));
                    return direct.execute(scope, call, version);
                } : null, !files.isEmpty());
        var question = new ChatAgent.Request(input.history(), prompt, receipt == null ? null : receipt.content(),
                state.summary(), request.getModelSelection(),
                runMode, request.getRequestedTool());
        ChatAgent.Turn turn;
        try (progress) {
            turn = agent.respond(question, actions, progress, control);
        }
        control.throwIfCancelled();
        boolean update = request.getInteractionResponse() != null || turn.reply().getData().isUpdateNotebook();
        var answer = progress.resolve(turn, writing.mode(), update, input.message().getId());
        var saved = transcript.finish(input, answer, turn, control);
        var scene = state.scene();
        if (update) {
            boolean hasDraft = turn.draftRead() ? turn.draft() != null : state.linked();
            var notes = new NotebookSummaryTask.Input(ChatAgent.transcript(input.history()), state.summary(), writing, request.getModelSelection());
            scene = notebooks.refresh(id, notes, scene, hasDraft, control);
        }
        var latest = plans.snapshot(plans.requireOwnedSession(id, user));
        metrics.completed(id, answer, turn.reply(), update);
        return new Result(input.message(), saved, scene, latest, turn.reply().getContextUsage(),
                answer.direct(), progress.requiresFinalMessage(answer), answer.fallback());
    }

    private static void validateMenuSelection(AgentChatRequest request) {
        if (request.getToolResultApprovalId() != null || request.getInteractionResponse() != null
                || request.replacesMessage() || !StringUtils.hasText(request.getContent())) {
            throw new IllegalArgumentException("请单独发送所选工具请求");
        }
        switch (WritingTool.require(request.getRequestedTool())) {
            case READ_WRITING_PLAN, READ_DRAFT, REVIEW_DRAFT, OPEN_DRAFT_EDITOR, PUBLISH_DRAFT -> { }
            default -> throw new IllegalArgumentException("请通过对话说明本次操作的要求");
        }
    }

    private DraftDetailDTO read(AgentSessionDO session, DraftDetailDTO preflight, ChatMetrics metrics) {
        if (DraftDetailRead.readable(session, preflight)) {
            metrics.reusedPreflight = true;
            return preflight;
        }
        try {
            var result = DraftDetailRead.fetch(articles, session.getTargetDraftId(), metrics.modelRead);
            var draft = result != null && result.isSuccess() ? result.getData() : null;
            return DraftDetailRead.readable(session, draft) ? draft : null;
        } catch (StreamingCancelledException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            log.warn("Chat draft unavailable. sessionId={}, cause={}", session.getId(), failure.getClass().getSimpleName());
            return null;
        }
    }
}
