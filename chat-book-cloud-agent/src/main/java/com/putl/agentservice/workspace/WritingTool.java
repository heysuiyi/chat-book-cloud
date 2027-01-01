package com.putl.agentservice.workspace;

import com.putl.agentservice.workspace.WritingResources.DraftState;

import java.util.function.Predicate;

/** 工作台操作的业务规则。注册、审批策略、去重和按轮次选取工具由 Harness 负责。 */
public enum WritingTool {
    READ_WRITING_PLAN(Resource.PLAN_DOCUMENT, "read_writing_plan", "查看写作计划",
            "展示已保存的计划，或在修改前获取完整 Markdown 与版号。无参数。", WritingResources::hasPlan),
    SAVE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "save_writing_plan", "创建写作计划",
            "首次保存计划。markdown 用首行写主题，正文写读者与约束，各节用标题和要点列出，标明假设与待确认事项。",
            resources -> resources.canWritePlan() && !resources.hasPlan()),
    UPDATE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "update_writing_plan", "修改写作计划",
            "更新计划前须取得完整原文与版本，缺任一项先查看。basePlanVersion 用读取的整数版号，markdown 传修改后全文，保留其余部分。",
            resources -> resources.canWritePlan() && resources.hasPlan()),
    START_ARTICLE_DRAFT(Resource.DRAFT, "start_article_draft", "生成文章草稿",
            "明确委托生成首稿时使用。已有计划则直接沿用，不传参数。无计划时 markdown 必填，用首行主题、各节标题和素材表达已明确的要求。",
            WritingResources::canCreateDraft),
    READ_DRAFT(Resource.DRAFT, "read_article_draft", "查看当前草稿",
            "用户要查看全文或版本时展示已保存的稿件。无参数。", WritingResources::canReadDraft),
    REVIEW_DRAFT(Resource.DRAFT, "review_draft", "审稿",
            "核对事实。evidence 数组每项需唯一 sourceId、version 和原文 excerpt，locator 可选。无资料时省略，只查缺口。仅要求书稿归档时设 archiveForBook 为 true。",
            WritingResources::canEditDraft),
    REVISE_DRAFT(Resource.DRAFT, "revise_draft", "修改草稿",
            "整篇修改。instruction 在 4000 字内写清目标与保留项。editMode 润色选 POLISH，重写选 REWRITE。",
            WritingResources::canEditDraft),
    PRECISE_EDIT_DRAFT(Resource.DRAFT, "precise_edit_draft", "精确修改",
            "只替换一处。originalText 逐字复制原文，replacement 填改后文本，删除用空串。原文重复时两端保留相同的相邻文字以定位。",
            WritingResources::canEditDraft),
    PROJECT_REVISION(Resource.DRAFT, "revise_with_project_files", "使用项目资料改稿",
            "按所选项目资料改稿。instruction 在 4000 字内写清目标、资料范围与保留项。文件由系统绑定，历史附件不能复用。",
            WritingResources::canEditDraft),
    ANNOTATE_FACTS(Resource.DRAFT, "annotate_draft_facts", "提议事实标注",
            "按作者给出的目录提议数值标注。facts 传非空数组，每项带 factId、scope、unit、description。缺目录先询问，不编造编号或口径。",
            WritingResources::canEditDraft),
    REPAIR_FINDING(Resource.DRAFT, "repair_draft_finding", "定点修复并复验",
            "修复并复验一项。reviewResultId 取当前版本审稿回执，findingIndex 从 0 开始，replacement 填非空改后文本。缺回执或位置不清时先核对。",
            WritingResources::canEditDraft),
    OPEN_DRAFT_EDITOR(Resource.EDITOR, "open_draft_editor", "在画布中打开文章",
            "作者要求进入画布编辑时打开当前文章。无参数。", WritingResources::canManageUnpublishedArticle),
    PUBLISH_DRAFT(Resource.ARTICLE, "publish_article_draft", "提交发布",
            "仅在明确要求送审或发布时提交已保存版本。询问流程只作答。无参数。", WritingResources::canManageUnpublishedArticle),
    UNPUBLISH_ARTICLE(Resource.ARTICLE, "unpublish_article", "下架文章",
            "仅在作者明确要求停止公开展示当前文章时下架，保留文章。无参数。",
            resources -> resources.hasArticle() && resources.draftState() == DraftState.PUBLISHED),
    DELETE_DRAFT(Resource.ARTICLE, "delete_article_draft", "删除草稿",
            "仅在作者明确要求删除整篇未发布草稿时使用。删除句段属于改稿，撤销建议也保留草稿。无参数。",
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
