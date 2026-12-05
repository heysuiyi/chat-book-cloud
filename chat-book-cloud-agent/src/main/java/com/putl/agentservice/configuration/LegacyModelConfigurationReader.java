package com.putl.agentservice.configuration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/** Reads the retired settings only for the one-way channel import. */
@Component
public class LegacyModelConfigurationReader {
    private static final String GLOBAL = "agent.ai";
    private static final String DEFAULT = "default_provider";
    private static final String PROVIDER = "provider_settings";
    private final AgentModelProperties deployment;
    private final SystemConfigRepository repository;
    private final ConfigEncryption encryption;
    private final ObjectMapper json;

    public LegacyModelConfigurationReader(AgentModelProperties deployment, SystemConfigRepository repository,
                                          ConfigEncryption encryption, ObjectMapper json) {
        this.deployment = deployment;
        this.repository = repository;
        this.encryption = encryption;
        this.json = json;
    }

    public String defaultProvider() {
        return repository.find(GLOBAL, DEFAULT).map(row ->
                ModelVendor.resolve(decrypt(GLOBAL, DEFAULT, "STRING", row)).id()).orElseGet(deployment::defaultProviderId);
    }

    public ProviderSnapshot provider(String id) {
        String vendor = ModelVendor.resolve(id).id();
        var fallback = deployment.settings(vendor);
        String namespace = GLOBAL + "." + vendor;
        var row = repository.find(namespace, PROVIDER);
        if (row.isEmpty()) return new ProviderSnapshot(0, true, fallback, List.of());

        var stored = readProvider(decrypt(namespace, PROVIDER, "JSON", row.get()));
        var settings = new AgentModelProperties.Provider();
        settings.setBaseUrl(fallback.getBaseUrl());
        settings.setApiKey(stored.apiKey());
        settings.setModel(stored.models());
        settings.setMaxTokens(fallback.getMaxTokens());
        settings.setTimeoutMs(fallback.getTimeoutMs());
        settings.setReasoningEffort(fallback.getReasoningEffort());
        settings.setStore(fallback.getStore());
        return new ProviderSnapshot(row.get().version(), stored.enabled(), settings, stored.manualModels());
    }

    private String decrypt(String namespace, String key, String expectedType, SystemConfigRepository.Row row) {
        if (!expectedType.equals(row.type())) throw new IllegalStateException("旧模型配置类型无效");
        return encryption.decrypt(namespace, key, row.type(), row.version(), row.encrypted());
    }

    private StoredProvider readProvider(String value) {
        try {
            var provider = json.readValue(value, StoredProvider.class);
            if (provider == null || provider.models() == null) throw new IllegalStateException("旧厂商配置缺少模型");
            return provider;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("旧厂商配置格式无效");
        }
    }

    public record ProviderSnapshot(long version, boolean enabled, AgentModelProperties.Provider settings,
                                   List<String> manualModels) {
        public ProviderSnapshot {
            manualModels = manualModels == null ? List.of() : List.copyOf(manualModels);
        }

        public boolean usable() {
            return enabled && StringUtils.hasText(settings.getApiKey());
        }
    }

    private record StoredProvider(boolean enabled, String apiKey, AgentModelProperties.Model models, List<String> manualModels) {}
}
