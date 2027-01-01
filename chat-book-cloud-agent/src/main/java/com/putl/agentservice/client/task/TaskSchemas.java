package com.putl.agentservice.client.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.WritingTool;

import static com.putl.agentservice.client.engine.request.JsonShape.*;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.READ_CURRENT_DRAFT;

/** 任务只声明自身的数据形状，传输方式由引擎按本次实际路由选择。 */
final class TaskSchemas {
    private TaskSchemas() {}

    static JsonNode tool(String name, boolean hasPlan) {
        if (READ_CURRENT_DRAFT.equals(name)) return object();
        if (WebSearch.TOOL_NAME.equals(name)) return object(field("instruction", string()));
        return switch (WritingTool.require(name)) {
            case SAVE_WRITING_PLAN -> object(field("markdown", string()));
            case UPDATE_WRITING_PLAN -> object(field("markdown", string()), field("basePlanVersion", integer()));
            case START_ARTICLE_DRAFT -> hasPlan ? object() : object(field("markdown", string()));
            case PRECISE_EDIT_DRAFT -> object(field("originalText", string()), field("replacement", string()));
            case REVISE_DRAFT -> object(field("instruction", string()), optional("editMode", choice("POLISH", "REWRITE")));
            case PROJECT_REVISION -> object(field("instruction", string()));
            case REVIEW_DRAFT -> object(optional("evidence", array(object(field("sourceId", string()),
                    field("version", string()), optional("locator", string()), field("excerpt", string())))),
                    optional("archiveForBook", bool()));
            case ANNOTATE_FACTS -> object(field("facts", array(object(field("factId", string()), field("scope", string()),
                    field("unit", string()), field("description", string())))));
            case REPAIR_FINDING -> object(field("reviewResultId", string()), field("findingIndex", integer()),
                    field("replacement", string()));
            case READ_DRAFT, READ_WRITING_PLAN, OPEN_DRAFT_EDITOR, PUBLISH_DRAFT, UNPUBLISH_ARTICLE, DELETE_DRAFT -> object();
        };
    }

    static JsonNode article() {
        return object(field("title", string()), field("summary", string()), field("content", string()));
    }

    static JsonNode summary() { return object(field("summary", string())); }

    static JsonNode comment() {
        return object(field("answer", string()), field("citations", array(integer())), field("insufficientEvidence", bool()));
    }

    static JsonNode rewriteReview() {
        return object(field("passed", bool()), field("issues", array(string())));
    }

    static JsonNode facts() {
        return object(field("candidates", array(object(field("factId", string()), field("scope", string()),
                field("unit", string()), field("value", string()), field("quote", string())))));
    }

    static JsonNode evidence(boolean section, boolean hasEvidence) {
        var quote = object(field("sourceId", string()), field("quote", string()));
        var statuses = hasEvidence ? choice("SUPPORTED", "INSUFFICIENT", "MISSING") : choice("MISSING");
        var findings = field("findings", array(object(field("claim", string()),
                field("status", statuses),
                field("explanation", string()), field("evidence", array(quote)))));
        return section ? object(findings, field("objectiveCovered", bool()), field("objectiveExplanation", string()))
                : object(findings);
    }

    static JsonNode projectRead(boolean canRead) {
        var selection = object(field("path", string()), field("expectedVersion", nullable(string())),
                field("startOffset", nullable(integer())), field("endOffset", nullable(integer())));
        var actions = canRead ? choice("READ", "FINISH", "INSUFFICIENT") : choice("FINISH", "INSUFFICIENT");
        return object(field("action", actions),
                field("read", nullable(selection)), field("reads", nullable(array(selection))));
    }

    static JsonNode notebook() {
        return object(field("goal", string()), field("audience", string()),
                field("currentScene", nullable(choice("DISCUSS", "LEARN", "DRAFT", "EDIT"))),
                field("userIntent", string()), field("facts", array(string())), field("knowledgePoints", array(string())),
                field("openQuestions", array(string())), field("outline", array(string())), field("styleRules", array(string())),
                field("editingTargets", array(string())), field("draftReadiness", nullable(choice("NOT_READY", "PARTIAL", "READY"))),
                field("nextSuggestedAction", nullable(choice("ASK", "TEACH", "SUGGEST_DRAFT", "GENERATE_DRAFT", "EDIT_DRAFT"))),
                field("summary", string()));
    }
}
