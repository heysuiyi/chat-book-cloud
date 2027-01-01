package com.putl.agentservice.client.engine.response;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

import static com.putl.agentservice.constants.AgentMessageTypeConstants.*;

@Slf4j
@Component
public class ModelResponseParser {

    private static final ObjectReader CHAT = JsonUtil.getObjectMapper().readerFor(AgentAssistantMessage.class)
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String INVALID_REPLY = "这次回复未能完整解析，请重试。";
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
            throw new IllegalStateException("模型返回的 JSON 无法解析为 " + targetType.getSimpleName());
        }
        return parsed;
    }

    /** 工具调用只有一个权威来源，避免正文中的协议示例在原生模式下触发写入。 */
    public AgentAssistantMessage parseConversationOutput(ModelOutput output) {
        if (!output.nativeTools()) return parseConversation(output.text());
        var tool = output.call();
        if (tool == null) {
            var reply = parseConversation(output.text());
            if (TEXT.equals(reply.getMessageType()) || INTERACTIVE_FORM.equals(reply.getMessageType())) return reply;
            return plain("", "这次工具请求没有形成可确认的操作，请重试。");
        }
        if (ChatResponseEnvelope.containsEnvelope(output.text()) || output.text().contains(DEEPSEEK_TOOL_MARKER)) {
            throw new IllegalStateException("模型同时返回了两种动作");
        }
        if (READ_CURRENT_DRAFT.equals(tool.name())) return AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
        ObjectNode args = tool.arguments().deepCopy();
        args.put("name", tool.name());
        var call = JsonUtil.getObjectMapper().convertValue(args, DraftToolCall.class);
        return AgentAssistantMessage.builder().messageType(TOOL_CALL).content(output.text().strip()).toolCall(call).build();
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
        String previewText = ChatResponseEnvelope.extractPreview(text).strip();
        boolean standalone = ChatResponseEnvelope.isStandaloneFinal(text);
        boolean tagged = standalone || ChatResponseEnvelope.isLegacyPair(text);
        String payload;
        if (tagged) {
            payload = ChatResponseEnvelope.extractFinalPayload(text);
        } else if (ChatResponseEnvelope.containsEnvelope(text)) {
            // 预览、正文后拼接的工具块、截断或重复的指令都不能授权动作。
            String visible = ChatResponseEnvelope.beforeEnvelope(text).strip();
            if (text.startsWith(ChatResponseEnvelope.FINAL_OPEN_TAG) && text.contains(READ_CURRENT_DRAFT)) {
                return plain("", "这次无法读取当前稿件。");
            }
            return plain(previewText, visible.isEmpty() ? INVALID_REPLY : visible);
        } else {
            // 正文可能含有 JSON 示例。只兼容整条回复本身就是 JSON 的旧文本格式。
            payload = text;
            if (!text.startsWith("{") && !(text.startsWith("```") && ChatResponseEnvelope.isJsonFence(text))) {
                return plain("", text);
            }
        }

        payload = stripCodeFence(payload);
        AgentAssistantMessage parsed;
        try {
            parsed = CHAT.readValue(payload);
        } catch (JsonProcessingException invalid) {
            if (!tagged && !payload.contains("\"messageType\"") && !payload.contains("\"toolCall\"")) {
                return plain("", text);
            }
            log.warn("无法解析模型回执，回退到可见预览");
            return plain(previewText, INVALID_REPLY);
        }
        if (parsed == null) return plain(previewText, INVALID_REPLY);
        String type = defaultText(parsed.getMessageType()).trim().toLowerCase(Locale.ROOT);
        if (allowConversationActions && !tagged) {
            if (READ_CURRENT_DRAFT.equals(type)) return plain("", "这次无法读取当前稿件。");
            if (TOOL_CALL.equals(type) || parsed.getToolCall() != null) {
                return plain("", "这次工具请求没有形成可确认的操作，请重试。");
            }
            return plain(defaultText(parsed.getContent()).strip(), type.isEmpty() ? text : INVALID_REPLY);
        }
        if (allowConversationActions && ((parsed.getToolCall() != null && !TOOL_CALL.equals(type))
                || (parsed.isUpdateNotebook() && !TEXT.equals(type)))) return plain(previewText, INVALID_REPLY);
        if (allowConversationActions && TOOL_CALL.equals(type) && parsed.getToolCall() != null) {
            // 自动联网只接受完整的内部控制回执，避免把普通回答中的示例当成检索请求。
            if (WebSearch.TOOL_NAME.equals(parsed.getToolCall().name()) && !standalone) {
                return plain(previewText, "未能完成检索，请重试。");
            }
            return AgentAssistantMessage.builder().messageType(TOOL_CALL)
                    .content(resolveTextContent(parsed.getContent(), previewText)).toolCall(parsed.getToolCall()).build();
        }
        if (allowConversationActions && PROJECT_CANDIDATE.equals(type) && StringUtils.hasText(parsed.getContent())) {
            // 草稿版本和原始要求由聊天服务绑定。模型只决定是否提出动作。
            return AgentAssistantMessage.builder().messageType(PROJECT_CANDIDATE)
                    .content(parsed.getContent().trim()).build();
        }
        String fallback = StringUtils.hasText(previewText) ? previewText : INVALID_REPLY;
        if (READ_CURRENT_DRAFT.equals(parsed.getMessageType())) {
            // 内部动作没有可见预览，只有完整的控制回执可以触发读取。
            if (allowConversationActions && standalone
                    && parsed.getPayload() == null && parsed.getToolCall() == null && !parsed.isUpdateNotebook()
                    && !StringUtils.hasText(parsed.getContent())) {
                return AgentAssistantMessage.builder().messageType(READ_CURRENT_DRAFT).build();
            }
            fallback = StringUtils.hasText(previewText) ? previewText : "这次无法读取当前稿件。";
        }
        if (INTERACTIVE_FORM.equals(type)) {
            var form = normalizeInteractiveForm(parsed.getPayload());
            if (form != null) return AgentAssistantMessage.builder().messageType(INTERACTIVE_FORM)
                    .content(defaultText(parsed.getContent()).trim()).payload(form).build();
        }
        return AgentAssistantMessage.builder().messageType(TEXT)
                .content(resolveTextContent(parsed.getContent(), fallback))
                .updateNotebook(TEXT.equals(type) && parsed.isUpdateNotebook()).build();
    }

    private AgentAssistantMessage plain(String preview, String fallback) {
        return AgentAssistantMessage.builder().messageType(TEXT)
                .content(StringUtils.hasText(preview) ? preview : fallback).build();
    }

    private AgentAssistantMessage parseDeepSeekEditorCall(String text, boolean allowConversationActions) {
        // 仅接受完整的单个无参打开请求，仍由工具执行器校验会话资源并发起用户确认。
        if (allowConversationActions && DEEPSEEK_OPEN_EDITOR.matcher(text).matches()) {
            return AgentAssistantMessage.builder().messageType(TOOL_CALL)
                    .content(WritingTool.OPEN_DRAFT_EDITOR.title())
                    .toolCall(new DraftToolCall(WritingTool.OPEN_DRAFT_EDITOR.id(), null))
                    .build();
        }
        return AgentAssistantMessage.builder().messageType(TEXT)
                .content("这次工具请求没有形成可确认的操作，请重试。")
                .build();
    }

    private InteractiveFormPayload normalizeInteractiveForm(InteractiveFormPayload payload) {
        if (payload == null || payload.getQuestions() == null) return null;
        List<InteractiveQuestion> normalizedQuestions = new ArrayList<>();
        var questions = payload.getQuestions();
        for (int i = 0; i < questions.size(); i++) {
            var question = normalizeQuestion(questions.get(i), i);
            if (question != null) normalizedQuestions.add(question);
        }
        if (normalizedQuestions.isEmpty()) return null;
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

        List<InteractiveOption> normalizedOptions = "text_input".equals(type)
                ? List.of() : normalizeOptions(question.getOptions());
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
                .options(normalizedOptions)
                .build();
    }

    /**
     * 标准化选项列表
     *
     * @param options 选项列表
     * @return 标准化后的选项列表
     */
    private List<InteractiveOption> normalizeOptions(List<InteractiveOption> options) {
        if (options == null || options.isEmpty()) return List.of();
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

    private String resolveOptionValue(String primary, String fallback) {
        return (StringUtils.hasText(primary) ? primary : defaultText(fallback)).trim();
    }

    private String resolveTextContent(String content, String fallbackText) {
        return StringUtils.hasText(content) ? content.trim() : defaultText(fallbackText).trim();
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
        if (trimmed.startsWith("```") && trimmed.endsWith("```")) {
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
