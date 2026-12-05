package com.putl.agentservice.tool;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

@Component
public class ToolRegistry {

    public static final String START_ARTICLE_DRAFT = "start_article_draft";
    public static final String OPEN_DRAFT_EDITOR = "open_draft_editor";
    public static final String READ_WRITING_PLAN = "read_writing_plan";
    public static final String SAVE_WRITING_PLAN = "save_writing_plan";
    public static final String REVIEW_DRAFT = "review_draft";
    public static final String REVISE_DRAFT = "revise_draft";
    public static final String PROJECT_REVISION = "revise_with_project_files";
    public static final String ADOPT_DRAFT = "adopt_draft_version";
    public static final String ANNOTATE_FACTS = "annotate_draft_facts";
    public static final String REPAIR_FINDING = "repair_draft_finding";
    public static final String DELETE_DRAFT = "delete_article_draft";
    public static final String PUBLISH_DRAFT = "publish_article_draft";
    public static final String UNPUBLISH_ARTICLE = "unpublish_article";
    public static final String LIST_DRAFTS = "list_article_drafts";
    public static final String LIST_ARTICLES = "list_published_articles";
    public static final String READ_DRAFT = "read_article_draft";

    private final Map<String, Definition> tools = java.util.stream.Stream.of(
            new Definition(START_ARTICLE_DRAFT, "生成文章草稿",
                    "提供专业成文能力。可基于讨论内容、写作要求、大纲和已有文字，"
                            + "组织文章结构并生成一份可继续编辑的文章草稿。"),
            new Definition(OPEN_DRAFT_EDITOR, "在编辑器中打开草稿", "按文章身份打开当前草稿，供作者编辑。"),
            new Definition(READ_WRITING_PLAN, "查看写作计划", "读取当前 Markdown 计划文档。"),
            new Definition(SAVE_WRITING_PLAN, "保存写作计划", "写入当前计划文档。markdown 为完整 Markdown 内容。"),
            new Definition(REVIEW_DRAFT, "审稿", "审查当前稿件中的事实依据，返回可定位的审稿发现。"
                    + "可传入用户提供的 evidence 摘录（sourceId、version、locator、excerpt）。archiveForBook 用于归档书稿审查。"),
            new Definition(REVISE_DRAFT, "修改草稿", "按 instruction 更新当前稿件，保留历史版本。editMode 可选 POLISH 或 REWRITE。"),
            new Definition(PROJECT_REVISION, "使用项目资料改稿", "基于作者选择的项目资料更新当前稿件。instruction 为修改要求。"),
            new Definition(ADOPT_DRAFT, "采用候选稿", "将已有候选版本设为当前稿件。candidateVersionNo 为版本号。"),
            new Definition(ANNOTATE_FACTS, "提议事实标注", "按用户提供的 facts 事实目录定位稿件中的数值陈述。目录项包含 factId、scope、unit、description。"),
            new Definition(REPAIR_FINDING, "定点修复并复验", "按 reviewResultId、从零起算的 findingIndex 和 replacement 修复单处陈述。"),
            new Definition(DELETE_DRAFT, "删除草稿", "删除当前未发布草稿。"),
            new Definition(PUBLISH_DRAFT, "提交发布", "把当前草稿或已下架文章的版本提交发布审核。"),
            new Definition(UNPUBLISH_ARTICLE, "下架文章", "停止公开展示当前已发布文章。"),
            new Definition(LIST_DRAFTS, "查看草稿箱", "列出作者近期的草稿和 articleId。"),
            new Definition(LIST_ARTICLES, "查看正文箱", "列出作者近期已发表的文章和 articleId。"),
            new Definition(READ_DRAFT, "查看当前草稿", "读取当前文章的已保存草稿与版本。"))
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Definition::name, definition -> definition));

    private static final Set<String> DRAFT_TOOLS = Set.of(OPEN_DRAFT_EDITOR, REVIEW_DRAFT, REVISE_DRAFT,
            PROJECT_REVISION, ANNOTATE_FACTS, REPAIR_FINDING, DELETE_DRAFT, PUBLISH_DRAFT, READ_DRAFT);

    public Collection<Definition> definitions(Resources resources) {
        Resources scope = resources == null ? new Resources(false, "EMPTY") : resources;
        return tools.values().stream().filter(tool -> switch (tool.name()) {
            case SAVE_WRITING_PLAN, LIST_DRAFTS -> true;
            case READ_WRITING_PLAN -> scope.hasPlan();
            case START_ARTICLE_DRAFT -> "EMPTY".equals(scope.articleStatus());
            case UNPUBLISH_ARTICLE -> "PUBLISHED".equals(scope.articleStatus());
            case LIST_ARTICLES -> "PUBLISHED".equals(scope.articleStatus()) || "UNPUBLISHED".equals(scope.articleStatus());
            case PUBLISH_DRAFT -> "DRAFT".equals(scope.articleStatus()) || "UNPUBLISHED".equals(scope.articleStatus());
            default -> "DRAFT".equals(scope.articleStatus()) && DRAFT_TOOLS.contains(tool.name());
        }).sorted(java.util.Comparator.comparing(Definition::name)).toList();
    }

    public Definition require(String name) {
        Definition tool = name == null ? null : tools.get(name);
        if (tool == null) {
            throw new IllegalArgumentException("此工具当前不可用");
        }
        return tool;
    }

    public record Definition(String name, String title, String description) {
    }

    public record Resources(boolean hasPlan, String articleStatus) {
    }
}
