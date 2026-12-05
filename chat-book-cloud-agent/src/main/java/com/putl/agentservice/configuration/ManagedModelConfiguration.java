package com.putl.agentservice.configuration;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.configuration.channel.LegacyConfigurationWrites;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** 管理员配置和模型运行时共用的读取边界。厂商凭证每次从 MySQL 当前版本读取。 */
@Service
public class ManagedModelConfiguration {
    private static final String GLOBAL = "agent.ai";
    private static final String DEFAULT = "default_provider";
    private static final String PROVIDER = "provider_settings";
    private static final String DEFAULT_CACHE = "default-provider";
    private static final Duration DEFAULT_TTL = Duration.ofMinutes(1);
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");

    private final AgentModelProperties deployment;
    private final SystemConfigRepository repository;
    private final ConfigEncryption crypto;
    private final ModelConfigurationCache cache;
    private final ObjectMapper json;
    private final Optional<LegacyConfigurationWrites> legacyWrites;

    public ManagedModelConfiguration(AgentModelProperties deployment, SystemConfigRepository repository,
                                     ConfigEncryption crypto, ModelConfigurationCache cache, ObjectMapper json) {
        this(deployment, repository, crypto, cache, json, Optional.empty());
    }

    @Autowired
    public ManagedModelConfiguration(AgentModelProperties deployment, SystemConfigRepository repository,
                                     ConfigEncryption crypto, ModelConfigurationCache cache, ObjectMapper json,
                                     Optional<LegacyConfigurationWrites> legacyWrites) {
        this.deployment = deployment;
        this.repository = repository;
        this.crypto = crypto;
        this.cache = cache;
        this.json = json;
        this.legacyWrites = legacyWrites;
    }

    /** 运行时默认厂商允许短时缓存。厂商启停和密钥始终由 provider() 单独校验。 */
    public String defaultProvider() {
        var cached = cache.get(DEFAULT_CACHE);
        if (cached.isPresent()) {
            try {
                var row = read(cached.get(), SystemConfigRepository.Row.class);
                if (row != null) return decodeDefault(row);
            } catch (RuntimeException ignored) {
                // Verify against MySQL when cache data cannot be authenticated.
            }
        }
        return repository.find(GLOBAL, DEFAULT).map(row -> {
            String value = decodeDefault(row);
            cache.put(DEFAULT_CACHE, row.version(), encode(row), DEFAULT_TTL);
            return value;
        }).orElseGet(deployment::defaultProviderId);
    }

    /**
     * 获取同一数据库版本的厂商配置。数据库无记录时兼容部署默认配置，
     * 已存在的空凭证、禁用状态或解密错误不会回退到旧环境凭证。
     */
    public ProviderSnapshot provider(String id) {
        String vendor = ModelVendor.resolve(id).id();
        var fallback = deployment.settings(vendor);
        var row = repository.find(namespace(vendor), PROVIDER);
        if (row.isEmpty()) return new ProviderSnapshot(0, true, fallback, List.of(), null, null);
        var entry = row.get();
        var stored = decodeProvider(vendor, entry);
        var settings = new AgentModelProperties.Provider();
        settings.setApiKey(stored.apiKey());
        settings.setBaseUrl(fallback.getBaseUrl());
        settings.setModel(stored.models());
        settings.setMaxTokens(fallback.getMaxTokens());
        settings.setTimeoutMs(fallback.getTimeoutMs());
        settings.setReasoningEffort(fallback.getReasoningEffort());
        settings.setStore(fallback.getStore());
        return new ProviderSnapshot(entry.version(), stored.enabled(), settings, stored.manualModels(), entry.updatedBy(), entry.updatedAt());
    }

    /** 从 MySQL 返回后台管理视图。视图只暴露 API Key 是否存在。 */
    public AdminView adminView() {
        var row = repository.find(GLOBAL, DEFAULT);
        return new AdminView(row.map(this::decodeDefault).orElseGet(deployment::defaultProviderId),
                row.map(SystemConfigRepository.Row::version).orElse(0L), Arrays.stream(ModelVendor.values())
                        .map(vendor -> view(vendor, provider(vendor.id()))).toList());
    }

    /**
     * 更新一个厂商的配置。省略 apiKey 保留现有密钥，clearApiKey 显式清除。
     * enabled 和四项任务模型与凭证原子提交，响应只含脱敏视图。
     */
    @Transactional
    public ProviderView saveProvider(String id, ProviderUpdate request, String actor) {
        legacyWrites.ifPresent(LegacyConfigurationWrites::requireWritable);
        ModelVendor vendor = ModelVendor.resolve(id);
        ProviderSnapshot current = provider(vendor.id());
        if (request == null || request.enabled() == null || request.clearApiKey() && request.apiKey() != null) {
            throw new IllegalArgumentException("厂商配置或 API Key 格式无效");
        }
        checkVersion(request.version(), current.version());
        validateCredential(request.apiKey());
        var models = request.clearApiKey() || request.models() == null ? current.settings().getModel() : request.models();
        checkModels(models);
        List<String> manual = vendor.dynamicCatalog() ? List.of()
                : request.manualModels() == null ? current.manualModels() : request.manualModels();
        if (manual.size() > 100 || manual.stream().anyMatch(idValue -> idValue == null || !MODEL_ID.matcher(idValue).matches())) {
            throw new IllegalArgumentException("手动模型 ID 格式或数量无效");
        }
        String key = request.clearApiKey() ? null : Objects.requireNonNullElseGet(request.apiKey(),
                () -> Objects.toString(current.settings().getApiKey(), ""));
        String action = request.clearApiKey() ? "KEY_CLEARED" : request.apiKey() == null ? "UPDATED" : "KEY_REPLACED";
        save(namespace(vendor.id()), PROVIDER, "JSON", request.version(), actor, action,
                encode(new StoredProvider(request.enabled(), key, models, manual.stream().distinct().toList())));
        return view(vendor, provider(vendor.id()));
    }

    /**
     * 构造一次目录查询的凭证快照。临时密钥只用于本次请求，省略时使用该版本的已保存配置。
     * 厂商地址由部署配置提供，此操作不写入配置或缓存。
     */
    public AgentModelProperties.Provider catalogSettings(String id, Long version, String replacement) {
        var current = provider(id);
        checkVersion(version, current.version());
        validateCredential(replacement);
        var settings = new AgentModelProperties.Provider();
        settings.setBaseUrl(current.settings().getBaseUrl());
        settings.setApiKey(replacement == null ? current.settings().getApiKey() : replacement);
        if (!StringUtils.hasText(settings.getApiKey())) throw new IllegalArgumentException("请先输入厂商 API Key");
        return settings;
    }

    private void validateCredential(String key) {
        if (key != null && (key.isBlank() || key.length() > 4096 || key.chars().anyMatch(c -> c < 33 || c > 126))) {
            throw new IllegalArgumentException("API Key 格式无效");
        }
    }

    /** 以乐观版本切换默认厂商，缓存只在数据库事务提交后发布。 */
    @Transactional
    public AdminView saveDefault(DefaultUpdate request, String actor) {
        legacyWrites.ifPresent(LegacyConfigurationWrites::requireWritable);
        if (request == null) throw new IllegalArgumentException("默认厂商配置不能为空");
        String id = ModelVendor.resolve(request.providerId()).id();
        var current = repository.find(GLOBAL, DEFAULT);
        checkVersion(request.version(), current.map(SystemConfigRepository.Row::version).orElse(0L));
        var row = save(GLOBAL, DEFAULT, "STRING", request.version(), actor, "DEFAULT_CHANGED", id);
        String value = encode(row);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache.put(DEFAULT_CACHE, row.version(), value, DEFAULT_TTL);
            }
        });
        return adminView();
    }

    private SystemConfigRepository.Row save(String namespace, String name, String type, long expected,
                                            String actor, String action, String value) {
        long version = expected + 1;
        var row = new SystemConfigRepository.Row(version, type, crypto.encrypt(namespace, name, type, version, value),
                actor, null);
        try {
            if (!repository.save(namespace, name, expected, row)) throw versionConflict();
        } catch (DuplicateKeyException ex) {
            throw versionConflict();
        }
        repository.audit(namespace, name, version, action, actor);
        return row;
    }

    private ProviderView view(ModelVendor vendor, ProviderSnapshot snapshot) {
        return new ProviderView(vendor.id(), vendor.displayName(), snapshot.version(), snapshot.enabled(), vendor.dynamicCatalog(),
                StringUtils.hasText(snapshot.settings().getApiKey()), snapshot.settings().getModel(),
                snapshot.manualModels(), snapshot.updatedBy(), snapshot.updatedAt());
    }

    private String decodeDefault(SystemConfigRepository.Row row) {
        if (!"STRING".equals(row.type())) throw new IllegalStateException("默认厂商配置类型无效");
        return ModelVendor.resolve(crypto.decrypt(GLOBAL, DEFAULT, row.type(), row.version(), row.encrypted())).id();
    }

    private StoredProvider decodeProvider(String vendor, SystemConfigRepository.Row row) {
        if (!"JSON".equals(row.type())) throw new IllegalStateException("厂商配置类型无效");
        return read(crypto.decrypt(namespace(vendor), PROVIDER, row.type(), row.version(), row.encrypted()),
                StoredProvider.class);
    }

    private static String namespace(String vendor) {
        return GLOBAL + "." + vendor;
    }

    private void checkModels(AgentModelProperties.Model model) {
        for (String id : new String[]{model.getChat(), model.getGenerate(), model.getOptimize(), model.getNotebook()}) {
            if (id == null || !MODEL_ID.matcher(id).matches()) throw new IllegalArgumentException("模型 ID 格式无效");
        }
    }

    private void checkVersion(Long expected, long actual) {
        if (expected == null || expected != actual) throw versionConflict();
    }

    private ResponseStatusException versionConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "配置版本已变化，请刷新后重试");
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("系统配置序列化失败");
        }
    }

    private <T> T read(String value, Class<T> type) {
        try {
            T decoded = json.readValue(value, type);
            if (decoded == null) throw new IllegalStateException("系统配置为空");
            return decoded;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("系统配置格式无效");
        }
    }

    /** 后端专用的厂商调用快照，包含凭证，不得作为接口响应。 */
    public record ProviderSnapshot(long version, boolean enabled, AgentModelProperties.Provider settings,
                                   List<String> manualModels, String updatedBy, String updatedAt) {
        public ProviderSnapshot { manualModels = manualModels == null ? List.of() : List.copyOf(manualModels); }
        public boolean usable() { return enabled && StringUtils.hasText(settings.getApiKey()); }
    }

    public record AdminView(String defaultProvider, long defaultVersion, List<ProviderView> providers) {}
    public record ProviderView(String id, String label, long version, boolean enabled, boolean dynamicCatalog, boolean configured,
                               AgentModelProperties.Model models, List<String> manualModels, String updatedBy, String updatedAt) {}
    public record DefaultUpdate(String providerId, Long version) {}
    public record ProviderUpdate(Long version, Boolean enabled, AgentModelProperties.Model models, List<String> manualModels,
                                 @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String apiKey, boolean clearApiKey) {
        @Override public String toString() { return "ProviderUpdate[version=" + version + ", enabled=" + enabled + "]"; }
    }

    private record StoredProvider(boolean enabled, String apiKey, AgentModelProperties.Model models, List<String> manualModels) {}
}
