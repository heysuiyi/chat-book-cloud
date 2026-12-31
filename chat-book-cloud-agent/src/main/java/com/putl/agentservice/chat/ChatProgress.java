package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.harness.ChatAgent;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.workspace.DraftProposal;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.util.CollectionUtils;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Consumer;

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;

/** 一条消息的预览和活动。仅最后一次模型调用的可见正文可以参与回填。 */
final class ChatProgress implements ChatAgent.Output, AutoCloseable {
    private final ChatActivity activity = new ChatActivity();
    private final StringBuilder preview = new StringBuilder();
    private final Consumer<String> deltas;
    private final StreamingControl control;
    private final ChatMetrics metrics;
    private WritingTool operation;

    ChatProgress(StreamingControl control, ChatConversation.Events events, ChatMetrics metrics) {
        this.control = control;
        this.deltas = events.delta();
        this.metrics = metrics;
        activity.observe(events.activity());
    }

    @Override
    public Consumer<String> startPreview() {
        preview.setLength(0);
        int call = ++metrics.modelCalls;
        if (control instanceof AgentRunControl run) {
            String id = "thinking:" + call;
            run.observeReasoningSummary((item, delta) -> activity.appendSummary("summary:" + call + ":" + item, delta));
            run.observeReasoningState(active -> activity.setThinking(id, active));
            run.observeReasoningContent(delta -> activity.appendThinking(id, delta));
        }
        return this::emit;
    }

    private void emit(String delta) {
        control.throwIfCancelled();
        preview.append(delta);
        metrics.delta(preview.length());
        deltas.accept(delta);
    }

    @Override
    public void draftProgress(String status, String title) {
        activity.finishThinking();
        activity.update(new ChatActivity.Item("read-draft", "tool", "读取当前稿件", status,
                "failed".equals(status) ? "未能读取关联稿件" : title, null));
    }

    void beginOperation(WritingTool tool) {
        activity.finishThinking();
        operation = tool;
        operationStatus("running");
    }

    private void operationStatus(String status) {
        activity.update(new ChatActivity.Item("operation", "tool", operation.title(), status, null, null));
    }

    boolean requiresFinalMessage(Answer answer) {
        return operation != null || answer.mismatch();
    }

    @Override
    public void close() {
        if (control instanceof AgentRunControl run) {
            run.observeReasoningSummary(null);
            run.observeReasoningState(null);
            run.observeReasoningContent(null);
        }
    }

    record Answer(String type, String content, Object payload, boolean direct, boolean mismatch, boolean fallback) {}

    Answer approval(DraftProposal proposal, AiInvocationResult.ContextUsage usage) {
        // 提案尚未执行，模型的预览可能已把它描述为成功。历史记录只保存真实动作。
        String text = "提议" + proposal.title() + "。";
        activity.update(new ChatActivity.Item(proposal.approvalId(), "tool", proposal.title(),
                "awaiting_approval", null, proposal.approvalId()));
        var payload = activity.attachTo(proposal, metrics.elapsedMillis());
        return new Answer(TOOL_APPROVAL, text, withUsage(payload, usage), false,
                !preview.isEmpty() && !text.equals(preview.toString().trim()), false);
    }

    Answer resolve(ChatAgent.Turn turn, NotebookMode mode, boolean updateNotebook, Integer replyTo) {
        activity.finishThinking();
        var raw = turn.reply().getData();
        metrics.previewMode = turn.previewMode();
        if (turn.proposal() != null) return approval(turn.proposal(), turn.reply().getContextUsage());
        if (operation != null) {
            var outcome = turn.outcome();
            operationStatus(outcome == null ? "failed" : "completed");
            var payload = new LinkedHashMap<String, Object>();
            if (outcome != null) {
                var receipt = new LinkedHashMap<String, Object>();
                receipt.put("tool", outcome.tool().id());
                if (outcome.articleId() != null) receipt.put("articleId", outcome.articleId());
                payload.put("operation", receipt);
            }
            // 只采用实际结果或拒绝原因，不能用模型预览回填失败的操作。
            var details = activity.attachTo(payload, metrics.elapsedMillis());
            return new Answer(TEXT, raw.getContent(), withUsage(details, turn.reply().getContextUsage()),
                    false, !raw.getContent().contentEquals(preview), false);
        }
        String type = TEXT;
        String text = Objects.toString(raw.getContent(), "").trim();
        Object payload = null;
        if (INTERACTIVE_FORM.equalsIgnoreCase(Objects.toString(raw.getMessageType(), "").trim())) {
            if (mode == NotebookMode.CHAT) text = inlineQuestion(text, raw);
            else {
                type = INTERACTIVE_FORM;
                payload = raw.getPayload();
            }
        }

        String visible = preview.toString().trim();
        boolean mismatch = !visible.isBlank() && !visible.equals(text);
        boolean fallback = mismatch && (text.isBlank() || visible.startsWith(text));
        if (fallback) text = visible;
        if (preview.isEmpty() && TEXT.equals(type) && !text.isBlank()) {
            metrics.previewMode = "completion_fallback";
            emit(text);
        }
        boolean direct = !updateNotebook && TEXT.equals(type);
        if (direct) {
            var link = new LinkedHashMap<String, Object>();
            link.put("directReply", true);
            if (replyTo != null) link.put("replyToMessageId", replyTo);
            payload = link;
        }
        payload = activity.attachTo(payload, metrics.elapsedMillis());
        return new Answer(type, text, withUsage(payload, turn.reply().getContextUsage()), direct, mismatch, fallback);
    }

    private static String inlineQuestion(String text, AgentAssistantMessage raw) {
        var form = raw.getPayload();
        if (form == null || CollectionUtils.isEmpty(form.getQuestions())) return text;
        var first = form.getQuestions().get(0);
        String question = first == null ? "" : Objects.toString(first.getLabel(), "").trim();
        if (question.isEmpty() || text.contains(question)) return text;
        return text.isEmpty() ? question : text + "\n\n" + question;
    }

    private static Object withUsage(Object payload, AiInvocationResult.ContextUsage usage) {
        if (usage == null) return payload;
        var mapper = JsonUtil.getObjectMapper();
        ObjectNode value = payload == null ? mapper.createObjectNode() : mapper.valueToTree(payload);
        value.set("contextUsage", mapper.valueToTree(usage));
        return value;
    }
}
