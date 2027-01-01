package com.putl.agentservice.client.engine.response;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;

import static com.putl.agentservice.client.engine.response.ChatResponseEnvelope.*;

/** 每次模型调用独享一个解码器，只输出可见的新增正文。最终动作由 ModelResponseParser 解析。 */
public final class ChatPreviewDecoder implements Consumer<String> {
    private static final JsonFactory JSON = new JsonFactory();
    private final Consumer<String> onText;
    private final StringBuilder buffer = new StringBuilder();
    private String published = "";
    private String mode = "none";

    public ChatPreviewDecoder(Consumer<String> onText) {
        this.onText = Objects.requireNonNull(onText);
    }

    public String mode() {
        return mode;
    }

    @Override
    public void accept(String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        String raw = buffer.append(chunk).toString();
        String input = raw.stripLeading();
        if (input.startsWith(PREVIEW_OPEN_TAG)) {
            String preview = extractPreview(input);
            if (!preview.isBlank()) {
                publish(preview, "tagged_preview");
                return;
            }
            int end = input.indexOf(PREVIEW_CLOSE_TAG);
            if (end < 0) return;
            input = input.substring(end + PREVIEW_CLOSE_TAG.length()).stripLeading();
        }
        if (input.startsWith(FINAL_OPEN_TAG)) {
            publish(content(extractPartialFinalPayload(input)), "final_content");
        } else if (input.startsWith("{")) {
            publish(content(input), "json_content");
        } else if (input.startsWith("```")) {
            int line = input.indexOf('\n');
            if (line < 0) return;
            String body = input.substring(line + 1).stripLeading();
            if (isJsonFence(input) && (body.isEmpty() || body.startsWith("{"))) {
                publish(content(body), "json_content");
            } else {
                publish(beforeEnvelope(raw), "raw_text");
            }
        } else if (!input.startsWith("<") && !"```".startsWith(input)) {
            if (input.startsWith("[")) {
                String item = input.substring(1).stripLeading();
                if (item.isEmpty() || item.startsWith("{")) return;
            }
            publish(beforeEnvelope(raw), "raw_text");
        }
    }

    private void publish(String text, String source) {
        int end = text.length();
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        if (end <= published.length() || !text.startsWith(published) || text.isBlank()) return;
        String delta = text.substring(published.length(), end);
        published = text.substring(0, end);
        mode = source;
        onText.accept(delta);
    }

    private static String content(String json) {
        // 暂时闭合正在生成的字符串。只读取顶层 content，跳过工具参数和表单等子树。
        try (var parser = JSON.createParser(withoutPendingEscape(json) + '"')) {
            if (parser.nextToken() != JsonToken.START_OBJECT) return "";
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                boolean content = "content".equals(parser.currentName());
                JsonToken value = parser.nextToken();
                if (content) return value == JsonToken.VALUE_STRING ? parser.getText() : "";
                parser.skipChildren();
            }
        } catch (IOException ignored) {
            // 字段名、其他字段或嵌套对象可能仍不完整，等待后续片段。
        }
        return "";
    }

    private static String withoutPendingEscape(String json) {
        int slash = json.lastIndexOf('\\');
        if (slash < 0) return json;
        int rest = json.length() - slash - 1;
        if (rest > 0 && (rest >= 5 || json.charAt(slash + 1) != 'u')) return json;
        int first = slash;
        while (first > 0 && json.charAt(first - 1) == '\\') first--;
        return (slash - first) % 2 == 0 ? json.substring(0, slash) : json;
    }
}
