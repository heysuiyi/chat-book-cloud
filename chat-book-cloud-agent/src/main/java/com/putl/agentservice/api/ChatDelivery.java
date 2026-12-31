package com.putl.agentservice.api;

import com.putl.agentservice.api.ActiveStreams.Handle;
import com.putl.agentservice.chat.ChatConversation;
import com.putl.agentservice.chat.PublicChatMessages;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchPayloads;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.vo.AgentChatResponse;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

import static com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind.CHAT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentStreamEventConstants.*;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatDelivery {
    private final ChatConversation conversation;
    private final AgentChatProperties properties;
    private final ActiveStreams streams;
    private final MessagePublisher publisher;

    public AgentChatResponse chat(AgentChatRequest request) {
        var result = conversation.respond(UserContext.getUserId(), request, StreamingControl.noop(), ChatConversation.Events.SILENT);
        var scene = result.scene();
        return AgentChatResponse.builder().reply(result.assistant().getContent())
                .message(PublicChatMessages.toResponse(result.assistant()))
                .currentScene(scene.getCurrentScene()).nextScene(scene.getNextScene()).switchReason(scene.getSwitchReason())
                .assistantAction(scene.getAssistantAction()).draftReadiness(scene.getDraftReadiness())
                .writingNotebook(result.notebook()).directReply(result.direct()).build();
    }

    public SseEmitter chatStream(AgentChatRequest request) {
        var emitter = new SseEmitter(Math.max(1000L, properties.getStreamTimeoutMs()));
        var run = new AgentRunControl(UserContext.getUserId(), request.getSessionId(), request.getRequestId());
        emitter.onCompletion(() -> run.cancel("SSE closed"));
        emitter.onTimeout(() -> run.cancel("SSE timed out"));
        emitter.onError(error -> run.cancel("SSE failed"));
        streams.submit(() -> streamSse(request, run, emitter));
        return emitter;
    }

    private void streamSse(AgentChatRequest request, AgentRunControl run, SseEmitter emitter) {
        try {
            stream(request, run, (event, data) -> {
                try {
                    emitter.send(SseEmitter.event().name(event).data(data));
                } catch (IOException disconnected) {
                    throw new IllegalStateException("SSE 发送失败", disconnected);
                }
            });
            emitter.complete();
        } catch (Exception failure) {
            try {
                emitter.send(SseEmitter.event().name(MESSAGE_FAILED).data(error(request, failure)));
                emitter.complete();
            } catch (Exception disconnected) {
                emitter.completeWithError(failure);
            }
        }
    }

    public void chatByWebSocket(SocketPeer peer, AgentChatRequest request) {
        Handle run;
        try {
            run = streams.chat(peer, request.getSessionId(), request.getRequestId(), request.replacesMessage());
        } catch (IllegalStateException busy) {
            send(peer, MESSAGE_FAILED, error(request, busy));
            return;
        }
        if (run == null) return;
        streams.submit(run, () -> streamSocket(request, run),
                failure -> sendActive(run, MESSAGE_FAILED, error(request, failure)));
    }

    private void streamSocket(AgentChatRequest request, Handle run) {
        try {
            stream(request, run, (event, data) -> sendActive(run, event, data));
        } catch (StreamingCancelledException cancelled) {
            if (run.getRequestId() == null || streams.isCurrent(run)) {
                run.finishDelivery();
                stopped(run.recipient(), request);
            }
        } catch (Exception failure) {
            sendActive(run, MESSAGE_FAILED, error(request, failure));
        }
    }

    private void stream(AgentChatRequest request, AgentRunControl run, BiConsumer<String, Map<String, Object>> send) {
        try (var watch = streams.watch(CHAT, run)) {
            run.throwIfCancelled();
            run.observeDispatch(status -> send.accept(MESSAGE_STATUS, ModelDispatchPayloads.correlate(
                    ModelDispatchPayloads.status(run.getSessionId(), status), run.getRequestId())));
            var start = payload(request, "statusText", "正在准备回复...");
            start.put("renderHint", "text_preview");
            send.accept(MESSAGE_STARTED, start);
            var events = new ChatConversation.Events(
                    delta -> send.accept(MESSAGE_DELTA, payload(request, "delta", delta)),
                    change -> send.accept(MESSAGE_ACTIVITY, payload(request, "change", change)));
            var result = conversation.respond(run.getUserId(), request, run, events);
            run.throwIfCancelled();
            boolean resumed = run instanceof Handle handle && handle.finishDelivery();
            send.accept(MESSAGE_COMPLETED, completed(request, result, resumed));
        }
    }

    public void cancelChatByWebSocket(SocketPeer peer, AgentChatRequest request) {
        boolean delivered = streams.stop(CHAT, peer.userId(), request.getSessionId(), request.getRequestId());
        if (request.getRequestId() == null) return;
        if (delivered) stopped(peer, request);
        else send(peer, MESSAGE_STOP_FAILED, payload(request, "message", "暂时无法确认停止回复，请重试"));
    }

    private void stopped(SocketPeer peer, AgentChatRequest request) {
        send(peer, MESSAGE_STOPPED, payload(request, "statusText", "已停止回复，你可以修改后重新发送"));
    }

    private void sendActive(Handle run, String type, Map<String, Object> payload) {
        if (MESSAGE_FAILED.equals(type)) run.finishDelivery();
        if (!run.isCancelled() && streams.isCurrent(run)) send(run.recipient(), type, payload);
    }

    private void send(SocketPeer peer, String type, Map<String, Object> payload) {
        publisher.sendToSession(peer, WebSocketResult.of(type, payload));
    }

    private static Map<String, Object> payload(AgentChatRequest request, String key, Object value) {
        var data = new LinkedHashMap<String, Object>();
        data.put("sessionId", request.getSessionId());
        data.put(key, value);
        return ModelDispatchPayloads.correlate(data, request.getRequestId());
    }

    private static Map<String, Object> error(AgentChatRequest request, Exception failure) {
        if (failure.getCause() != null) log.warn("Chat failed. sessionId={}", request.getSessionId(), failure);
        var data = payload(request, "message", Objects.toString(failure.getMessage(), ""));
        ModelDispatchPayloads.describeFailure(data, failure);
        return data;
    }

    private static Map<String, Object> completed(AgentChatRequest request, ChatConversation.Result result, boolean resumed) {
        var data = payload(request, "directReply", result.direct());
        var assistant = result.assistant();
        var user = result.user();
        if (assistant.getId() != null) data.put("assistantMessageId", assistant.getId());
        if (user.getRole() == AgentMessageRole.USER && user.getId() != null) data.put("userMessageId", user.getId());
        boolean edited = request.replacesMessage();
        if (edited) {
            if (request.getReplaceMessageId() != null) data.put("replacedMessageId", request.getReplaceMessageId());
            if (request.getReplaceRequestId() != null) data.put("replacedRequestId", request.getReplaceRequestId());
            if (request.getExpectedReplyId() != null) data.put("replacedReplyId", request.getExpectedReplyId());
            data.put("userMessage", PublicChatMessages.toResponse(user));
        }
        // 重新连接后可能缺失部分增量，以已保存的完整回答为准。
        if (resumed) data.put("resumed", true);
        if (resumed || edited || result.direct() || !TEXT.equals(assistant.getMessageType()) || result.replacePreview()) {
            data.put("finalMessage", PublicChatMessages.toResponse(assistant));
        }
        var scene = result.scene();
        data.put("currentScene", scene.getCurrentScene());
        data.put("nextScene", scene.getNextScene());
        data.put("switchReason", Objects.toString(scene.getSwitchReason(), ""));
        data.put("assistantAction", scene.getAssistantAction());
        data.put("draftReadiness", scene.getDraftReadiness());
        data.put("writingNotebook", result.notebook());
        data.put("contextUsage", PublicChatMessages.ContextUsage.from(result.usage()));
        data.put("telemetry", Map.of("previewFallbackApplied", result.fallback()));
        return data;
    }
}
