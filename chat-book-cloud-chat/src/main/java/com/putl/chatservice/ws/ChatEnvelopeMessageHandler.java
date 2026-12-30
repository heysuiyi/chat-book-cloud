package com.putl.chatservice.ws;

import com.putl.chatservice.controller.vo.MessageVO;
import com.putl.chatservice.service.MessageService;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.SocketPeer;
import fun.amireux.chat.book.framework.websocket.server.MessageHandler;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatEnvelopeMessageHandler implements MessageHandler<ChatEnvelopeMessage> {

    private final MessageService messageService;
    private final MessagePublisher messagePublisher;

    @Override
    public String getType() {
        return "CHAT";
    }

    @Override
    public Class<ChatEnvelopeMessage> getMessageClass() {
        return ChatEnvelopeMessage.class;
    }

    @Override
    public void handleMessage(SocketPeer peer, ChatEnvelopeMessage message) {
        String userId = peer.userId();
        String requestId = message.getRequestId();
        DeliveredChatMessage delivered;
        try {
            ChatEnvelopeData data = message.getData();
            Integer senderId = Integer.parseInt(userId);
            Integer receiverId = resolveReceiverId(message);
            String content = data == null ? message.getContent() : data.getContent();
            String msgType = data == null ? message.getMsgType() : data.getMsgType();
            MessageVO saved = messageService.sendMessage(senderId, receiverId, content, msgType);
            delivered = DeliveredChatMessage.from(saved);
        } catch (NumberFormatException e) {
            sendError(peer, requestId, 400, "用户 ID 格式错误");
            return;
        } catch (IllegalArgumentException e) {
            sendError(peer, requestId, 400, e.getMessage());
            return;
        } catch (IllegalStateException e) {
            log.warn("好友关系校验失败，用户={}", userId, e);
            sendError(peer, requestId, 503, "暂时无法验证好友关系，请稍后重试");
            return;
        } catch (Exception e) {
            log.error("处理聊天消息失败，用户={}", userId, e);
            sendError(peer, requestId, 500, "消息发送失败，请稍后重试");
            return;
        }

        reply(peer, requestId, CommonResult.success(delivered), WebSocketResult.system("消息发送成功！"));
        messagePublisher.sendToUserSessions(delivered.to(), WebSocketResult.of("CHAT", delivered));
    }

    private void sendError(SocketPeer peer, String requestId, int code, String message) {
        reply(peer, requestId, CommonResult.error(code, message), WebSocketResult.error(message));
    }

    private void reply(SocketPeer peer, String requestId, CommonResult<?> result, String legacyResponse) {
        if (StringUtils.hasText(requestId)) {
            messagePublisher.sendToUserSessions(peer.userId(), WebSocketResult.of("CHAT_ACK", result, requestId));
        } else {
            messagePublisher.sendToSession(peer, legacyResponse);
        }
    }

    private Integer resolveReceiverId(ChatEnvelopeMessage message) {
        ChatEnvelopeData data = message.getData();
        if (data != null && data.getReceiverId() != null) {
            return data.getReceiverId();
        }
        String to = data == null ? message.getTo() : data.getTo();
        if (StringUtils.hasText(to)) {
            return Integer.parseInt(to.trim());
        }
        throw new IllegalArgumentException("接收方不能为空");
    }
}
