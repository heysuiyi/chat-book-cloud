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

/** 管理当前稿件对应文章的发布状态。 */
@Component
public class ArticleTools {

    public static final String PUBLISH_DRAFT = "publish_article_draft";
    public static final String UNPUBLISH_ARTICLE = "unpublish_article";

    private final ArticleClient articles;

    public ArticleTools(ArticleClient articles) {
        this.articles = articles;
    }

    static List<ToolRegistry.Registration> registrations() {
        return List.of(
                register(ARTICLE, PUBLISH_DRAFT, "提交发布", "把当前草稿或已下架文章的保存版本提交发布审核。请先在编辑器补齐发布信息。",
                        Resources::canManageUnpublishedArticle),
                register(ARTICLE, UNPUBLISH_ARTICLE, "下架文章", "停止公开展示当前已发布的文章。",
                        resources -> resources.hasArticle() && resources.draftState() == DraftState.PUBLISHED));
    }

    Result execute(String tool, DraftDetailDTO draft, String approvalId) {
        return changeStatus(draft, publicationAction(tool), approvalId);
    }

    static boolean supportsPublicationReceipt(String tool) {
        return PUBLISH_DRAFT.equals(tool) || UNPUBLISH_ARTICLE.equals(tool);
    }

    private Action publicationAction(String tool) {
        return switch (tool) {
            case PUBLISH_DRAFT -> Action.PUBLISH;
            case UNPUBLISH_ARTICLE -> Action.UNPUBLISH;
            default -> throw new IllegalArgumentException("此文章工具当前不可用");
        };
    }

    Result changeStatus(DraftDetailDTO draft, Action action) {
        return changeStatus(draft, action, null);
    }

    private Result changeStatus(DraftDetailDTO draft, Action action, String approvalId) {
        // Article 服务在更新状态的事务内再次检查作者、文章身份和草稿版本。
        var result = articles.changeWorkspaceArticle(new WorkspaceArticleCommand(draft.getArticleId(), draft.getDraftId(),
                draft.getUserId(), draft.getCurrentVersionNo(), action, approvalId));
        if (result == null || !result.isSuccess()) {
            throw new IllegalArgumentException(result == null ? "文章服务暂不可用" : result.getMsg());
        }
        return new Result(Map.of("articleId", draft.getArticleId(), "status", result.getData()), null);
    }

    Result recoverPublication(String tool, DraftDetailDTO draft, Integer version, String approvalId) {
        var result = articles.findPublicationReceipt(draft.getArticleId(), draft.getDraftId(), draft.getUserId(),
                version, approvalId, publicationAction(tool));
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException("暂时无法核对文章状态变更结果，请重试");
        }
        if (result.getData() == null) {
            throw new IllegalArgumentException("未找到该审批对应的文章状态回执");
        }
        return new Result(Map.of("articleId", draft.getArticleId(), "status", result.getData()), null);
    }
}
