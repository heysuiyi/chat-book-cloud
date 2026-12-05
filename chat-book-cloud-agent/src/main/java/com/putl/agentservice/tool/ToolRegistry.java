package com.putl.agentservice.tool;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;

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

    private final Map<String, Definition> tools = Map.of(
            START_ARTICLE_DRAFT, new Definition(START_ARTICLE_DRAFT, "生成文章草稿",
                    "提供专业成文能力。可基于讨论内容、写作要求、大纲和已有文字，"
                            + "组织文章结构并生成一份可继续编辑的文章草稿。"),
            OPEN_DRAFT_EDITOR, new Definition(OPEN_DRAFT_EDITOR, "在编辑器中打开草稿", "打开会话关联的已采用稿件，供作者编辑。"),
            READ_WRITING_PLAN, new Definition(READ_WRITING_PLAN, "查看写作计划", "读取当前写作计划和大纲。"),
            SAVE_WRITING_PLAN, new Definition(SAVE_WRITING_PLAN, "保存写作计划", "保存或更新文章计划及大纲。参数 plan 为拟保存的计划。"),
            REVIEW_DRAFT, new Definition(REVIEW_DRAFT, "审稿", "审查当前稿件中的事实依据，返回可定位的审稿发现。"
                    + "可传入用户提供的 evidence 摘录（sourceId、version、locator、excerpt）。archiveForBook 用于归档书稿审查。"),
            REVISE_DRAFT, new Definition(REVISE_DRAFT, "修改草稿", "按 instruction 修改当前稿件并保存候选版本。editMode 可选 POLISH 或 REWRITE。"),
            PROJECT_REVISION, new Definition(PROJECT_REVISION, "使用项目资料改稿", "基于作者选择的项目文件取证、审稿并保存候选版本。instruction 为修改要求。"),
            ADOPT_DRAFT, new Definition(ADOPT_DRAFT, "采用候选稿", "将候选版本设为当前稿件。candidateVersionNo 为候选的版本号。"),
            ANNOTATE_FACTS, new Definition(ANNOTATE_FACTS, "提议事实标注", "按用户提供的 facts 事实目录定位稿件中的数值陈述。目录项包含 factId、scope、unit、description。"),
            REPAIR_FINDING, new Definition(REPAIR_FINDING, "定点修复并复验", "按已完成审稿结果中的 reviewResultId、从零起算的 findingIndex 和替换文本 replacement 修复单处陈述。"));

    public Collection<Definition> definitions() {
        return tools.values();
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
}
