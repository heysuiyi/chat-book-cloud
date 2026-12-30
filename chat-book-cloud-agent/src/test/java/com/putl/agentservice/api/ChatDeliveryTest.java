package com.putl.agentservice.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.api.http.AgentSessionController;
import com.putl.agentservice.chat.ChatActivity;
import com.putl.agentservice.chat.ChatConversation;
import com.putl.agentservice.chat.ConversationTurns;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.session.AgentSessionService;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatDeliveryTest {
    private static final SocketPeer PEER = new SocketPeer("7", "tab");
    private final ChatConversation conversation = mock(ChatConversation.class);
    private final MessagePublisher publisher = mock(MessagePublisher.class);
    private final ChatDelivery delivery = new ChatDelivery(conversation, new AgentChatProperties(),
            new ActiveStreams(Runnable::run, mock(DistributedRunCancellation.class)), publisher);

    @Test
    void streamsTheSameProgressAndPublicReplyOverSseAndWebSocket() throws Exception {
        when(conversation.respond(any(), any(), any(), any())).thenAnswer(call -> {
            ChatConversation.Events events = call.getArgument(3);
            events.activity().accept(new ChatActivity.Change(1,
                    new ChatActivity.Item("read", "tool", "读稿", "running", null, null), null));
            events.delta().accept("完整回复");
            var user = AgentMessageDO.builder().id(1).role(AgentMessageRole.USER).build();
            var reply = AgentMessageDO.builder().id(2).role(AgentMessageRole.ASSISTANT).messageType("text")
                    .content("完整回复").payload("{\"directReply\":true,\"private\":\"internal\"}").build();
            return new ChatConversation.Result(user, reply, new SceneDecision(), null, null, true, false, false);
        });

        var events = compareTransports("message.started", "message.activity", "message.delta", "message.completed");

        assertEquals("读稿", events.get(1).path("change").path("item").path("title").asText());
        assertEquals("完整回复", events.get(2).path("delta").asText());
        var completed = events.get(3);
        assertEquals(2, completed.path("assistantMessageId").asInt());
        assertEquals("完整回复", completed.path("finalMessage").path("content").asText());
        assertFalse(completed.toString().contains("internal"));
    }

    @ParameterizedTest
    @EnumSource(value = ModelDispatchException.Code.class, names = {"MODEL_QUEUE_TIMEOUT", "MODEL_CONTEXT_LIMIT"})
    void returnsDispatchFailureWithoutACompletionEventOnBothTransports(ModelDispatchException.Code code) throws Exception {
        when(conversation.respond(any(), any(), any(), any())).thenThrow(new ModelDispatchException(code));

        var events = compareTransports("message.started", "message.failed");

        assertEquals(code.name(), events.get(1).path("code").asText());
    }

    private List<JsonNode> compareTransports(String... types) throws Exception {
        var input = new AgentChatRequest();
        input.setSessionId(17);
        input.setRequestId("turn-9");
        input.setContent("你好");
        var controller = new AgentSessionController(mock(AgentSessionService.class), delivery, mock(ConversationTurns.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var pending = mvc.perform(post("/agent/session/chat/stream").contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtil.toJsonString(input))).andExpect(request().asyncStarted()).andReturn();
        String stream = mvc.perform(asyncDispatch(pending)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var frames = Arrays.asList(stream.strip().split("\\R\\R"));

        delivery.chatByWebSocket(PEER, input);
        var socket = ArgumentCaptor.forClass(String.class);
        verify(publisher, times(types.length)).sendToSession(eq(PEER), socket.capture());
        var sent = socket.getAllValues().stream().map(JsonUtil::parseTree).toList();

        assertEquals(types.length, frames.size());
        for (int i = 0; i < types.length; i++) {
            var event = sent.get(i);
            var frame = frames.get(i).split("\\Rdata:", 2);
            assertEquals("event:" + types[i], frame[0]);
            assertEquals(types[i], event.path("type").asText());
            var data = JsonUtil.parseTree(frame[1]);
            assertEquals(17, data.path("sessionId").asInt());
            assertEquals("turn-9", data.path("requestId").asText());
            assertEquals(event.path("data"), data);
        }
        return sent.stream().map(event -> event.path("data")).toList();
    }
}
