package com.putl.agentservice.tool;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;

@Component
public class ToolRegistry {

    public static final String START_ARTICLE_DRAFT = "start_article_draft";

    private final Map<String, Definition> tools = Map.of(
            START_ARTICLE_DRAFT, new Definition(START_ARTICLE_DRAFT, "生成文章草稿",
                    "提供专业成文能力。可基于讨论内容、写作要求、大纲和已有文字，"
                            + "组织文章结构并生成一份可继续编辑的文章草稿。"));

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
