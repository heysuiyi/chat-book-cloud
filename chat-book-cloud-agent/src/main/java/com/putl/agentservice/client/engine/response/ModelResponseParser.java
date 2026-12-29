package com.putl.agentservice.client.engine.response;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AgentAssistantMessage.DraftToolCall;
import com.putl.agentservice.model.vo.InteractiveFormPayload;
import com.putl.agentservice.model.vo.InteractiveOption;
import com.putl.agentservice.model.vo.InteractiveQuestion;
import com.putl.agentservice.tool.WebSearch;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Component
public class ModelResponseParser {

    private static final String DEEPSEEK_TOOL_MARKER = "｜｜DSML｜｜";
    private static final Pattern DEEPSEEK_OPEN_EDITOR = Pattern.compile(
            "<" + DEEPSEEK_TOOL_MARKER + " calls>\\s*"
                    + "<" + DEEPSEEK_TOOL_MARKER + " invoke name=\"" + WritingTool.OPEN_DRAFT_EDITOR.id() + "\">\\s*"
                    + "</" + DEEPSEEK_TOOL_MARKER + " invoke>\\s*"
                    + "</" + DEEPSEEK_TOOL_MARKER + " calls>");

    public <T> T parseJsonObject(String rawText, Class<T> targetType) {
        String payload = extractJsonPayload(rawText);
        T parsed = JsonUtil.parseObject(payload, targetType);
        if (parsed == null) {
            log.error("Failed to parse Anthropic JSON response. targetType={}, payload={}", targetType.getSimpleName(), payload);
            throw new IllegalStateException("Anthropic 返回的 JSON 无法解析为 " + targetType.getSimpleName());
        }
        return parsed;
    }

    /** 一次决策必须完整且唯一，不能把半个批次或多条动作中的第一条派发给工具。 */
    public <T> T parseAction(String rawText, Class<T> targetType) {
        String text = defaultText(rawText).strip();
        if (text.startsWith(ChatResponseEnvelope.FINAL_OPEN_TAG) && text.endsWith(ChatResponseEnvelope.FINAL_CLOSE_TAG)) {
            text = text.substring(ChatResponseEnvelope.FINAL_OPEN_TAG.length(),
                    text.length() - ChatResponseEnvelope.FINAL_CLOSE_TAG.length()).strip();
        }
        if (text.startsWith("```") && text.endsWith("```")) text = stripCodeFence(text);
        try {
            return JsonUtil.getObjectMapper().readerFor(targetType)
                    .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .readValue(text);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("模型未返回单个完整的 JSON 动作", invalid);
        }
    }

    /**
     * 解析结构化对话响应
     *
     * @param rawText 原始响应文本
     * @return 解析后的助手消息对象
     */
    public AgentAssistantMessage parseStructuredChat(String rawText) {
        return parseStructuredChat(rawText, false);
    }

    public AgentAssistantMessage parseConversation(String rawText) {
        return parseStructuredChat(rawText, true);
    }

    private AgentAssistantMessage parseStructuredChat(String rawText, boolean allowConversationActions) {
        String text = defaultText(rawText).strip();
        if (text.startsWith("<" + DEEPSEEK_TOOL_MARKER)) {
            return parseDeepSeekEditorCall(text, allowConversationActions);
        }
        String previewText = ChatResponseEnvelope.extractPreview(rawText).trim();
        String payload = extractJsonPayload(rawText);
        AgentAssistantMessage parsed = JsonUtil.parseObject(payload, AgentAssistantMessage.class);
        if (parsed == null) {
            String fallbackText = StringUtils.hasText(previewText) ? previewText : defaultText(rawText).trim();
            if (ChatResponseEnvelope.containsEnvelope(rawText)) {
                log.warn("Failed to parse structured chat envelope, fallback to preview text. payload={}", payload);
            }
            return AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content(fallbackText)
                    .payload(null)
                    .build();
        }
        String fallback = StringUtils.hasText(previewText) ? previewText : rawText;
        if (allowConversationActions && parsed.getToolCall() != null
                && AgentMessageTypeConstants.TOOL_CALL.equalsIgnoreCase(defaultText(parsed.getMessageType()).trim())) {
            // 自动联网只接受完整的内部控制回执，避免把普通回答中的示例当成检索请求。
            if (WebSearch.TOOL_NAME.equals(parsed.getToolCall().name()) && !isControlEnvelope(rawText)) {
                return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TEXT)
                        .content(StringUtils.hasText(previewText) ? previewText : "未能完成检索，请重试。").build();
            }
            return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TOOL_CALL)
                    .content(resolveTextContent(parsed.getContent(), previewText)).toolCall(parsed.getToolCall()).build();
        }
        if (allowConversationActions && AgentMessageTypeConstants.PROJECT_CANDIDATE.equalsIgnoreCase(
                defaultText(parsed.getMessageType()).trim()) && StringUtils.hasText(parsed.getContent())) {
            // 草稿版本和原始要求由聊天服务绑定。模型只决定是否提出动作。
            return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.PROJECT_CANDIDATE)
                    .content(parsed.getContent().trim()).build();
        }
        if (AgentMessageTypeConstants.READ_CURRENT_DRAFT.equals(parsed.getMessageType())) {
            // 内部动作没有可见预览，只有完整的控制回执可以触发读取。
            if (allowConversationActions && isControlEnvelope(rawText)
                    && parsed.getPayload() == null && !parsed.isUpdateNotebook()
                    && !StringUtils.hasText(parsed.getContent())) {
                return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.READ_CURRENT_DRAFT).build();
            }
            return normalizeStructuredChat(parsed, StringUtils.hasText(previewText) ? previewText : "这次无法读取当前稿件。");
        }
        return normalizeStructuredChat(parsed, fallback);
    }

    private AgentAssistantMessage parseDeepSeekEditorCall(String text, boolean allowConversationActions) {
        // 仅接受完整的单个无参打开请求，仍由工具执行器校验会话资源并发起用户确认。
        if (allowConversationActions && DEEPSEEK_OPEN_EDITOR.matcher(text).matches()) {
            return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TOOL_CALL)
                    .content(WritingTool.OPEN_DRAFT_EDITOR.title())
                    .toolCall(new DraftToolCall(WritingTool.OPEN_DRAFT_EDITOR.id(), null))
                    .build();
        }
        return AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TEXT)
                .content("这次工具请求没有形成可确认的操作，请重试。")
                .build();
    }

    private boolean isControlEnvelope(String rawText) {
        String text = defaultText(rawText).strip();
        return text.startsWith(ChatResponseEnvelope.FINAL_OPEN_TAG)
                && text.endsWith(ChatResponseEnvelope.FINAL_CLOSE_TAG)
                && StringUtils.hasText(ChatResponseEnvelope.extractFinalPayload(text));
    }

    /**
     * 标准化结构化对话消息
     *
     * @param raw          原始解析结果
     * @param fallbackText 兜底文本
     * @return 标准化后的助手消息
     */
    private AgentAssistantMessage normalizeStructuredChat(AgentAssistantMessage raw, String fallbackText) {
        String messageType = defaultText(raw.getMessageType()).trim().toLowerCase(Locale.ROOT);
        if (!StringUtils.hasText(messageType)) {
            messageType = AgentMessageTypeConstants.TEXT;
        }

        if (!AgentMessageTypeConstants.INTERACTIVE_FORM.equals(messageType)) {
            return AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content(resolveTextContent(raw.getContent(), fallbackText))
                    .updateNotebook(AgentMessageTypeConstants.TEXT.equals(messageType) && raw.isUpdateNotebook())
                    .payload(null)
                    .build();
        }

        InteractiveFormPayload normalizedPayload = normalizeInteractiveForm(raw.getPayload());
        if (normalizedPayload == null || normalizedPayload.getQuestions().isEmpty()) {
            return AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content(resolveTextContent(raw.getContent(), fallbackText))
                    .payload(null)
                    .build();
        }

        return AgentAssistantMessage.builder()
                .messageType(AgentMessageTypeConstants.INTERACTIVE_FORM)
                .content(defaultText(raw.getContent()).trim())
                .payload(normalizedPayload)
                .build();
    }

    /**
     * 标准化交互表单
     *
     * @param payload 表单数据
     * @return 标准化后的表单数据，校验失败返回 null
     */
    private InteractiveFormPayload normalizeInteractiveForm(InteractiveFormPayload payload) {
        if (payload == null) {
            return null;
        }

        List<InteractiveQuestion> normalizedQuestions = new ArrayList<>();
        List<InteractiveQuestion> questions = payload.getQuestions();
        if (questions != null) {
            for (int i = 0; i < questions.size(); i++) {
                InteractiveQuestion normalized = normalizeQuestion(questions.get(i), i);
                if (normalized != null) {
                    normalizedQuestions.add(normalized);
                }
            }
        }

        if (normalizedQuestions.isEmpty()) {
            return null;
        }

        return InteractiveFormPayload.builder()
                .formId(StringUtils.hasText(payload.getFormId()) ? payload.getFormId().trim() : "form_" + UUID.randomUUID())
                .title(defaultText(payload.getTitle()).trim())
                .description(defaultText(payload.getDescription()).trim())
                .submitMode("batch")
                .questions(normalizedQuestions)
                .build();
    }

    /**
     * 标准化单个问题
     *
     * @param question 问题对象
     * @param index    问题索引
     * @return 标准化后的问题，校验失败返回 null
     */
    private InteractiveQuestion normalizeQuestion(InteractiveQuestion question, int index) {
        if (question == null || !StringUtils.hasText(question.getLabel())) {
            return null;
        }

        String type = defaultText(question.getType()).trim().toLowerCase(Locale.ROOT);
        if (!StringUtils.hasText(type)) {
            type = "single_choice";
        }

        List<InteractiveOption> normalizedOptions = normalizeOptions(question.getOptions());
        if (("single_choice".equals(type) || "multi_choice".equals(type)) && normalizedOptions.isEmpty()) {
            return null;
        }

        return InteractiveQuestion.builder()
                .id(StringUtils.hasText(question.getId()) ? question.getId().trim() : "question_" + (index + 1))
                .label(question.getLabel().trim())
                .type(type)
                .required(question.getRequired() == null || question.getRequired())
                .allowCustomInput(Boolean.TRUE.equals(question.getAllowCustomInput()))
                .placeholder(defaultText(question.getPlaceholder()).trim())
                .options("text_input".equals(type) ? List.of() : normalizedOptions)
                .build();
    }

    /**
     * 标准化选项列表
     *
     * @param options 选项列表
     * @return 标准化后的选项列表
     */
    private List<InteractiveOption> normalizeOptions(List<InteractiveOption> options) {
        if (options == null || options.isEmpty()) {
            return List.of();
        }
        return options.stream()
                .filter(Objects::nonNull)
                .filter(option -> StringUtils.hasText(option.getLabel()) || StringUtils.hasText(option.getValue()))
                .map(option -> InteractiveOption.builder()
                        .label(resolveOptionValue(option.getLabel(), option.getValue()))
                        .value(resolveOptionValue(option.getValue(), option.getLabel()))
                        .description(defaultText(option.getDescription()).trim())
                        .build())
                .toList();
    }

    /**
     * 解析选项值，优先使用 primary
     *
     * @param primary  优先值
     * @param fallback 兜底值
     * @return 解析后的选项值
     */
    private String resolveOptionValue(String primary, String fallback) {
        if (StringUtils.hasText(primary)) {
            return primary.trim();
        }
        return defaultText(fallback).trim();
    }

    /**
     * 解析文本内容
     *
     * @param content       内容字段
     * @param fallbackText 兜底文本
     * @return 解析后的文本
     */
    private String resolveTextContent(String content, String fallbackText) {
        if (StringUtils.hasText(content)) {
            return content.trim();
        }
        String stripped = extractJsonPayload(defaultText(fallbackText)).trim();
        if (stripped.startsWith("{") && stripped.endsWith("}")) {
            return "好的，我继续为你整理写作方向。";
        }
        return defaultText(fallbackText).trim();
    }

    /**
     * 从原始文本中提取 JSON 内容
     *
     * @param rawText 原始文本
     * @return JSON 字符串
     */
    private String extractJsonPayload(String rawText) {
        String envelopePayload = stripCodeFence(ChatResponseEnvelope.extractFinalPayload(rawText));
        if (StringUtils.hasText(envelopePayload)) {
            return envelopePayload;
        }
        String text = stripCodeFence(rawText);
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return text;
    }

    /**
     * 去除代码 fence 包装
     *
     * @param text 原始文本
     * @return 去除 fence 后的文本
     */
    private String stripCodeFence(String text) {
        String trimmed = defaultText(text).trim();
        if (trimmed.startsWith("```")) {
            int firstLineEnd = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstLineEnd >= 0 && lastFence > firstLineEnd) {
                return trimmed.substring(firstLineEnd + 1, lastFence).trim();
            }
        }
        return trimmed;
    }

    /**
     * 安全获取字符串值
     *
     * @param value 原始值
     * @return 字符串值，null 时返回空字符串
     */
    private String defaultText(String value) {
        return Objects.toString(value, "");
    }
}
