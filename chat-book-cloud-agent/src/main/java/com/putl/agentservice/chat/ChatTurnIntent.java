package com.putl.agentservice.chat;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 仅识别可以安全走直接回复的明确表达，其余输入交给现有场景路由。 */
public enum ChatTurnIntent {
    CONVERSATION, ADVICE, WORKFLOW;

    private static final Set<String> GREETINGS = Set.of("hi", "hello", "hey", "你好", "您好", "嗨",
            "早上好", "晚上好", "谢谢", "多谢", "辛苦了");
    private static final Pattern CASUAL = Pattern.compile(
            "^(?:(?:(?:今天|我|我今天)?(?:有点|很|好|太)?累|(?:刚才|上轮)[^。！？!?，,\\n]{0,30}先别改了)[，,。]\\s*)?"
                    + "(?:只想|就想|随便|只是|先)?(?:聊聊|聊两句|聊点别的|闲聊一下)$");
    private static final Pattern FRUSTRATION = Pattern.compile(
            "^(?:这个|那个)?\\s*(?:bug|报错|问题)\\s*(?:真|太|好|有点)?烦(?:人|了)?$");
    private static final Pattern ADVICE_ONLY = Pattern.compile(
            "^(?:只给建议|只说说你的看法|只分析不修改)(?:[，,:：].*)?$");
    private static final Pattern OPINION_QUESTION = Pattern.compile(
            "^(?:你觉得|你怎么看)[^，,。！？!?\\n]{1,100}(?:别扭|合适|怎么样|如何|吗)$");
    private static final Pattern DELEGATION = Pattern.compile("帮我|请你|替我|给我|改成|写一篇");

    static ChatTurnIntent classify(String content) {
        String text = content.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s。！？!?…]+$", "");
        if (GREETINGS.contains(text) || CASUAL.matcher(text).matches() || FRUSTRATION.matcher(text).matches()) {
            return CONVERSATION;
        }
        if (ADVICE_ONLY.matcher(text).matches()
                || (OPINION_QUESTION.matcher(text).matches() && !DELEGATION.matcher(text).find())) {
            return ADVICE;
        }
        return WORKFLOW;
    }
}
