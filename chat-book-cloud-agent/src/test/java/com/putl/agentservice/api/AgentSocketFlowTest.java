package com.putl.agentservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.api.websocket.AgentCommands;
import com.putl.agentservice.api.websocket.RunResumeHandler;
import com.putl.agentservice.api.websocket.draft.DraftDelivery;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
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
    private static final String RESUME = """
            {"type":"run.resume","data":{"sessionId":37,"requestId":"req-1","kind":"chat"}}
            """;

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();

    AgentSocketFlowTest() {
        var sessions = new WebSocketSessionManagerImpl();
        var publisher = new WebSocketPublisherImpl(sessions);
        var runs = new ActiveStreams(queue::add, mock(DistributedRunCancellation.class));
        var delivery = new ChatDelivery(chat, new AgentChatProperties(), runs, publisher);
        var draft = new DraftDelivery(mock(FirstDraftService.class), mock(FirstDraftAuthorization.class), publisher, runs);
        context.registerBean(WebSocketPublisherImpl.class, () -> publisher);
        context.registerBean(ActiveStreams.class, () -> runs);
        context.registerBean(ChatDelivery.class, () -> delivery);
        context.registerBean(DraftDelivery.class, () -> draft);
        context.register(AgentCommands.class, RunResumeHandler.class, PingMessageHandler.class, DefaultMessageRouter.class);
        context.refresh();
        var router = context.getBean(DefaultMessageRouter.class);
        ReflectionTestUtils.setField(sockets, "sessionManager", sessions);
        ReflectionTestUtils.setField(sockets, "messageRouter", router);
    }

    @AfterEach
    void close() {
        context.close();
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
    void rejectsInvalidCommandsBeforeStartingOrStoppingRuns() throws Exception {
        var tab = new Tab("7", "invalid");
        tab.send("{\"type\":\"message.create\"}");
        tab.send("""
                {"type":"message.stop","data":{"requestId":"bad","sessionId":0}}
                """);
        tab.send("""
                {"type":"artifact.stop","data":{"requestId":"  ","sessionId":37}}
                """);
        tab.send("""
                {"type":"artifact.generate","data":{"sessionId":37,"requestId":"no-approval"}}
                """);
        assertThat(tab.types()).containsExactly("message.failed", "message.stop_failed",
                "artifact.stop_failed", "artifact.failed");
        assertThat(tab.lastData().path("message").asText()).contains("确认");
        assertThat(tab.lastData().path("requestId").asText()).isEqualTo("no-approval");
        assertThat(tab.lastData().path("sessionId").asInt()).isEqualTo(37);
        assertThat(queue).isEmpty();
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

    @Test
    void transportFailureClosesTheBrokenSocketAndPreservesTheRunForReconnection() throws Exception {
        var original = new Tab("7", "broken");
        var other = new Tab("7", "other");
        when(chat.respond(any(), any(), any(), any())).thenReturn(result());
        original.send(CREATE);
        sockets.handleTransportError(original.socket, new java.io.IOException("connection reset"));
        verify(original.socket).close(CloseStatus.SERVER_ERROR);
        verify(other.socket, never()).close(any());
        var replacement = new Tab("7", "new");
        replacement.send(RESUME);
        sockets.afterConnectionClosed(original.socket, CloseStatus.SERVER_ERROR);
        queue.remove().run();
        assertThat(original.frames).isEmpty();
        assertThat(other.frames).isEmpty();
        assertThat(replacement.types()).containsExactly("run.state", "message.started", "message.completed");
        assertThat(replacement.lastData().path("finalMessage").path("content").asText()).isEqualTo("完整回答");
    }

    @Test
    void resumesOnlyTheExactRunAndDeliversFullTextEvenWhenDeltasWereLost() throws Exception {
        var original = new Tab("7", "old");
        var other = new Tab("7", "other");
        var stranger = new Tab("8", "stranger");
        var reconnected = new Tab("7", "reconnected");
        when(chat.respond(any(), any(), any(), any())).thenAnswer(call -> {
            var events = call.getArgument(3, ChatConversation.Events.class);
            sockets.afterConnectionClosed(original.socket, CloseStatus.NO_STATUS_CODE);
            events.delta().accept("完整");
            stranger.send(RESUME);
            other.send(RESUME.replace("req-1", "stale"));
            other.send(RESUME.replace("37", "38"));
            other.send(RESUME.replace("chat", "draft"));
            reconnected.send(RESUME);
            events.delta().accept("回答");
            return result();
        });
        original.send(CREATE);
        queue.remove().run();
        assertThat(original.types()).containsExactly("message.started");
        assertThat(stranger.lastData().path("active").asBoolean()).isFalse();
        assertThat(other.types()).containsExactly("run.state", "run.state", "run.state");
        assertThat(other.frames).allSatisfy(frame -> assertThat(frame).contains("\"active\":false"));
        assertThat(reconnected.types()).containsExactly("run.state", "message.delta", "message.completed");
        assertThat(reconnected.frames.get(0)).contains("\"active\":true");
        assertThat(reconnected.lastData().path("finalMessage").path("content").asText()).isEqualTo("完整回答");
        reconnected.send(RESUME);
        assertThat(reconnected.lastData().path("active").asBoolean()).isFalse();
        verify(chat, times(1)).respond(any(), any(), any(), any());
    }

    @Test
    void resumesAndStopsADraftWithoutDeliveringToTheNewestTab() throws Exception {
        var first = new Tab("7", "first");
        var resumed = new Tab("7", "second");
        var newest = new Tab("7", "third");
        first.send("""
                {"type":"artifact.generate","data":{"sessionId":37,"requestId":"req-1","approvalId":"approved"}}
                """);
        resumed.send(RESUME.replace("chat", "draft"));
        assertThat(resumed.lastData().path("active").asBoolean()).isTrue();
        resumed.send("""
                {"type":"artifact.stop","data":{"sessionId":37,"requestId":"req-1"}}
                """);
        queue.remove().run();
        assertThat(resumed.types()).containsExactly("run.state", "artifact.stopped");
        assertThat(first.frames).isEmpty();
        assertThat(newest.frames).isEmpty();
    }
}
