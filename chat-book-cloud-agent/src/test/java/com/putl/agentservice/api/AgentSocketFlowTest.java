package com.putl.agentservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.api.websocket.chat.ChatCreateHandler;
import com.putl.agentservice.api.websocket.chat.ChatStopHandler;
import com.putl.agentservice.api.websocket.draft.DraftDelivery;
import com.putl.agentservice.api.websocket.draft.DraftGenerateHandler;
import com.putl.agentservice.api.websocket.draft.DraftStopHandler;
import com.putl.agentservice.chat.ChatConversation;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.draft.FirstDraftAuthorization;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.vo.SceneDecision;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.server.DefaultMessageRouter;
import fun.amireux.chat.book.framework.websocket.server.PingMessageHandler;
import fun.amireux.chat.book.framework.websocket.server.WebSocketHandler;
import fun.amireux.chat.book.framework.websocket.server.WebSocketPublisherImpl;
import fun.amireux.chat.book.framework.websocket.server.WebSocketSessionManagerImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AgentSocketFlowTest {
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final ChatConversation chat = mock(ChatConversation.class);
    private final WebSocketHandler sockets = new WebSocketHandler(List.of());
    private static final String CREATE = """
            {"type":"message.create","data":{"sessionId":37,"requestId":"req-1","content":"hi"}}
            """;

    AgentSocketFlowTest() {
        var sessions = new WebSocketSessionManagerImpl();
        var publisher = new WebSocketPublisherImpl(sessions);
        var runs = new ActiveStreams(queue::add, mock(DistributedRunCancellation.class));
        var delivery = new ChatDelivery(chat, new AgentChatProperties(), runs, publisher);
        var draft = new DraftDelivery(mock(FirstDraftService.class), mock(FirstDraftAuthorization.class), publisher, runs);
        var router = new DefaultMessageRouter(List.of(new ChatCreateHandler(delivery, publisher),
                new ChatStopHandler(delivery, publisher), new DraftGenerateHandler(draft, publisher),
                new DraftStopHandler(draft, publisher),
                new PingMessageHandler(publisher)));
        ReflectionTestUtils.setField(sockets, "sessionManager", sessions);
        ReflectionTestUtils.setField(sockets, "messageRouter", router);
    }

    private class Tab {
        final WebSocketSession socket = mock(WebSocketSession.class);
        final List<String> frames = new ArrayList<>();

        Tab(String user, String connection) throws Exception {
            when(socket.getId()).thenReturn(connection);
            when(socket.getAttributes()).thenReturn(new HashMap<>(java.util.Map.of("userId", user)));
            when(socket.isOpen()).thenReturn(true);
            doAnswer(call -> {
                frames.add(call.getArgument(0, TextMessage.class).getPayload());
                return null;
            }).when(socket).sendMessage(any());
            sockets.afterConnectionEstablished(socket);
        }

        void send(String command) throws Exception {
            sockets.handleMessage(socket, new TextMessage(command));
        }

        List<String> types() {
            return frames.stream().map(frame -> frame.equals("PONG") ? frame :
                    JsonUtil.parseTree(frame).path("type").asText()).toList();
        }

        JsonNode lastData() {
            return JsonUtil.parseTree(frames.get(frames.size() - 1)).path("data");
        }
    }

    private ChatConversation.Result result() {
        var user = AgentMessageDO.builder().id(1).role(AgentMessageRole.USER).build();
        var reply = AgentMessageDO.builder().id(2).role(AgentMessageRole.ASSISTANT)
                .messageType("text").content("完整回答").build();
        return new ChatConversation.Result(user, reply, new SceneDecision(), null, null, false, false, false);
    }

    @Test
    void routesAsyncReplyHeartbeatStopAndErrorsToTheRequestingTab() throws Exception {
        var first = new Tab("7", "first");
        var second = new Tab("7", "second");
        when(chat.respond(eq("7"), any(), any(), any())).thenAnswer(call -> {
            call.getArgument(3, ChatConversation.Events.class).delta().accept("完整回答");
            return result();
        });
        first.send(CREATE);
        second.send(CREATE.replace("req-1", "other"));
        assertThat(second.types()).containsExactly("message.failed");
        assertThat(second.lastData().path("requestId").asText()).isEqualTo("other");
        assertThat(queue).hasSize(1);
        queue.remove().run();
        first.send("""
                {"type":"PING"}
                """);
        first.send("""
                {"type":"message.stop","data":{"sessionId":37,"requestId":"req-1"}}
                """);
        first.send(CREATE.replace("hi", " "));
        assertThat(first.types()).containsExactly("message.started", "message.delta", "message.completed",
                "PONG", "message.stopped", "message.failed");
        assertThat(first.lastData().path("requestId").asText()).isEqualTo("req-1");
        assertThat(second.frames).hasSize(1);
    }
}
