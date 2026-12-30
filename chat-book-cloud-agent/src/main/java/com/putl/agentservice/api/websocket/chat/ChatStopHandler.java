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

@Component
@RequiredArgsConstructor
public class ChatStopHandler implements MessageHandler<ChatStopCommand> {

    private final ChatDelivery chatDelivery;

    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.MESSAGE_STOP;
    }

    @Override
    public Class<ChatStopCommand> getMessageClass() {
        return ChatStopCommand.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, ChatStopCommand message) {
        AgentChatRequest request = message.getData();
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        if (sessionId == null || sessionId <= 0 || requestId == null || requestId.isBlank()) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.MESSAGE_STOP_FAILED,
                    sessionId, requestId, "会话或请求编号无效"));
            return;
        }
        chatDelivery.cancelChatByWebSocket(peer, request);
    }
}
