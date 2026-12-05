package com.putl.agentservice.api.websocket.chat;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.chat.AgentChatService;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

@Component
public class ChatCreateHandler implements MessageHandler<ChatCreateCommand> {

    @Resource
    private AgentChatService agentConversationService;

    @Resource
    private MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.MESSAGE_CREATE;
    }

    @Override
    public Class<ChatCreateCommand> getMessageClass() {
        return ChatCreateCommand.class;
    }

    @Override
    public void handleMessage(String userId, ChatCreateCommand message) {
        AgentChatRequest request = message.getData();
        if (request == null || request.getSessionId() == null || request.getSessionId() <= 0) {
            sendError(userId, "会话不存在或已失效");
            return;
        }

        String content = request.getContent() == null ? "" : request.getContent().trim();
        boolean hasInteractionResponse = request.getInteractionResponse() != null
                && request.getInteractionResponse().getAnswers() != null
                && !request.getInteractionResponse().getAnswers().isEmpty();
        if (!StringUtils.hasText(content) && !hasInteractionResponse && !StringUtils.hasText(request.getToolResultApprovalId())) {
            sendError(userId, "消息内容不能为空");
            return;
        }

        request.setContent(content);
        agentConversationService.chatByWebSocket(userId, request);
    }

    private void sendError(String userId, String message) {
        messagePublisher.sendToUser(userId, WebSocketResult.of(AgentStreamEventConstants.MESSAGE_FAILED, Map.of("message", message)));
    }
}
