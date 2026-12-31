package com.putl.chatservice.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.chatservice.entity.MessageDO;
import com.putl.chatservice.mapper.MessageMapper;
import com.putl.chatservice.service.impl.MessageServiceImpl;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.DefaultMessageRouter;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import fun.amireux.chat.book.framework.websocket.server.PingMessageHandler;
import fun.amireux.chat.book.framework.websocket.server.WebSocketPublisherImpl;
import fun.amireux.chat.book.framework.websocket.server.WebSocketSessionManagerImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ChatMessageFlowTest {

    private final ObjectMapper json = new ObjectMapper();
    private final MessageMapper messages = mock(MessageMapper.class);
    private final UserClient users = mock(UserClient.class);
    private final MessagePublisher publisher = mock(MessagePublisher.class);
    private final ChatEnvelopeMessageHandler handler =
            new ChatEnvelopeMessageHandler(new MessageServiceImpl(messages, users), publisher);
    private final DefaultMessageRouter router = new DefaultMessageRouter(List.of(handler, new ChatMessageHandler(handler)));

    @Test
    void scopesTheUserToTheConnectionAndRestoresTheCallerEvenOnFailure() {
        var outer = UserInfo.builder().userId("outer").build();
        var ping = new DefaultMessageRouter(List.of(new PingMessageHandler(publisher)));
        var guest = new SocketPeer(null, "guest");
        var member = new SocketPeer("7", "member");
        doAnswer(call -> {
            SocketPeer peer = call.getArgument(0);
            assertThat(UserContext.getUserId()).isEqualTo(peer.userId());
            if (peer == guest) throw new IllegalStateException("connection closed");
            return null;
        }).when(publisher).sendToSession(any(), eq("PONG"));
        UserContext.setUser(outer);
        try {
            ping.route(guest, "{\"type\":\"PING\",\"userId\":\"other\"}");
            assertThat(UserContext.getUser()).isSameAs(outer);
            ping.route(member, "{\"type\":\"PING\"}");
            assertThat(UserContext.getUser()).isSameAs(outer);
            verify(publisher).sendToSession(guest, "PONG");
            verify(publisher).sendToSession(member, "PONG");
        } finally {
            UserContext.remove();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHAT", "chat"})
    void persistsAndAcknowledgesUsingTheAuthenticatedSender(String type) throws Exception {
        when(users.getFriendRelation(12)).thenAnswer(call -> {
            assertThat(UserContext.getUserId()).isEqualTo("7");
            return CommonResult.success(UserClient.MUTUAL_FOLLOW);
        });
        when(messages.insert(any(MessageDO.class))).thenAnswer(call -> {
            MessageDO message = call.getArgument(0);
            message.setId(42);
            assertThat(message.getSenderId()).isEqualTo(7);
            assertThat(message.getReceiverId()).isEqualTo(12);
            assertThat(message.getContent()).isEqualTo("hello");
            return 1;
        });

        router.route(new SocketPeer("7", "tab"), """
                {"type":"%s","requestId":"req-1","from":"99","data":{"to":"12","content":" hello "}}
                """.formatted(type));

        var sends = inOrder(messages, publisher);
        var ack = ArgumentCaptor.forClass(String.class);
        var push = ArgumentCaptor.forClass(String.class);
        sends.verify(messages).insert(any(MessageDO.class));
        sends.verify(publisher).sendToUserSessions(eq("7"), ack.capture());
        sends.verify(publisher).sendToUserSessions(eq("12"), push.capture());
        JsonNode response = json.readTree(ack.getValue());
        JsonNode delivered = json.readTree(push.getValue()).path("data");
        assertThat(response.path("requestId").asText()).isEqualTo("req-1");
        assertThat(response.path("data").path("data")).isEqualTo(delivered);
        assertThat(delivered.path("id").asInt()).isEqualTo(42);
        assertThat(delivered.path("sentTime").asText()).isNotBlank();
        assertThat(UserContext.getUserId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 503})
    void declinesNonFriendsAndUnavailableRelationshipChecks(int relation) throws Exception {
        when(users.getFriendRelation(12)).thenReturn(
                relation == 503 ? CommonResult.error(503, "unavailable") : CommonResult.success(relation));

        router.route(new SocketPeer("7", "tab"), """
                {"type":"CHAT","requestId":"req-2","data":{"receiverId":12,"content":"hello"}}
                """);

        verifyNoInteractions(messages);
        var reply = ArgumentCaptor.forClass(String.class);
        verify(publisher).sendToUserSessions(eq("7"), reply.capture());
        verifyNoMoreInteractions(publisher);
        JsonNode response = json.readTree(reply.getValue());
        assertThat(response.path("requestId").asText()).isEqualTo("req-2");
        assertThat(response.path("data").path("code").asInt()).isEqualTo(relation == 503 ? 503 : 400);
    }

    @Test
    void keepsTheLegacyFlatMessageWorking() {
        when(users.getFriendRelation(12)).thenReturn(CommonResult.success(UserClient.MUTUAL_FOLLOW));
        when(messages.insert(any(MessageDO.class))).thenAnswer(call -> {
            call.<MessageDO>getArgument(0).setId(42);
            return 1;
        });

        router.route(new SocketPeer("7", "tab"), """
                {"type":"chat","to":"12","content":"hello"}
                """);

        verify(messages).insert(any(MessageDO.class));
        verify(publisher).sendToUserSessions(eq("12"), any(String.class));
    }

    @Test
    void refusesCrossAccountDeliveryAndIgnoresALateCloseFromAnOldConnection() throws Exception {
        var sessions = new WebSocketSessionManagerImpl();
        var sockets = new WebSocketPublisherImpl(sessions);
        var old = mock(WebSocketSession.class);
        var current = mock(WebSocketSession.class);
        when(old.getId()).thenReturn("same");
        when(current.getId()).thenReturn("same");
        when(current.isOpen()).thenReturn(true);
        sessions.register("7", old);
        sessions.register("7", current);
        sessions.remove("7", old);
        sockets.sendToSession(new SocketPeer("8", "same"), "wrong account");
        sockets.sendToSession(new SocketPeer("7", "other"), "wrong tab");
        sockets.sendToSession(new SocketPeer("7", "same"), "reply");
        verify(old, never()).sendMessage(any());
        verify(current).sendMessage(new TextMessage("reply"));
        verify(current, times(1)).sendMessage(any());
    }

    @Test
    void writeFailureClosesOnlyTheFailedConnection() throws Exception {
        var sessions = new WebSocketSessionManagerImpl();
        var sockets = new WebSocketPublisherImpl(sessions);
        var broken = mock(WebSocketSession.class);
        var working = mock(WebSocketSession.class);
        when(broken.getId()).thenReturn("broken");
        when(working.getId()).thenReturn("working");
        when(broken.isOpen()).thenReturn(true);
        when(working.isOpen()).thenReturn(true);
        doThrow(new java.io.IOException("test write failure")).when(broken).sendMessage(any());
        sessions.register("7", broken);
        sessions.register("7", working);
        sockets.sendToUserSessions("7", "shared");
        verify(broken).close(CloseStatus.SERVER_ERROR);
        verify(working).sendMessage(new TextMessage("shared"));
        verify(working, never()).close(any());
    }

    @Test
    void closingOneTabLeavesTheOtherTabReceivingMessages() throws Exception {
        var sessions = new WebSocketSessionManagerImpl();
        var sockets = new WebSocketPublisherImpl(sessions);
        WebSocketSession first = mock(WebSocketSession.class);
        WebSocketSession second = mock(WebSocketSession.class);
        when(first.getId()).thenReturn("first-tab");
        when(second.getId()).thenReturn("second-tab");
        when(first.isOpen()).thenReturn(true);
        when(second.isOpen()).thenReturn(true);
        sessions.register("7", first);
        sessions.register("7", second);
        sockets.sendToUserSessions("7", "before close");
        sessions.remove("7", first);
        sockets.sendToUserSessions("7", "after close");

        verify(first).sendMessage(new TextMessage("before close"));
        verify(first, never()).sendMessage(new TextMessage("after close"));
        verify(second).sendMessage(new TextMessage("before close"));
        verify(second).sendMessage(new TextMessage("after close"));
    }
}
