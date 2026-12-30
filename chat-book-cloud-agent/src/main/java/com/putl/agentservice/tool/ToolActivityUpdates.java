package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.mapper.AgentMessageMapper;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class ToolActivityUpdates {
    private static final Set<String> TERMINAL = Set.of("completed", "rejected");
    private final AgentMessageMapper messages;
    private final MessagePublisher publisher;

    public void update(String userId, Integer sessionId, String approvalId, String status, String detail) {
        if (approvalId == null) return;
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                var message = messages.selectApprovalMessage(userId, sessionId, approvalId);
                if (message == null || !(JsonUtil.parseTree(message.getPayload()) instanceof ObjectNode payload)
                        || !(payload.get("activity") instanceof ObjectNode activity)) return;
                for (var item : activity.path("items")) {
                    if (!(item instanceof ObjectNode step) || !approvalId.equals(item.path("approvalId").asText())) continue;
                    String previous = step.path("status").asText();
                    if (previous.equals(status) || TERMINAL.contains(previous)
                            || ("approved".equals(status) && !"awaiting_approval".equals(previous))
                            || (("failed".equals(status) || "stopped".equals(status)) && !"running".equals(previous))) return;
                    step.put("status", status);
                    if (detail == null) step.remove("detail");
                    else step.put("detail", detail);
                    activity.put("revision", activity.path("revision").asInt() + 1);
                    if (messages.replaceActivityPayload(message.getId(), message.getPayload(), payload.toString()) == 1) {
                        publisher.sendToUserSessions(userId, WebSocketResult.of(AgentStreamEventConstants.MESSAGE_ACTIVITY,
                                Map.of("sessionId", sessionId, "messageId", message.getId(), "activity", activity)));
                        return;
                    }
                    break;
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Could not update tool activity. sessionId={}, approvalId={}", sessionId, approvalId, ex);
        }
    }
}
