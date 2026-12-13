package com.putl.agentservice.client.engine.response;

public final class ChatResponseEnvelope {

    public static final String PREVIEW_OPEN_TAG = "<agent_preview>";
    public static final String PREVIEW_CLOSE_TAG = "</agent_preview>";
    public static final String FINAL_OPEN_TAG = "<agent_final>";
    public static final String FINAL_CLOSE_TAG = "</agent_final>";

    private ChatResponseEnvelope() {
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
