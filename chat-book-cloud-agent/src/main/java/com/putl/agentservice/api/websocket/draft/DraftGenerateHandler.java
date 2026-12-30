package com.putl.agentservice.api.websocket.draft;

import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.api.websocket.CommandFailure;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DraftGenerateHandler implements MessageHandler<DraftGenerateCommand> {

    private final DraftDelivery delivery;

    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.ARTIFACT_GENERATE;
    }

    @Override
    public Class<DraftGenerateCommand> getMessageClass() {
        return DraftGenerateCommand.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, DraftGenerateCommand message) {
        GenerateDraftRequest request = message.getData();
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        if (sessionId == null || sessionId <= 0 || requestId == null || requestId.isBlank()) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.ARTIFACT_FAILED,
                    sessionId, requestId, "会话或请求编号无效"));
            return;
        }
        if (request.getApprovalId() == null || request.getApprovalId().isBlank()) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.ARTIFACT_FAILED,
                    sessionId, requestId, "请先在创作会话中确认本次生成"));
            return;
        }
        delivery.generateDraftByWebSocket(peer, request);
    }
}
