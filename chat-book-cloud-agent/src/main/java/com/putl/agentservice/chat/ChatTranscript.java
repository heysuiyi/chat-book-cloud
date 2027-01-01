package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.harness.ChatAgent;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.InteractionResponseRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.lang.reflect.Array;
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

    record Entry(AgentMessageDO message, WritingHistory history) {}

    Entry begin(AgentChatRequest request, ConversationTurns.Turn submission, String receipt, StreamingControl control) {
        int session = submission.sessionId();
        var history = submission.history();
        var replacement = submission.replacement();
        control.throwIfCancelled();
        if (history.load().continuation().isEmpty()) {
            var rows = messages.since(session, history.lastReply()).stream()
                    .filter(row -> replacement == null || !Objects.equals(row.getId(), replacement.getId())).toList();
            history.begin(rows);
        }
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
        var message = row.build();
        // 新版工具回执只写入私有会话，断线重试不重复插入页面消息。
        if (history.load().continuation().isEmpty()) messages.insert(message);
        return new Entry(message, history);
    }

    @Transactional
    public AgentMessageDO finish(Entry input, ChatProgress.Answer answer, ChatAgent.Turn turn, StreamingControl control) {
        return save(input, answer.type(), answer.content(), answer.payload(), turn, control);
    }

    @Transactional
    public AgentMessageDO confirmLegacy(Entry input, String confirmation, StreamingControl control) {
        return save(input, TEXT, confirmation, null, null, control);
    }

    private AgentMessageDO save(Entry input, String type, String content, Object payload,
                                ChatAgent.Turn turn, StreamingControl control) {
        control.throwIfCancelled();
        int session = input.message().getSessionId();
        var history = input.history();
        var usage = turn == null ? new AiInvocationResult<>(null, 0, 0, 0, null) : turn.reply();
        var message = AgentMessageDO.builder().sessionId(session).role(AgentMessageRole.ASSISTANT)
                .messageType(type).content(content).payload(replyPayload(payload, control))
                .tokenInput(usage.getTokenInput()).tokenOutput(usage.getTokenOutput()).latencyMs(usage.getLatencyMs())
                .build();
        messages.insert(message);
        history.complete(input.message(), content, turn == null || turn.outcome() == null ? null : turn.outcome().modelContext());
        history.finish(input.message().getId(), message.getId(), turn == null || turn.proposal() == null ? null : turn.proposal().approvalId());
        if (StringUtils.hasText(usage.getModel())) sessions.recordReplyModel(session, usage.getModel());
        return message;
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
