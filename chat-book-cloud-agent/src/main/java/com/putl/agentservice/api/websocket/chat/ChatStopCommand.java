package com.putl.agentservice.api.websocket.chat;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.AgentChatRequest;
import fun.amireux.chat.book.framework.websocket.domain.BaseMessage;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class ChatStopCommand extends BaseMessage {

    private AgentChatRequest data;

    public ChatStopCommand() {
        super(AgentStreamEventConstants.MESSAGE_STOP);
    }
}
