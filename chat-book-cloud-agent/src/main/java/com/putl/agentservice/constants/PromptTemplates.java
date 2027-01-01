package com.putl.agentservice.constants;

/** 任务模板与新建会话共用发布版本。审稿业务规则、检查点和历史会话单独版本化。 */
public final class PromptTemplates {

    private PromptTemplates() {}

    public static final String VERSION = "v3";

    public static final String DISCUSSION_CHAT = "discussion-chat-" + VERSION + ".txt";
    public static final String DISCUSSION_FORM = "discussion-form-" + VERSION + ".txt";
    public static final String ARTICLE_SUMMARY = "article-summary-" + VERSION + ".txt";
    public static final String NOTEBOOK_SUMMARY = "notebook-summary-" + VERSION + ".txt";
    public static final String FIRST_DRAFT = "first-draft-" + VERSION + ".txt";
    public static final String FIRST_DRAFT_SECTION = "first-draft-section-" + VERSION + ".txt";
    public static final String FIRST_DRAFT_PROJECT = "first-draft-project-" + VERSION + ".txt";
    public static final String DRAFT_POLISH = "draft-polish-" + VERSION + ".txt";
    public static final String ARTICLE_OUTPUT = "article-output-" + VERSION + ".txt";
    public static final String COMMENT_READING = "comment-reading-" + VERSION + ".txt";
    public static final String DRAFT_REWRITE_CANDIDATE = "draft-rewrite-candidate-" + VERSION + ".txt";
    public static final String DRAFT_REWRITE_REVIEW = "draft-rewrite-review-" + VERSION + ".txt";
    public static final String DRAFT_FACT_PROPOSAL = "draft-fact-proposal-" + VERSION + ".txt";
    public static final String DRAFT_EVIDENCE_REVIEW = "draft-evidence-review-" + VERSION + ".txt";
    public static final String PROJECT_READ_DECISION = "project-read-decision-" + VERSION + ".txt";
    public static final String PROJECT_READ_SELECTION = "project-read-selection-" + VERSION + ".txt";
}
