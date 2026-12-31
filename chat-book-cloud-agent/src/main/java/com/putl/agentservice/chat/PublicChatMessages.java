package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.AgentChatMessageVO;
import com.putl.agentservice.model.vo.AiInvocationResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.Locale;

public final class PublicChatMessages {

    private PublicChatMessages() {
    }

    public static boolean isPublic(AgentMessageDO message) {
        if (message.getRole() != AgentMessageRole.USER && message.getRole() != AgentMessageRole.ASSISTANT) {
            return false;
        }
        return switch (publicType(message)) {
            case AgentMessageTypeConstants.TEXT, AgentMessageTypeConstants.INTERACTIVE_FORM,
                    AgentMessageTypeConstants.PROJECT_CANDIDATE, AgentMessageTypeConstants.TOOL_APPROVAL,
                    AgentMessageTypeConstants.EDITOR_SUGGESTION -> true;
            default -> false;
        };
    }

    public static AgentChatMessageVO toResponse(AgentMessageDO message) {
        return AgentChatMessageVO.builder()
                .id(message.getId())
                .role(message.getRole() == null ? null : message.getRole().name())
                .messageType(publicType(message))
                .content(message.getContent())
                .payload(publicPayload(message))
                .createTime(message.getCreateTime())
                .build();
    }

    private static ObjectNode publicPayload(AgentMessageDO message) {
        JsonNode source = JsonUtil.parseTree(message.getPayload());
        if (source == null || !source.isObject()) {
            return null;
        }
        ObjectNode response = JsonUtil.getObjectMapper().createObjectNode();
        copyFields(source, response, "directReply", "activity", "interactionResponse", "edited", "replyToMessageId");
        copyPreview(source, response, "contextUsage", "inputTokens", "windowTokens");
        copyPreview(source, response, "operation", "tool", "articleId");
        String type = publicType(message);
        if (AgentMessageTypeConstants.INTERACTIVE_FORM.equals(type)) {
            copyFields(source, response, "formId", "title", "description", "questions");
        } else if (AgentMessageTypeConstants.PROJECT_CANDIDATE.equals(type)) {
            copyFields(source, response, "instruction", "sessionId", "draftId", "baseVersionNo");
        } else if (AgentMessageTypeConstants.TOOL_APPROVAL.equals(type)) {
            copyFields(source, response, "approvalId", "tool", "title", "sessionId", "plan",
                    "draftVersion", "instruction", "candidateVersionNo", "planVersion", "editMode", "markdown", "projectFileNames");
            copyPreview(source, response, "article", "articleId", "title");
            copyPreview(source, response, "preciseEdit", "originalText", "replacement");
            copyPreview(source, response, "review", "archiveForBook");
            if (response.has("review")) {
                copyList(source.path("review"), (ObjectNode) response.get("review"), "evidence",
                        "sourceId", "locator", "excerpt");
            }
            copyPreview(source, response, "repair", "replacement");
            if (response.has("repair")) {
                copyPreview(source.path("repair"), (ObjectNode) response.get("repair"), "target", "claim");
            }
            copyList(source, response, "facts", "factId", "description");
        }
        return response.isEmpty() ? null : response;
    }

    private static String publicType(AgentMessageDO message) {
        String type = message.getMessageType();
        return type == null || type.isBlank() ? AgentMessageTypeConstants.TEXT : type.strip().toLowerCase(Locale.ROOT);
    }

    private static void copyFields(JsonNode source, ObjectNode target, String... fields) {
        for (String field : fields) {
            if (source.hasNonNull(field)) {
                target.set(field, source.get(field));
            }
        }
    }

    private static void copyPreview(JsonNode source, ObjectNode target, String key, String... fields) {
        if (source.path(key).isObject()) {
            copyFields(source.get(key), target.putObject(key), fields);
        }
    }

    private static void copyList(JsonNode source, ObjectNode target, String key, String... fields) {
        if (source.path(key).isArray()) {
            var items = target.putArray(key);
            source.get(key).forEach(item -> copyFields(item, items.addObject(), fields));
        }
    }
    public record ContextUsage(int inputTokens, Integer windowTokens) {
        public static ContextUsage from(AiInvocationResult.ContextUsage usage) {
            return usage == null ? null : new ContextUsage(usage.inputTokens(), usage.windowTokens());
        }
    }
}
