package com.putl.agentservice.constants;

/**
 * Prompt 模板常量，集中管理所有 AI 模板文件名。
 * 每次模板迭代时只需在此文件更新版本号。
 */
public final class PromptTemplates {

    private PromptTemplates() {
    }

    public static final String VERSION = "v2";
    public static final String DISCUSSION_CHAT = "discussion-chat-" + VERSION + ".txt";
    public static final String FIRST_DRAFT = "first-draft-" + VERSION + ".txt";
    public static final String DRAFT_POLISH = "draft-polish-" + VERSION + ".txt";
    public static final String NOTEBOOK_SUMMARY = "notebook-summary-" + VERSION + ".txt";
    public static final String ARTICLE_SUMMARY = "article-summary-" + VERSION + ".txt";
}
