package fun.amireux.chat.book.framework.websocket.server;

import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.utils.BeanUtil;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.domain.BaseMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class DefaultMessageRouter implements MessageRouter {

    private final Map<String, MessageHandler<?>> handlers = new HashMap<>();

    public DefaultMessageRouter(List<MessageHandler<?>> handlerList) {
        // 自动收集所有实现 MessageHandler 的 Bean
        handlerList.forEach(handler -> {
            handlers.put(handler.getType(), handler);
            log.info("注册 WebSocket 消息处理器: type={}, class={}", handler.getType(), handler.getClass().getName());
        });
    }

    @Override
    public void route(SocketPeer peer, String rawMessage) {
        try {
            JsonNode envelope = JsonUtil.parseTree(rawMessage);
            if (envelope == null || !envelope.has("type")) {
                log.warn("消息格式错误，缺少 type 字段，connectionId={}", peer.connectionId());
                return;
            }
            String type = envelope.get("type").asText();
            var handler = handlers.get(type);
            if (handler == null) {
                log.warn("未找到该消息类型的处理程序: {}", type);
                return;
            }
            dispatch(peer, envelope, handler);
        } catch (Exception e) {
            log.error("处理消息时发生错误: {}", e.getMessage(), e);
        }
    }

    private <M extends BaseMessage> void dispatch(SocketPeer peer, JsonNode envelope, MessageHandler<M> handler) {
        M message = BeanUtil.toBean(envelope, handler.getMessageClass());
        var previous = UserContext.getUser();
        try {
            // 身份只来自当前连接。匿名连接也要隔离调用线程原有的上下文。
            if (peer.userId() == null) UserContext.remove();
            else UserContext.setUser(UserInfo.builder().userId(peer.userId()).build());
            handler.handleMessage(peer, message);
        } finally {
            if (previous == null) UserContext.remove();
            else UserContext.setUser(previous);
        }
    }
}
