package com.putl.agentservice.api.websocket.draft;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.tool.ToolExecutor;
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

    @Resource
    private ToolExecutor tools;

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
        try {
            if (request.getApprovalId() != null) {
                tools.requireDraftAuthorization(userId, request);
            }
        } catch (IllegalArgumentException ex) {
            messagePublisher.sendToUser(userId, WebSocketResult.of(AgentStreamEventConstants.ARTIFACT_FAILED,
                    Map.of("sessionId", request.getSessionId(), "message", ex.getMessage())));
            return;
        }
        firstDraftService.generateDraftByWebSocket(userId, request);
    }
}
