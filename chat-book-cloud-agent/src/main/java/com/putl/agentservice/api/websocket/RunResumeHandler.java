package com.putl.agentservice.api.websocket;

import com.putl.agentservice.api.ActiveStreams;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind;
import fun.amireux.chat.book.framework.websocket.domain.BaseMessage;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.stereotype.Component;

import java.util.Map;

import static com.putl.agentservice.constants.AgentStreamEventConstants.RUN_RESUME;
import static com.putl.agentservice.constants.AgentStreamEventConstants.RUN_STATE;

/** 只接续当前运行，绝不重新提交聊天、写作或审批命令。 */
@Component
@RequiredArgsConstructor
public class RunResumeHandler implements MessageHandler<RunResumeHandler.Command> {
    private final ActiveStreams streams;
    private final MessagePublisher publisher;

    public record Data(String kind, Integer sessionId, String requestId) {}

    @Getter
    @Setter
    public static class Command extends BaseMessage {
        private Data data;
    }

    @Override
    public String getType() {
        return RUN_RESUME;
    }

    @Override
    public Class<Command> getMessageClass() {
        return Command.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, Command message) {
        var data = message.getData();
        if (data == null || data.sessionId() == null || data.requestId() == null) return;
        Kind kind;
        if ("chat".equals(data.kind())) kind = Kind.CHAT;
        else if ("draft".equals(data.kind())) kind = Kind.DRAFT;
        else return;
        boolean active = streams.resume(kind, peer, data.sessionId(), data.requestId());
        publisher.sendToSession(peer, WebSocketResult.of(RUN_STATE, Map.of(
                "kind", data.kind(), "sessionId", data.sessionId(), "requestId", data.requestId(), "active", active)));
    }
}
