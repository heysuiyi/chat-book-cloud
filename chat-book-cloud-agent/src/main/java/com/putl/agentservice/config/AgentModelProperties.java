package com.putl.agentservice.config;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.List;

/** 服务端的厂商配置。凭证与端点只从服务端配置读取，客户端只提交厂商和模型标识。 */
@Data
@ConfigurationProperties(prefix = "agent.ai")
public class AgentModelProperties {

    private String provider = "anthropic";
    private List<Capability> capabilities = List.of();

    /** 按实际渠道与上游标识覆盖协议能力。未指定的能力由适配器协商。 */
    public record Capability(long channelId, String upstreamModelId, Boolean nativeTools, Boolean jsonSchema) {}
    private Provider anthropic = new Provider("https://api.anthropic.com", "claude-sonnet-4-6");
    private Provider minimax = new Provider("https://api.minimax.io/anthropic", "MiniMax-M3.1-Flash");
    private Provider deepseek = new Provider("https://api.deepseek.com", "deepseek-flash");
    private Provider gemini = new Provider("https://generativelanguage.googleapis.com", null);
    private Provider openai;
    private Provider codex = new Provider("https://api.openai.com", "gpt-5.4");

    /** 解析部署默认厂商，兼容旧 codex 标识和通过 Anthropic 配置调用 MiniMax 的部署。 */
    public String defaultProviderId() {
        ModelVendor vendor = ModelVendor.resolve(provider);
        return vendor == ModelVendor.ANTHROPIC && legacyMiniMax() ? ModelVendor.MINIMAX.id() : vendor.id();
    }

    /**
     * 获取厂商的服务端配置。仅允许已注册的固定厂商 ID。
     *
     * @param id 厂商 ID
     * @return 对应厂商的凭证、地址和任务默认值
     * @throws IllegalArgumentException 厂商未知
     */
    public Provider settings(String id) {
        return switch (ModelVendor.resolve(id)) {
            case OPENAI -> openai == null
                    || (!StringUtils.hasText(openai.getApiKey()) && StringUtils.hasText(codex.getApiKey())) ? codex : openai;
            case ANTHROPIC -> legacyMiniMax()
                    ? new Provider("https://api.anthropic.com", "claude-sonnet-4-6") : anthropic;
            case MINIMAX -> legacyMiniMax() && !StringUtils.hasText(minimax.getApiKey()) ? anthropic : minimax;
            case DEEPSEEK -> deepseek;
            case GEMINI -> gemini;
        };
    }

    public Model activeModel() {
        return settings(defaultProviderId()).getModel();
    }

    public MaxTokens activeMaxTokens() {
        return settings(defaultProviderId()).getMaxTokens();
    }

    private boolean legacyMiniMax() {
        String url = anthropic.getBaseUrl();
        return url != null && (url.startsWith("https://api.minimaxi.com/") || url.startsWith("https://api.minimax.io/"));
    }

    @Data
    public static class Provider {
        private Long channelId;
        private long connectionVersion;
        /** 本次路由选中的公开模型 ID。实际请求使用绑定的上游 ID。 */
        private String publicModelId;
        private List<Capability> capabilities = List.of();

        public boolean allowsFormat(String upstream, boolean tools) {
            for (var entry : capabilities) {
                if (channelId != null && entry.channelId() == channelId && upstream.equals(entry.upstreamModelId())) {
                    return !Boolean.FALSE.equals(tools ? entry.nativeTools() : entry.jsonSchema());
                }
            }
            return true;
        }
        @ToString.Exclude
        private String apiKey;
        private String baseUrl;
        private Model model;
        private MaxTokens maxTokens = new MaxTokens();
        private Integer timeoutMs = 300000;
        private String reasoningEffort;
        private Boolean store = false;

        public Provider() {
            this(null, null);
        }

        public Provider(String baseUrl, String defaultModel) {
            this.baseUrl = baseUrl;
            this.model = new Model(defaultModel);
        }
    }

    @Data
    public static class Model {
        private String chat;
        private String generate;
        private String optimize;
        private String notebook;

        public Model() {
            this(null);
        }

        public Model(String defaultModel) {
            chat = defaultModel;
            generate = defaultModel;
            optimize = defaultModel;
            notebook = defaultModel;
        }
    }

    @Data
    public static class MaxTokens {
        private Integer chat = 30000;
        private Integer generate = 30000;
        private Integer optimize = 30000;
        private Integer notebook = 30000;
    }
}
