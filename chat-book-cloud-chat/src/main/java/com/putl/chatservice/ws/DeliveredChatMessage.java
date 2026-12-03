package com.putl.chatservice.ws;

import com.putl.chatservice.controller.vo.MessageVO;

public record DeliveredChatMessage(Integer id, String from, String to, String content,
                                   String msgType, String sentTime) {

    static DeliveredChatMessage from(MessageVO message) {
        return new DeliveredChatMessage(message.getId(), message.getSenderId().toString(),
                message.getReceiverId().toString(), message.getContent(), message.getMsgType(),
                message.getSentTime().toString());
    }
}
