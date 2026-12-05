package com.putl.agentservice.chat;

import com.putl.agentservice.mapper.entity.AgentMessageDO;

import java.util.List;

public interface ConversationWindow {

    List<AgentMessageDO> getRecentMessages(Integer sessionId);

    List<AgentMessageDO> appendMessage(Integer sessionId, List<AgentMessageDO> currentWindow, AgentMessageDO message);

    void invalidate(Integer sessionId);
}
