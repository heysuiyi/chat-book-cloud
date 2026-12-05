package com.putl.agentservice.api.websocket.draft;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.draft.FirstDraftService;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class DraftGenerateHandler implements MessageHandler<DraftGenerateCommand> {

    @Resource
    private FirstDraftService firstDraftService;

    @Resource
    private MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.ARTIFACT_GENERATE;
    }

    @Override
    public Class<DraftGenerateCommand> getMessageClass() {
        return DraftGenerateCommand.class;
    }

    @Override
    public void handleMessage(String userId, DraftGenerateCommand message) {
        GenerateDraftRequest request = message.getData();
        if (request == null || request.getSessionId() == null || request.getSessionId() <= 0) {
            messagePublisher.sendToUser(userId, WebSocketResult.of(AgentStreamEventConstants.ARTIFACT_FAILED, Map.of("message", "会话不存在或已失效")));
            return;
        }
        if (request.getApprovalId() == null || request.getApprovalId().isBlank()) {
            messagePublisher.sendToUser(userId, WebSocketResult.of(AgentStreamEventConstants.ARTIFACT_FAILED,
                    Map.of("sessionId", request.getSessionId(), "message", "请先在创作会话中确认本次生成")));
            return;
        }
        firstDraftService.generateDraftByWebSocket(userId, request);
    }
}
