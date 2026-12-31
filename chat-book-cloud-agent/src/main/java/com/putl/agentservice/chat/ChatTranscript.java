package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.InteractionResponseRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.lang.reflect.Array;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.TEXT;
import static com.putl.agentservice.constants.AgentMessageTypeConstants.TOOL_RESULT;

@Component
@RequiredArgsConstructor
public class ChatTranscript {
    private final AgentMessageMapper messages;
    private final AgentSessionMapper sessions;
    private final ConversationWindow window;

    record Entry(AgentMessageDO message, List<AgentMessageDO> history) {}

    Entry begin(AgentChatRequest request, AgentMessageDO replacement, String receipt, StreamingControl control) {
        Integer session = request.getSessionId();
        if (replacement != null) window.invalidate(session);
        var history = window.getRecentMessages(session);
        control.throwIfCancelled();
        // 编辑请求已由 ConversationTurns 在事务内替换尾部。只能使用落库后的内容。
        if (replacement != null) return new Entry(replacement, history);

        var row = AgentMessageDO.builder().sessionId(session).tokenInput(0).tokenOutput(0).latencyMs(0);
        var form = request.getInteractionResponse();
        if (receipt != null) {
            row.role(AgentMessageRole.SYSTEM).messageType(TOOL_RESULT).content(receipt);
        } else if (form != null && form.getAnswers() != null && !form.getAnswers().isEmpty()) {
            row.role(AgentMessageRole.USER).messageType(TEXT).content(render(form))
                    .payload(JsonUtil.toJsonString(Map.of("interactionResponse", form)));
        } else {
            if (!StringUtils.hasText(request.getContent())) throw new IllegalArgumentException("消息内容不能为空");
            row.role(AgentMessageRole.USER).messageType(TEXT).content(request.getContent().trim());
            // 取消或失败时客户端收不到完成事件里的 userMessageId。只在服务端用请求编号核对原提问。
            if (StringUtils.hasText(request.getRequestId())) {
                row.payload(JsonUtil.toJsonString(Map.of("requestId", request.getRequestId())));
            }
        }
        return append(row.build(), history);
    }

    Entry recordAction(int session, Entry input, String type, String content, Object payload, StreamingControl control) {
        control.throwIfCancelled();
        return append(AgentMessageDO.builder().sessionId(session).role(AgentMessageRole.ASSISTANT)
                .messageType(type).content(content).payload(replyPayload(payload, control))
                .tokenInput(0).tokenOutput(0).latencyMs(0).build(), input.history());
    }

    Entry withToolContext(int session, Entry input, String context, StreamingControl control) {
        if (context == null) return input;
        control.throwIfCancelled();
        var receipt = append(AgentMessageDO.builder().sessionId(session).role(AgentMessageRole.SYSTEM)
                .messageType(TOOL_RESULT).content(context).tokenInput(0).tokenOutput(0).latencyMs(0).build(), input.history());
        return new Entry(input.message(), receipt.history());
    }

    Entry finish(int session, Entry input, ChatProgress.Answer answer, AiInvocationResult<?> usage,
                 StreamingControl control) {
        var message = AgentMessageDO.builder().sessionId(session).role(AgentMessageRole.ASSISTANT)
                .messageType(answer.type()).content(answer.content()).payload(replyPayload(answer.payload(), control))
                .tokenInput(usage.getTokenInput()).tokenOutput(usage.getTokenOutput()).latencyMs(usage.getLatencyMs())
                .build();
        control.throwIfCancelled();
        var entry = append(message, input.history());
        if (StringUtils.hasText(usage.getModel())) sessions.recordReplyModel(session, usage.getModel());
        return entry;
    }

    // 请求编号仅供服务端恢复时比对，PublicChatMessages 不公开该字段。
    private static String replyPayload(Object payload, StreamingControl control) {
        if (control instanceof AgentRunControl run && StringUtils.hasText(run.getRequestId())) {
            var mapper = JsonUtil.getObjectMapper();
            ObjectNode data = payload == null ? mapper.createObjectNode() : mapper.valueToTree(payload);
            data.put("requestId", run.getRequestId());
            return data.toString();
        }
        return payload == null ? null : JsonUtil.toJsonString(payload);
    }

    private Entry append(AgentMessageDO message, List<AgentMessageDO> history) {
        messages.insert(message);
        return new Entry(message, window.appendMessage(message.getSessionId(), history, message));
    }

    private static String render(InteractionResponseRequest form) {
        var lines = new StringJoiner("\n").add("[STRUCTURED_FORM_RESPONSE]");
        if (StringUtils.hasText(form.getTitle())) lines.add("表单标题: " + form.getTitle().trim());
        if (StringUtils.hasText(form.getDescription())) lines.add("表单说明: " + form.getDescription().trim());
        if (StringUtils.hasText(form.getFormId())) lines.add("表单ID: " + form.getFormId().trim());
        for (var answer : form.getAnswers()) {
            if (answer == null) continue;
            var label = StringUtils.hasText(answer.getQuestionLabel()) ? answer.getQuestionLabel() : answer.getQuestionId();
            String value = renderValue(answer.getValue());
            if (StringUtils.hasText(label) && !value.isBlank()) lines.add("- " + label.trim() + ": " + value);
        }
        return lines.toString();
    }

    private static String renderValue(Object value) {
        if (value == null) return "";
        if (value instanceof Map<?, ?>) return JsonUtil.toJsonString(value);
        var values = new StringJoiner("、");
        if (value instanceof Iterable<?> items) {
            items.forEach(item -> addValue(values, item));
        } else if (value.getClass().isArray()) {
            for (int i = 0; i < Array.getLength(value); i++) addValue(values, Array.get(value, i));
        } else {
            return value.toString().trim();
        }
        return values.toString();
    }

    private static void addValue(StringJoiner values, Object value) {
        String item = Objects.toString(value, "").trim();
        if (!item.isBlank()) values.add(item);
    }
}
