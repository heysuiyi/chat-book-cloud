package com.putl.agentservice.tool;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.workspace.WritingOutcome;
import com.putl.agentservice.workspace.WritingPermissions;
import com.putl.agentservice.workspace.WritingResources.DraftVersion;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.LongConsumer;

@Service
@RequiredArgsConstructor
public class DirectTools {
    private final ToolExecutor tools;
    private final WorkspaceToolActions workspace;
    private final FirstDraftService drafts;
    private final ToolReceipts receipts;
    private final WritingPermissions permissions;

    public record Input(String user, int session, String requestId, AgentModelSelection selection,
                        List<ProjectFile> files, StreamingControl control, LongConsumer readTime) {}

    /** 只从 Harness 已放行的处理器进入。参数准备与人工审批共用，操作号不具有审批能力。 */
    public WritingOutcome execute(Input input, DraftToolCall call, DraftVersion version) {
        var tool = WritingTool.require(call.name());
        if (tool == WritingTool.PROJECT_REVISION && input.files().isEmpty()) {
            throw new IllegalArgumentException("请用输入框旁的「＋」添加本次改稿需要的项目资料，再发送修改要求。");
        }
        var user = input.user();
        int session = input.session();
        var control = input.control();
        control.throwIfCancelled();
        var args = tools.prepare(call, user, session, version, input.readTime(), input.files());
        permissions.verify(user, WritingPermissions.FULL_ACCESS);
        control.throwIfCancelled();
        String operationId = receipts.claim(user, session, input.requestId());

        // WebSocket 与 SSE 的工作线程没有原 HTTP 上下文。稿件服务仍须按本次已认证身份检查归属。
        var previous = UserContext.getUser();
        try {
            UserContext.setUser(UserInfo.builder().userId(user).build());
            control.throwIfCancelled();
            if (tool == WritingTool.START_ARTICLE_DRAFT) {
                var created = drafts.generateDirect(user, session, args.plan(), args.planVersion(), input.selection(), control);
                return new WritingOutcome(tool, "首稿已保存为 v" + created.getVersionNo() + "。", created.getArticleId(), null);
            }
            var result = workspace.execute(tool.id(), user, session, args, null, operationId, control);
            if (tool == WritingTool.REVIEW_DRAFT) {
                var report = (DraftReviewReport) result.modelResult();
                receipts.saveReview(user, session, operationId, new ToolReceipts.Review(args.review(), report));
            }
            return ToolConfirmation.executed(tool, args, result, operationId);
        } finally {
            if (previous == null) UserContext.remove();
            else UserContext.setUser(previous);
        }
    }
}
