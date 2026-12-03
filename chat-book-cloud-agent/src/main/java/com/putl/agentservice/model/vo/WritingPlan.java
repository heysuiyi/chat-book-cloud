package com.putl.agentservice.model.vo;

import java.util.List;
import java.util.stream.Stream;

/**
 * 计划书内容。各列表按用户看到的顺序存放，不包含模型运行状态。
 *
 * @param goal 写作目标或主题
 * @param audience 目标读者
 * @param outline 文章结构
 * @param materials 已整理的素材和知识点
 * @param styleRules 写作约束
 * @param openQuestions 待确认的问题
 */
public record WritingPlan(String goal, String audience, List<String> outline, List<String> materials,
                          List<String> styleRules, List<String> openQuestions) {

    /** 统一清理空白并复制列表，便于比较编辑前后的内容和冻结版本。 */
    public WritingPlan {
        goal = clean(goal);
        audience = clean(audience);
        outline = cleanList(outline);
        materials = cleanList(materials);
        styleRules = cleanList(styleRules);
        openQuestions = cleanList(openQuestions);
    }

    /** 将聊天模型产出的结构化摘要投影成用户可编辑的计划字段。 */
    public static WritingPlan fromNotebook(NotebookSummary notebook) {
        return new WritingPlan(notebook.getGoal(), notebook.getAudience(), notebook.getOutline(),
                Stream.concat(cleanList(notebook.getFacts()).stream(), cleanList(notebook.getKnowledgePoints()).stream())
                        .distinct().toList(),
                notebook.getStyleRules(), notebook.getOpenQuestions());
    }

    private static String clean(String text) {
        return text == null ? "" : text.strip();
    }

    private static List<String> cleanList(List<String> values) {
        return values == null ? List.of() : values.stream().map(WritingPlan::clean)
                .filter(value -> !value.isEmpty()).toList();
    }
}
