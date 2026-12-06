package com.putl.agentservice.tool;

import com.putl.agentservice.tool.ToolRegistry.DraftState;
import com.putl.agentservice.tool.ToolRegistry.Resources;
import com.putl.agentservice.tool.WorkspaceToolActions.Result;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand.Action;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.putl.agentservice.tool.ToolRegistry.Resource.ARTICLE;
import static com.putl.agentservice.tool.ToolRegistry.register;

/** 管理当前稿件所关联文章的状态。 */
@Component
public class ArticleTools {

    public static final String PUBLISH_DRAFT = "publish_article_draft";
    public static final String UNPUBLISH_ARTICLE = "unpublish_article";

    public static final String DELETE_DRAFT = "delete_article_draft";

    private final ArticleClient articles;

    public ArticleTools(ArticleClient articles) {
        this.articles = articles;
    }

    static List<ToolRegistry.Registration> registrations() {
        return List.of(
                register(ARTICLE, PUBLISH_DRAFT, "提交发布", "把当前草稿或已下架文章的保存版本提交发布审核。请先在编辑器补齐发布信息。",
                        Resources::canManageUnpublishedArticle),
                register(ARTICLE, UNPUBLISH_ARTICLE, "下架文章", "停止公开展示当前已发布的文章。",
                        resources -> resources.hasArticle() && resources.draftState() == DraftState.PUBLISHED),
                register(ARTICLE, DELETE_DRAFT, "删除草稿", "经作者两次确认后，删除当前未发布草稿。",
                        resources -> resources.hasArticle() && resources.draftState() == DraftState.DRAFT));
    }

    Result execute(String tool, DraftDetailDTO draft, String approvalId) {
        return execute(command(tool, draft, draft.getCurrentVersionNo(), approvalId));
    }

    static boolean supportsStatusReceipt(String tool) {
        return PUBLISH_DRAFT.equals(tool) || UNPUBLISH_ARTICLE.equals(tool) || DELETE_DRAFT.equals(tool);
    }

    private Action statusAction(String tool) {
        return switch (tool) {
            case PUBLISH_DRAFT -> Action.PUBLISH;
            case UNPUBLISH_ARTICLE -> Action.UNPUBLISH;
            case DELETE_DRAFT -> Action.DELETE_DRAFT;
            default -> throw new IllegalArgumentException("此文章工具当前不可用");
        };
    }

    private WorkspaceArticleCommand command(String tool, DraftDetailDTO draft, Integer version, String approvalId) {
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

    Result recoverStatus(String tool, DraftDetailDTO draft, Integer version, String approvalId) {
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
