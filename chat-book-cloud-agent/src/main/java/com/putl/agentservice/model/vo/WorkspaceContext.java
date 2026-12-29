package com.putl.agentservice.model.vo;

import com.putl.agentservice.notebook.PlanDocumentService.Document;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.agentservice.workspace.WritingTool;
import com.putl.articleservice.api.dto.DraftDetailDTO;

import java.util.Arrays;
import java.util.List;

/** 工具上下文只包含当前对话的目标文章、版本和计划，与工作区分组无关。 */
public record WorkspaceContext(Integer articleId, String title, String status, Integer versionNo,
                               Document plan, List<Tool> tools) {
    public record Tool(String id, String title) {}

    public static WorkspaceContext of(Integer articleId, DraftDetailDTO article, Document plan) {
        boolean hasPlan = plan != null && !plan.markdown().isBlank();
        var state = articleId == null ? WritingResources.DraftState.UNBOUND : WritingResources.DraftState.UNAVAILABLE;
        var resources = article != null && article.getDraftId() != null
                ? WritingResources.forDraft(article, hasPlan)
                : new WritingResources(hasPlan, state, articleId != null);
        var tools = Arrays.stream(WritingTool.values()).filter(tool -> tool.isAvailable(resources))
                .map(tool -> new Tool(tool.id(), tool.title())).toList();
        return new WorkspaceContext(articleId, article == null ? null : article.getTitle(),
                article == null ? state.name() : article.getStatus(),
                article == null ? null : article.getCurrentVersionNo(), hasPlan ? plan : null, tools);
    }
}
