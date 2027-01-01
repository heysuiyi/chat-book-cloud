package com.putl.agentservice.workspace;

import com.putl.agentservice.workspace.WritingResources.DraftState;

import java.util.function.Predicate;

/** 工作台操作的业务规则。注册、审批策略、去重和按轮次选取工具由 Harness 负责。 */
public enum WritingTool {
    READ_WRITING_PLAN(Resource.PLAN_DOCUMENT, "read_writing_plan", "查看写作计划",
            "查看当前计划，或在修改前取得完整 Markdown 与版本。无参数。", WritingResources::hasPlan),
    SAVE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "save_writing_plan", "创建写作计划",
            "首次保存计划。markdown 填完整计划，首行为主题，后续标题列出各节，写清读者、要点和示例。",
            resources -> resources.canWritePlan() && !resources.hasPlan()),
    UPDATE_WRITING_PLAN(Resource.PLAN_DOCUMENT, "update_writing_plan", "修改写作计划",
            "仅在已读到完整计划与版本后使用。basePlanVersion 填读取的版本，markdown 填修改后的全文，保留未要求改动的部分。",
            resources -> resources.canWritePlan() && resources.hasPlan()),
    START_ARTICLE_DRAFT(Resource.DRAFT, "start_article_draft", "生成文章草稿",
            "明确要求生成首稿时使用。已有计划时无参数。无计划时将已明确的目标、提纲和素材写入 markdown。",
            WritingResources::canCreateDraft),
    READ_DRAFT(Resource.DRAFT, "read_article_draft", "查看当前草稿",
            "用户要求查看时显示当前已保存的稿件和版本。无参数。", WritingResources::canReadDraft),
    REVIEW_DRAFT(Resource.DRAFT, "review_draft", "审稿",
            "核对事实依据。可传 evidence 数组，每项含 sourceId、version、locator、excerpt，引用真实资料。仅要求归档书稿审查时设 archiveForBook 为 true。",
            WritingResources::canEditDraft),
    REVISE_DRAFT(Resource.DRAFT, "revise_draft", "修改草稿",
            "仅用于整篇修改。instruction 写清修改范围和保留要求，最长 4000 字。editMode 润色用 POLISH，重写用 REWRITE。",
            WritingResources::canEditDraft),
    PRECISE_EDIT_DRAFT(Resource.DRAFT, "precise_edit_draft", "精确修改",
            "只改一处句段。originalText 逐字引用当前正文，重复时带上相邻文字。replacement 填该处改后全文，删除用空串，保留消歧用的相邻文字。",
            WritingResources::canEditDraft),
    PROJECT_REVISION(Resource.DRAFT, "revise_with_project_files", "使用项目资料改稿",
            "用户要求结合本次所附项目资料修改时使用。instruction 写具体改稿要求，最长 4000 字，文件由服务端绑定。",
            WritingResources::canEditDraft),
    ANNOTATE_FACTS(Resource.DRAFT, "annotate_draft_facts", "提议事实标注",
            "按用户给定的事实目录提取数值。facts 为非空数组，每项填 factId、scope、unit、description。",
            WritingResources::canEditDraft),
    REPAIR_FINDING(Resource.DRAFT, "repair_draft_finding", "定点修复并复验",
            "修复审稿中的单个问题。reviewResultId 取自当前版本的审稿回执，findingIndex 从 0 开始，replacement 为替换正文。",
            WritingResources::canEditDraft),
    OPEN_DRAFT_EDITOR(Resource.EDITOR, "open_draft_editor", "在画布中打开文章",
            "用户要求进入画布编辑当前文章时打开编辑器。无参数。", WritingResources::canManageUnpublishedArticle),
    PUBLISH_DRAFT(Resource.ARTICLE, "publish_article_draft", "提交发布",
            "仅在明确要求发布或送审时提交已保存版本，审核状态以回执为准。无参数。", WritingResources::canManageUnpublishedArticle),
    UNPUBLISH_ARTICLE(Resource.ARTICLE, "unpublish_article", "下架文章",
            "仅在明确要求停止公开展示当前文章时下架，保留文章。无参数。",
            resources -> resources.hasArticle() && resources.draftState() == DraftState.PUBLISHED),
    DELETE_DRAFT(Resource.ARTICLE, "delete_article_draft", "删除草稿",
            "仅在明确要求删除整篇未发布草稿时使用。删除段落属于改稿。无参数。",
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
