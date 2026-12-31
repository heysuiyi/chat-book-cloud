package com.putl.agentservice.api.websocket;

import com.putl.agentservice.api.ChatDelivery;
import com.putl.agentservice.api.websocket.draft.DraftDelivery;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.RunRequest;
import fun.amireux.chat.book.framework.websocket.domain.BaseMessage;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.function.BiConsumer;

import static com.putl.agentservice.constants.AgentStreamEventConstants.*;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class AgentCommands {
    private final ChatDelivery chat;
    private final DraftDelivery drafts;
    private final MessagePublisher publisher;

    @Getter
    @Setter
    public static class Command<R extends RunRequest> extends BaseMessage {
        private R data;
    }

    public static final class Chat extends Command<AgentChatRequest> {}
    public static final class Draft extends Command<GenerateDraftRequest> {}

    @Bean
    public MessageHandler<Chat> chatCreateHandler() {
        return new Handler<>(MESSAGE_CREATE, Chat.class, MESSAGE_FAILED, this::create);
    }

    @Bean
    public MessageHandler<Chat> chatStopHandler() {
        return new Handler<>(MESSAGE_STOP, Chat.class, MESSAGE_STOP_FAILED, chat::cancelChatByWebSocket);
    }

    @Bean
    public MessageHandler<Draft> draftGenerateHandler() {
        return new Handler<>(ARTIFACT_GENERATE, Draft.class, ARTIFACT_FAILED, this::generate);
    }

    @Bean
    public MessageHandler<Draft> draftStopHandler() {
        return new Handler<>(ARTIFACT_STOP, Draft.class, ARTIFACT_STOP_FAILED, drafts::cancelDraftGenerationByWebSocket);
    }

    private void create(SocketPeer peer, AgentChatRequest request) {
        String content = request.getContent() == null ? "" : request.getContent().trim();
        var response = request.getInteractionResponse();
        boolean answered = response != null && !CollectionUtils.isEmpty(response.getAnswers());
        if (content.isBlank() && !answered && !StringUtils.hasText(request.getToolResultApprovalId())) {
            publisher.sendToSession(peer, CommandFailure.of(MESSAGE_FAILED,
                    request.getSessionId(), request.getRequestId(), "消息内容不能为空"));
            return;
        }
        request.setContent(content);
        chat.chatByWebSocket(peer, request);
    }

    private void generate(SocketPeer peer, GenerateDraftRequest request) {
        if (!StringUtils.hasText(request.getApprovalId())) {
            publisher.sendToSession(peer, CommandFailure.of(ARTIFACT_FAILED,
                    request.getSessionId(), request.getRequestId(), "请先在创作会话中确认本次生成"));
            return;
        }
        drafts.generateDraftByWebSocket(peer, request);
    }

    @RequiredArgsConstructor
    private final class Handler<R extends RunRequest, C extends Command<R>> implements MessageHandler<C> {
        @Getter private final String type;
        @Getter private final Class<C> messageClass;
        private final String failed;
        private final BiConsumer<SocketPeer, R> dispatch;

        @Override
        public void handleMessage(SocketPeer peer, C message) {
            R request = message.getData();
            Integer sessionId = request == null ? null : request.getSessionId();
            String requestId = request == null ? null : request.getRequestId();
            if (sessionId == null || sessionId <= 0 || !StringUtils.hasText(requestId)) {
                publisher.sendToSession(peer, CommandFailure.of(failed, sessionId, requestId, "会话或请求编号无效"));
                return;
            }
            dispatch.accept(peer, request);
        }
    }
}
