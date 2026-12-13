package com.putl.agentservice.tool;

import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 管理当前稿件所关联文章的状态。 */
@Component
@RequiredArgsConstructor
public class ArticleTools {

    private final ArticleClient articles;

    Result execute(WritingTool tool, DraftDetailDTO draft, String approvalId) {
        return execute(command(tool, draft, draft.getCurrentVersionNo(), approvalId));
    }

    private Action statusAction(WritingTool tool) {
        return switch (tool) {
            case PUBLISH_DRAFT -> Action.PUBLISH;
            case UNPUBLISH_ARTICLE -> Action.UNPUBLISH;
            case DELETE_DRAFT -> Action.DELETE_DRAFT;
            default -> throw new IllegalArgumentException("此文章工具当前不可用");
        };
    }

    private WorkspaceArticleCommand command(WritingTool tool, DraftDetailDTO draft, Integer version, String approvalId) {
        return new WorkspaceArticleCommand(draft.getArticleId(), draft.getDraftId(), draft.getUserId(), version,
                statusAction(tool), approvalId);
    }

    Result execute(WorkspaceArticleCommand command) {
        // Article 服务在更新状态的事务内再次检查作者、文章身份和草稿版本。
        var result = articles.changeWorkspaceArticle(command);
        if (result == null || !result.isSuccess()) {
            throw new IllegalArgumentException(result == null ? "文章服务暂不可用" : result.getMsg());
        }
        return new Result(Map.of("articleId", command.articleId(), "status", result.getData()), null);
    }

    Result recoverStatus(WritingTool tool, DraftDetailDTO draft, Integer version, String approvalId) {
        return recoverStatus(command(tool, draft, version, approvalId));
    }

    Result recoverStatus(WorkspaceArticleCommand command) {
        var result = articles.findPublicationReceipt(command.articleId(), command.draftId(), command.userId(),
                command.version(), command.approvalId(), command.action());
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException("暂时无法核对文章状态变更结果，请重试");
        }
        if (result.getData() == null) {
            throw new IllegalArgumentException("未找到该审批对应的文章状态回执");
        }
        return new Result(Map.of("articleId", command.articleId(), "status", result.getData()), null);
    }
}
