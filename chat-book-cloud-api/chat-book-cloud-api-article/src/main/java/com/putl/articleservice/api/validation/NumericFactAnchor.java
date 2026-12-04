package com.putl.articleservice.api.validation;

import java.util.regex.Pattern;

/** 草稿提议与书稿验收共用的数值词元和原文区间规则。 */
public final class NumericFactAnchor {

    private static final Pattern DECIMAL = Pattern.compile("[+−-]?[0-9]+(?:\\.[0-9]+)?");
    // 把分组数字和科学计数法作为整个词元读取，避免把其中的片段当成独立十进制数。
    private static final Pattern NUMBER_TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_+−-])[+−-]?(?:[0-9]++(?:[.,_][0-9]++)*+|\\.[0-9]++)(?:[eE][+−-]?[0-9]++)?");

    private NumericFactAnchor() {
    }

    public static boolean isDecimal(String value) {
        return value != null && value.length() <= 64 && DECIMAL.matcher(value).matches();
    }

    public static boolean matchesQuote(String markdown, Integer start, Integer end, String quote) {
        return start != null && end != null && start >= 0 && end <= markdown.length() && end > start
                && quote != null && !quote.isBlank() && quote.equals(markdown.substring(start, end));
    }

    /** 调用方须先确认区间匹配。区间边界之外的同一数值词元仍参与验证。 */
    public static boolean containsValue(String markdown, int start, int end, String value) {
        int lineStart = markdown.lastIndexOf('\n', start - 1) + 1;
        int lineEnd = markdown.indexOf('\n', end);
        return NUMBER_TOKEN.matcher(markdown).region(lineStart, lineEnd < 0 ? markdown.length() : lineEnd).results()
                .anyMatch(token -> token.start() >= start && token.end() <= end && token.group().equals(value));
    }
}
