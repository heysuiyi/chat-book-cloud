package com.putl.agentservice.config;

import java.util.Locale;

/** Agent 支持的厂商及其对外标识、显示名和模型目录能力。 */
public enum ModelVendor {
    MINIMAX("MiniMax", false),
    DEEPSEEK("DeepSeek", true),
    OPENAI("OpenAI", true),
    ANTHROPIC("Anthropic", true),
    GEMINI("Gemini", true);

    private final String id = name().toLowerCase(Locale.ROOT);
    private final String displayName;
    private final boolean dynamicCatalog;

    ModelVendor(String displayName, boolean dynamicCatalog) {
        this.displayName = displayName;
        this.dynamicCatalog = dynamicCatalog;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public boolean dynamicCatalog() {
        return dynamicCatalog;
    }

    /**
     * 解析配置或请求中的厂商标识。历史标识 codex 映射为 OpenAI。
     *
     * @param value 厂商标识，大小写不敏感
     * @return 注册厂商定义
     * @throws IllegalArgumentException 标识缺失或未知
     */
    public static ModelVendor resolve(String value) {
        if (value == null) throw new IllegalArgumentException("未知模型厂商");
        String key = value.toUpperCase(Locale.ROOT);
        return "CODEX".equals(key) ? OPENAI : ModelVendor.valueOf(key);
    }
}
