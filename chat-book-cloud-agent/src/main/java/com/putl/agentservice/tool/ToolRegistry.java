package com.putl.agentservice.tool;

import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class ToolRegistry {

    public static final String START_ARTICLE_DRAFT = "start_article_draft";

    private final Map<String, Definition> tools = Map.of(
            START_ARTICLE_DRAFT, new Definition(START_ARTICLE_DRAFT, "打开编辑器并生成首稿"));

    public Definition require(String name) {
        Definition tool = name == null ? null : tools.get(name);
        if (tool == null) {
            throw new IllegalArgumentException("此工具当前不可用");
        }
        return tool;
    }

    public record Definition(String name, String title) {
    }
}
