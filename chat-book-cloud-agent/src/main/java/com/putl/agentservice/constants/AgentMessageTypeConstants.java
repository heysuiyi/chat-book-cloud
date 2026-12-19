package com.putl.agentservice.constants;

public final class AgentMessageTypeConstants {

    private AgentMessageTypeConstants() {
    }

    public static final String TEXT = "text";

    public static final String INTERACTIVE_FORM = "interactive_form";

    /** 模型内部动作，聊天服务仅保存最终可见消息。 */
    public static final String READ_CURRENT_DRAFT = "read_current_draft";

    public static final String PROJECT_CANDIDATE = "project_candidate";

    public static final String TOOL_APPROVAL = "tool_approval";

    public static final String TOOL_CALL = "tool_call";

    public static final String TOOL_RESULT = "tool_result";

    /** 旧编辑助手的历史消息，仅供会话回放和上下文读取。 */
    public static final String EDITOR_SUGGESTION = "editor_suggestion";
}
