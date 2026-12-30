package com.putl.agentservice.api.websocket.chat;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.api.ChatDelivery;
import com.putl.agentservice.api.websocket.CommandFailure;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
public class ChatCreateHandler implements MessageHandler<ChatCreateCommand> {

    private final ChatDelivery chatDelivery;

    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.MESSAGE_CREATE;
    }

    @Override
    public Class<ChatCreateCommand> getMessageClass() {
        return ChatCreateCommand.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, ChatCreateCommand message) {
        AgentChatRequest request = message.getData();
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        if (sessionId == null || sessionId <= 0 || requestId == null || requestId.isBlank()) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.MESSAGE_FAILED,
                    sessionId, requestId, "会话或请求编号无效"));
            return;
        }

        String content = request.getContent() == null ? "" : request.getContent().trim();
        boolean hasInteractionResponse = request.getInteractionResponse() != null
                && request.getInteractionResponse().getAnswers() != null
                && !request.getInteractionResponse().getAnswers().isEmpty();
        if (!StringUtils.hasText(content) && !hasInteractionResponse && !StringUtils.hasText(request.getToolResultApprovalId())) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.MESSAGE_FAILED,
                    sessionId, requestId, "消息内容不能为空"));
            return;
        }

        request.setContent(content);
        chatDelivery.chatByWebSocket(peer, request);
    }
}
