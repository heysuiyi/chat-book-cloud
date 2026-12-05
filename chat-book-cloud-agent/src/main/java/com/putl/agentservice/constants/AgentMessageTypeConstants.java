package com.putl.agentservice.constants;

public final class AgentMessageTypeConstants {

    private AgentMessageTypeConstants() {
    }

    public static final String TEXT = "text";

    public static final String INTERACTIVE_FORM = "interactive_form";

    /** 模型内部动作，聊天服务仅保存最终可见消息。 */
    public static final String READ_CURRENT_DRAFT = "read_current_draft";

    public static final String FIRST_DRAFT_PROPOSAL = "first_draft_proposal";

    public static final String ARTICLE_OUTLINE = "article_outline";

    public static final String PROJECT_CANDIDATE = "project_candidate";

    public static final String TOOL_APPROVAL = "tool_approval";

    public static final String TOOL_CALL = "tool_call";

    public static final String TOOL_RESULT = "tool_result";
}
