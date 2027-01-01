package com.putl.agentservice.client.engine.response;

public final class ChatResponseEnvelope {

    public static final String PREVIEW_OPEN_TAG = "<agent_preview>";
    public static final String PREVIEW_CLOSE_TAG = "</agent_preview>";
    public static final String FINAL_OPEN_TAG = "<agent_final>";
    public static final String FINAL_CLOSE_TAG = "</agent_final>";

    private ChatResponseEnvelope() {
    }

    /** 旧版渠道可能给回复 JSON 加上 Markdown 围栏，其他语言的代码示例仍是正文。 */
    static boolean isJsonFence(String text) {
        int line = text.indexOf('\n');
        if (line < 0) return false;
        String language = text.substring(3, line).strip();
        return language.isEmpty() || "json".equalsIgnoreCase(language);
    }

    /** 只有独占整条回复的控制块可执行。原有的双段格式仅允许一段完整预览。 */
    static boolean isStandaloneFinal(String text) {
        return text.startsWith(FINAL_OPEN_TAG) && text.endsWith(FINAL_CLOSE_TAG)
                && text.lastIndexOf(FINAL_OPEN_TAG) == 0
                && text.indexOf(FINAL_CLOSE_TAG) == text.length() - FINAL_CLOSE_TAG.length();
    }

    static boolean isLegacyPair(String text) {
        if (!text.startsWith(PREVIEW_OPEN_TAG)) return false;
        int end = text.indexOf(PREVIEW_CLOSE_TAG);
        return end >= 0 && text.lastIndexOf(PREVIEW_OPEN_TAG) == 0 && text.indexOf(FINAL_OPEN_TAG) > end
                && isStandaloneFinal(text.substring(end + PREVIEW_CLOSE_TAG.length()).stripLeading());
    }

    public static String extractPreview(String rawText) {
        if (rawText == null || !rawText.stripLeading().startsWith(PREVIEW_OPEN_TAG)) return "";
        // 缺少预览闭合标签时也不能把下一段控制回执当成正文。
        return beforeEnvelope(extractSection(rawText, PREVIEW_OPEN_TAG, PREVIEW_CLOSE_TAG, true));
    }

    static String beforeEnvelope(String raw) {
        int end = raw.length();
        int preview = raw.indexOf(PREVIEW_OPEN_TAG);
        int action = raw.indexOf(FINAL_OPEN_TAG);
        if (preview >= 0) end = preview;
        if (action >= 0) end = Math.min(action, end);
        int last = raw.lastIndexOf('<');
        if (last >= 0 && last < end) {
            String suffix = raw.substring(last);
            if (PREVIEW_OPEN_TAG.startsWith(suffix) || FINAL_OPEN_TAG.startsWith(suffix)) end = last;
        }
        return raw.substring(0, end);
    }

    public static String extractFinalPayload(String rawText) {
        return extractSection(rawText, FINAL_OPEN_TAG, FINAL_CLOSE_TAG, false);
    }

    public static String extractPartialFinalPayload(String rawText) {
        return extractSection(rawText, FINAL_OPEN_TAG, FINAL_CLOSE_TAG, true);
    }

    public static boolean containsEnvelope(String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return false;
        }
        return rawText.contains(PREVIEW_OPEN_TAG) || rawText.contains(FINAL_OPEN_TAG);
    }

    private static String extractSection(String rawText,
                                         String openTag,
                                         String closeTag,
                                         boolean allowPartial) {
        if (rawText == null || rawText.isEmpty()) {
            return "";
        }

        int openIndex = rawText.indexOf(openTag);
        if (openIndex < 0) {
            return "";
        }

        int contentStart = openIndex + openTag.length();
        int closeIndex = rawText.indexOf(closeTag, contentStart);
        if (closeIndex < 0) {
            if (!allowPartial) {
                return "";
            }
            int partialLength = Math.min(closeTag.length() - 1, rawText.length() - contentStart);
            while (partialLength > 0) {
                int suffixStart = rawText.length() - partialLength;
                if (rawText.regionMatches(suffixStart, closeTag, 0, partialLength)) {
                    return rawText.substring(contentStart, suffixStart);
                }
                partialLength--;
            }
            return rawText.substring(contentStart);
        }
        return rawText.substring(contentStart, closeIndex);
    }
}
