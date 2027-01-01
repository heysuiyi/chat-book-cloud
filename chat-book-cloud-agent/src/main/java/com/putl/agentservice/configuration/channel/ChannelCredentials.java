package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.configuration.ConfigEncryption;
import com.putl.agentservice.configuration.SystemConfigRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;

@Component
class ChannelCredentials {
    static final String PROVIDER_DEFAULT = "provider-default";
    private static final String KEY = "api_key";
    private final SystemConfigRepository repository;
    private final ConfigEncryption encryption;
    private final AgentModelProperties deployment;
    private final ChannelManagementProperties properties;

    ChannelCredentials(SystemConfigRepository repository, ConfigEncryption encryption,
                       AgentModelProperties deployment, ChannelManagementProperties properties) {
        this.repository = repository;
        this.encryption = encryption;
        this.deployment = deployment;
        this.properties = properties;
    }

    AgentModelProperties.Provider settings(ModelDirectory.Channel channel, String adapter, String overrideKey) {
        var defaults = deployment.settings(adapter);
        var settings = new AgentModelProperties.Provider();
        settings.setChannelId(channel.id());
        settings.setConnectionVersion(channel.connectionVersion());
        settings.setCapabilities(deployment.getCapabilities());
        settings.setBaseUrl(endpoint(adapter, channel.endpointRef(), channel.baseUrl()));
        String key = overrideKey == null ? readKey(channel.id()) : overrideKey;
        validateKey(key);
        if (!StringUtils.hasText(key)) throw new IllegalStateException("渠道未配置 API Key");
        settings.setApiKey(key);
        settings.setMaxTokens(defaults.getMaxTokens());
        settings.setModel(defaults.getModel());
        settings.setTimeoutMs(defaults.getTimeoutMs());
        settings.setReasoningEffort(defaults.getReasoningEffort());
        settings.setStore(defaults.getStore());
        return settings;
    }

    String endpoint(String provider, String reference, String baseUrl) {
        if (baseUrl != null) {
            if (!PROVIDER_DEFAULT.equals(reference)) throw new IllegalArgumentException("自定义 Base URL 不能与地址别名同时使用");
            if (baseUrl.length() > 2048) throw new IllegalArgumentException("Base URL 最长为 2048 个字符");
            return validateEndpoint(baseUrl);
        }
        String endpoint = PROVIDER_DEFAULT.equals(reference)
                ? deployment.settings(provider).getBaseUrl() : properties.getEndpoints().get(reference);
        if (!StringUtils.hasText(endpoint)) throw new IllegalArgumentException("渠道地址引用未在服务端配置");
        return validateEndpoint(endpoint);
    }

    private static String validateEndpoint(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Base URL 格式无效");
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Base URL 必须是有效的 HTTP 或 HTTPS 地址，且不含账号、查询参数或片段");
        }
        return endpoint;
    }

    void save(long channelId, String key, boolean clear, String actor) {
        if (key == null && !clear) return;
        validateKey(key);
        String namespace = namespace(channelId);
        long expected = repository.find(namespace, KEY).map(SystemConfigRepository.Row::version).orElse(0L);
        long version = expected + 1;
        String type = clear ? "CLEARED" : "STRING";
        var encrypted = encryption.encrypt(namespace, KEY, type, version, clear ? "" : key);
        if (!repository.save(namespace, KEY, expected, new SystemConfigRepository.Row(version, type, encrypted, actor, null))) {
            throw new IllegalStateException("渠道凭证已变更，请刷新后重试");
        }
        repository.audit(namespace, KEY, version, clear ? "KEY_CLEARED" : "KEY_REPLACED", actor);
    }

    private String readKey(long id) {
        String namespace = namespace(id);
        return repository.find(namespace, KEY).filter(row -> "STRING".equals(row.type()))
                .map(row -> encryption.decrypt(namespace, KEY, row.type(), row.version(), row.encrypted())).orElse(null);
    }

    private static String namespace(long id) {
        return "agent.ai.channel." + id;
    }

    static void validateKey(String value) {
        if (value != null && (value.isBlank() || value.length() > 4096 || value.chars().anyMatch(c -> c < 33 || c > 126))) {
            throw new IllegalArgumentException("API Key 格式无效");
        }
    }
}
