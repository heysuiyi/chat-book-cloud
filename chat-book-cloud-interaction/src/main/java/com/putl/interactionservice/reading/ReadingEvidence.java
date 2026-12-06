package com.putl.interactionservice.reading;

import com.putl.interactionservice.api.dto.CommentReading.Evidence;

import java.util.*;
import java.util.regex.Pattern;

final class ReadingEvidence {
    private static final int QUOTE_LIMIT = 420;
    private static final Pattern TERMS = Pattern.compile("[\\p{IsHan}]+|[\\p{L}\\p{N}]+");

    private ReadingEvidence() {}

    static List<Evidence> select(String body, String prompt) {
        Set<String> query = terms(prompt);
        List<Ranked> ranked = new ArrayList<>();
        int paragraph = 0;
        for (String block : body.split("\\R\\s*\\R")) {
            String text = block.strip();
            if (text.isEmpty()) continue;
            paragraph++;
            // For long paragraphs, retain the window most relevant to the question.
            Ranked best = null;
            for (int start = 0; start < text.length(); start += QUOTE_LIMIT / 2) {
                int end = Math.min(start + QUOTE_LIMIT, text.length());
                if (Character.isLowSurrogate(text.charAt(start))) start++;
                if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
                String quote = text.substring(start, end).strip();
                long score = terms(quote).stream().filter(query::contains).count();
                if (best == null || score > best.score()) best = new Ranked(new Evidence(paragraph, quote), score);
                if (end == text.length()) break;
            }
            ranked.add(best);
        }
        return ranked.stream().sorted(Comparator.comparingLong(Ranked::score).reversed())
                .limit(8).map(Ranked::evidence).toList();
    }

    private static Set<String> terms(String value) {
        Set<String> terms = new HashSet<>();
        var matcher = TERMS.matcher(value.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String word = matcher.group();
            if (Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN) {
                int[] codePoints = word.codePoints().toArray();
                for (int i = 1; i < codePoints.length; i++) terms.add(new String(codePoints, i - 1, 2));
            } else if (word.length() > 1) {
                terms.add(word);
            }
        }
        return terms;
    }

    private record Ranked(Evidence evidence, long score) {}
}
