package com.putl.agentservice.workspace;

import com.putl.agentservice.workspace.WritingResources.DraftState;

import java.util.function.Predicate;

/** 工作台审批操作的业务规则。运行时注册、去重和按轮次选取工具由 Harness 负责。 */
public enum WritingTool {
    READ_WRITING_PLAN(Resource.PLAN_DOCUMENT, "read_writing_plan", "查看写作计划", "读取当前会话的 Markdown 计划文档。", WritingResources::hasPlan),
    SAVE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "save_writing_plan", "创建写作计划", "为当前会话创建计划。markdown 为完整正文。",
            resources -> resources.canWritePlan() && !resources.hasPlan()),
    UPDATE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "update_writing_plan", "修改写作计划",
            "先读取现有计划的完整正文和版本。basePlanVersion 为读取到的版本，markdown 为修改后的完整正文，保留用户没有要求修改的内容。",
            resources -> resources.canWritePlan() && resources.hasPlan()),
    START_ARTICLE_DRAFT(Resource.DRAFT, "start_article_draft", "生成文章草稿",
            "根据当前会话的计划文档生成首稿。没有计划时，仅在用户已给出充分信息后用 markdown 提供完整的写作目标和素材。",
            WritingResources::canCreateDraft),
    READ_DRAFT(Resource.DRAFT, "read_article_draft", "查看当前草稿", "读取当前会话关联稿件的正文及保存版本。", WritingResources::canReadDraft),
    REVIEW_DRAFT(Resource.DRAFT, "review_draft", "审稿", "审查当前稿件的事实依据。可提供 evidence 摘录"
            + "（sourceId、version、locator、excerpt）。archiveForBook 用于归档书稿审查。", WritingResources::canEditDraft),
    REVISE_DRAFT(Resource.DRAFT, "revise_draft", "修改草稿", "仅当用户要求改整篇时，按 instruction 修改当前稿件并保留历史版本。editMode 可选 POLISH 或 REWRITE。",
            WritingResources::canEditDraft),
    PRECISE_EDIT_DRAFT(Resource.DRAFT, "precise_edit_draft", "精确修改", "仅当用户明确要求修改草稿中指定的句段时使用。选区或引用只提供上下文，"
            + "解读、总结、评价或征求建议时直接回答。修改只替换一处可唯一定位的原文。先读取当前草稿，"
            + "在 originalText 填入逐字匹配的原文，在 replacement 填入该处修改后的完整文本。其余正文保持原样。",
            WritingResources::canEditDraft),
    PROJECT_REVISION(Resource.DRAFT, "revise_with_project_files", "使用项目资料改稿", "按 instruction 和作者本次选定的项目资料更新当前稿件。",
            WritingResources::canEditDraft),
    ANNOTATE_FACTS(Resource.DRAFT, "annotate_draft_facts", "提议事实标注", "按 facts 定位稿件中的数值陈述。每项包含 factId、scope、unit、description。",
            WritingResources::canEditDraft),
    REPAIR_FINDING(Resource.DRAFT, "repair_draft_finding", "定点修复并复验", "按 reviewResultId、从零起算的 findingIndex 和 replacement 修复单处陈述。",
            WritingResources::canEditDraft),
    OPEN_DRAFT_EDITOR(Resource.EDITOR, "open_draft_editor", "在工作区打开文章",
            "经作者确认后，在工作区打开当前会话关联的文章。", WritingResources::canManageUnpublishedArticle),
    PUBLISH_DRAFT(Resource.ARTICLE, "publish_article_draft", "提交发布", "把当前草稿或已下架文章的保存版本提交发布审核。请先在工作区补齐发布信息。",
            WritingResources::canManageUnpublishedArticle),
    UNPUBLISH_ARTICLE(Resource.ARTICLE, "unpublish_article", "下架文章", "停止公开展示当前已发布的文章。",
            resources -> resources.hasArticle() && resources.draftState() == DraftState.PUBLISHED),
    DELETE_DRAFT(Resource.ARTICLE, "delete_article_draft", "删除草稿", "经作者两次确认后，删除当前未发布草稿。",
            resources -> resources.hasArticle() && resources.draftState() == DraftState.DRAFT);

    public enum Resource { PLAN_DOCUMENT, DRAFT, EDITOR, ARTICLE }

    private final Resource resource;
    private final String id;
    private final String description;
    private final String title;
    private final Predicate<WritingResources> available;

    WritingTool(Resource resource, String id, String title, String description, Predicate<WritingResources> available) {
        this.resource = resource;
        this.id = id;
        this.description = description;
        this.title = title;
        this.available = available;
    }

    public String description() { return description; }
    public String id() { return id; }
    public String title() { return title; }
    public Resource resource() { return resource; }

    public boolean matches(String name) { return id.equals(name); }

    public static boolean writesPlan(String id) {
        return SAVE_WRITING_PLAN.matches(id) || UPDATE_WRITING_PLAN.matches(id);
    }

    public static boolean changesArticleStatus(String id) {
        return PUBLISH_DRAFT.matches(id) || UNPUBLISH_ARTICLE.matches(id) || DELETE_DRAFT.matches(id);
    }

    public boolean isAvailable(WritingResources resources) {
        return resources != null && available.test(resources);
    }

    // 跨请求的审批回执使用稳定的协议名称，执行时仍需用最新业务状态复核。
    public static WritingTool require(String id) {
        for (var tool : values()) {
            if (tool.id().equals(id)) return tool;
        }
        throw new IllegalArgumentException("此工具当前不可用");
    }

    public static void requireAvailable(String id, WritingResources resources) {
        require(id).requireAvailable(resources);
    }

    public void requireAvailable(WritingResources resources) {
        if (!isAvailable(resources)) {
            throw new IllegalArgumentException("当前会话的资源状态不支持此工具");
        }
    }
}
