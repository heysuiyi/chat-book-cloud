package com.putl.chatservice.ws;

import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ChatMessageHandler implements MessageHandler<ChatEnvelopeMessage> {

    private final ChatEnvelopeMessageHandler envelopeHandler;

    @Override
    public String getType() {
        return "chat";
    }

    @Override
    public Class<ChatEnvelopeMessage> getMessageClass() {
        return ChatEnvelopeMessage.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, ChatEnvelopeMessage message) {
        envelopeHandler.handleMessage(peer, message);
    }
}
