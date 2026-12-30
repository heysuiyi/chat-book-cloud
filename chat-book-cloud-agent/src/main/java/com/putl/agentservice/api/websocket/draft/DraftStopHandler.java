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
public class DraftStopHandler implements MessageHandler<DraftStopCommand> {

    private final DraftDelivery delivery;

    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return AgentStreamEventConstants.ARTIFACT_STOP;
    }

    @Override
    public Class<DraftStopCommand> getMessageClass() {
        return DraftStopCommand.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, DraftStopCommand message) {
        GenerateDraftRequest request = message.getData();
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        if (sessionId == null || sessionId <= 0 || requestId == null || requestId.isBlank()) {
            messagePublisher.sendToSession(peer, CommandFailure.of(AgentStreamEventConstants.ARTIFACT_STOP_FAILED,
                    sessionId, requestId, "会话或请求编号无效"));
            return;
        }
        delivery.cancelDraftGenerationByWebSocket(peer, request);
    }
}
