package com.putl.agentservice.client.engine.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.configuration.ModelConfigurationCache;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** 模型目录及能力的服务端权威来源，浏览器不参与厂商认证请求。 */
@Service
public class ModelCatalogService {

    private static final List<String> LEVELS = List.of("none", "minimal", "low", "medium", "high", "xhigh", "max");
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private final AgentModelProperties properties;
    private final ObjectMapper json;
    private final ManagedModelConfiguration managed;
    private final ModelConfigurationCache shared;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, CachedCatalog> cached = new ConcurrentHashMap<>();

    public ModelCatalogService(AgentModelProperties properties, ObjectMapper json) {
        this(properties, json, null, null);
    }

    @Autowired
    public ModelCatalogService(AgentModelProperties properties, ObjectMapper json,
                               ManagedModelConfiguration managed, ModelConfigurationCache shared) {
        this.properties = properties;
        this.json = json;
        this.managed = managed;
        this.shared = shared;
    }

    /**
     * 返回可公开的厂商状态及服务器默认模型，不返回密钥、内部端点或厂商错误正文。
     *
     * @return 已启用且配置凭证的厂商及其默认模型
     */
    public Providers providers() {
        String defaultId = managed == null ? properties.defaultProviderId() : managed.defaultProvider();
        List<Provider> available = new ArrayList<>();
        for (ModelVendor vendor : ModelVendor.values()) {
            var snapshot = snapshot(vendor.id());
            if (snapshot.usable()) {
                available.add(new Provider(vendor.id(), vendor.displayName(), true, vendor.dynamicCatalog(),
                        model(vendor.id(), snapshot.settings().getModel().getChat(), snapshot.version())));
            }
        }
        return new Providers(available.stream().anyMatch(provider -> provider.id().equals(defaultId)) ? defaultId : null,
                List.copyOf(available));
    }

    /**
     * 查询单个厂商的写作模型。动态厂商的成功结果短期缓存；查询失败时显示预置目录。
     *
     * @param id 已注册厂商标识
     * @return 模型与能力档位以及本次目录来源
     */
    public Catalog list(String id) {
        ModelVendor vendor = ModelVendor.resolve(id);
        var snapshot = snapshot(vendor.id());
        if (!snapshot.usable()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "模型厂商不可用");
        if (!vendor.dynamicCatalog()) return new Catalog("preset", presets(vendor.id(), snapshot));
        return cached.compute(vendor.id(), (key, old) -> {
            Instant now = Instant.now();
            var distributed = sharedCatalog(key, snapshot.version());
            if (distributed != null) return new CachedCatalog(snapshot.version(), distributed, now);
            if (old != null && old.version() == snapshot.version() && now.isBefore(old.expiresAt())) return old;
            Catalog result;
            Duration ttl;
            try {
                List<Model> discovered = discover(key, snapshot.settings());
                Map<String, Model> merged = new LinkedHashMap<>();
                discovered.forEach(model -> merged.put(model.id(), model));
                snapshot.manualModels().forEach(idValue -> merged.putIfAbsent(idValue, fallbackModel(key, idValue)));
                result = new Catalog("dynamic", List.copyOf(merged.values()));
                ttl = CACHE_TTL;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return new CachedCatalog(snapshot.version(), new Catalog("fallback", presets(key, snapshot)), now);
            } catch (IOException | RuntimeException ex) {
                result = new Catalog("fallback", presets(key, snapshot));
                ttl = Duration.ofSeconds(30);
            }
            saveShared(key, snapshot.version(), result, ttl);
            return new CachedCatalog(snapshot.version(), result, now.plus(ttl));
        }).catalog();
    }

    /**
     * 解析模型 ID 与支持能力，供运行时校验或接受合法的手填模型。
     * 使用缓存和可确认的能力规则，实时聊天路径不发起目录查询。
     *
     * @param provider 已注册厂商 ID
     * @param id 目录或手动填写的模型 ID
     * @return 模型能力。未知模型只接受厂商默认思考配置
     * @throws IllegalArgumentException 厂商或 ID 无效
     */
    public Model model(String provider, String id) {
        return model(provider, id, snapshot(provider).version());
    }

    /** 查找与调用快照版本相同的目录，运行时不会触发远程拉取。 */
    public Model model(String provider, String id, long version) {
        provider = ModelVendor.resolve(provider).id();
        if (id == null || !MODEL_ID.matcher(id).matches()) throw new IllegalArgumentException("模型 ID 格式无效");
        CachedCatalog entry = cached.get(provider);
        Catalog directory = entry != null && entry.version() == version ? entry.catalog() : sharedCatalog(provider, version);
        if (directory != null) {
            for (Model model : directory.models()) {
                if (id.equals(model.id())) return model;
            }
        }
        return fallbackModel(provider, id);
    }

    public boolean configured(String id) {
        return snapshot(id).usable();
    }

    private ManagedModelConfiguration.ProviderSnapshot snapshot(String id) {
        return managed == null ? new ManagedModelConfiguration.ProviderSnapshot(0, true,
                properties.settings(ModelVendor.resolve(id).id()), List.of(), null, null) : managed.provider(id);
    }

    private Catalog sharedCatalog(String provider, long version) {
        if (shared == null) return null;
        return shared.get("catalog:" + provider + ":" + version).map(value -> {
            try {
                return json.readValue(value, Catalog.class);
            } catch (IOException ex) {
                return null;
            }
        }).orElse(null);
    }

    private void saveShared(String provider, long version, Catalog catalog, Duration ttl) {
        if (shared == null) return;
        try {
            shared.put("catalog:" + provider + ":" + version, version, json.writeValueAsString(catalog), ttl);
        } catch (IOException ignored) {
            // The current request still has the fetched directory.
        }
    }

    /**
     * 使用指定版本或临时密钥直接查询厂商。管理后台需要知道这次密钥实际可见的模型，
     * 因此此入口跳过运行时缓存和预置目录，厂商拒绝或网络异常时返回明确错误。
     * @param id 厂商 ID
     * @param settings 只供本次认证使用的后端配置
     * @return 按当前凭证查询到的写作模型目录
     */
    public Catalog discoverForAdmin(String id, AgentModelProperties.Provider settings) {
        ModelVendor vendor = ModelVendor.resolve(id);
        if (!vendor.dynamicCatalog()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "该厂商不支持通过 API 查询模型列表");
        }
        if (!StringUtils.hasText(settings.getApiKey())) {
            throw new IllegalArgumentException("请先输入厂商 API Key");
        }
        try {
            return new Catalog("dynamic", discover(vendor.id(), settings));
        } catch (CatalogHttpException ex) {
            if (ex.status == 401 || ex.status == 403) throw new CatalogAccessDenied();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "厂商模型目录请求失败（HTTP " + ex.status + "）");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "厂商模型目录查询已中断");
        } catch (IOException | RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "无法获取厂商模型目录，请稍后重试");
        }
    }

    public Model describeModel(String provider, String modelId) {
        return fallbackModel(ModelVendor.resolve(provider).id(), modelId);
    }

    public static class CatalogAccessDenied extends ResponseStatusException {
        public CatalogAccessDenied() {
            super(HttpStatus.BAD_GATEWAY, "厂商拒绝访问模型目录，请检查 API Key 和权限");
        }
    }

    private static final class CatalogHttpException extends IOException {
        private final int status;
        private CatalogHttpException(int status) { this.status = status; }
    }

    private List<Model> discover(String provider, AgentModelProperties.Provider settings) throws IOException, InterruptedException {
        String base = settings.getBaseUrl().replaceFirst("/+$", "");
        String endpoint = base + ("deepseek".equals(provider) || base.endsWith("/v1") ? "/models" : "/v1/models");
        Map<String, Model> models = new LinkedHashMap<>();
        String cursor = null;
        for (int page = 0; page < 10; page++) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(endpoint + (cursor == null ? ""
                    : "?after_id=" + java.net.URLEncoder.encode(cursor, java.nio.charset.StandardCharsets.UTF_8))))
                    .timeout(Duration.ofSeconds(8)).header("Accept", "application/json").GET();
            if ("anthropic".equals(provider)) {
                request.header("x-api-key", settings.getApiKey()).header("anthropic-version", "2023-06-01");
            } else {
                request.header("Authorization", "Bearer " + settings.getApiKey());
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new CatalogHttpException(response.statusCode());
            JsonNode payload = json.readTree(response.body());
            if (!payload.path("data").isArray()) throw new IOException("模型目录响应无效");
            for (JsonNode item : payload.path("data")) {
                String id = item.path("id").asText("");
                if (MODEL_ID.matcher(id).matches() && isWritingModel(provider, id)) {
                    models.putIfAbsent(id, discoveredModel(provider, id, item));
                }
            }
            if (!"anthropic".equals(provider) || !payload.path("has_more").asBoolean()) break;
            String nextCursor = payload.path("last_id").asText("");
            if (nextCursor.isBlank() || nextCursor.equals(cursor)) break;
            cursor = nextCursor;
        }
        return List.copyOf(models.values());
    }

    private Model discoveredModel(String provider, String id, JsonNode object) {
        Model fallback = fallbackModel(provider, id);
        List<String> levels = new ArrayList<>(fallback.efforts());
        String mode = fallback.thinkingMode();
        if ("deepseek".equals(provider) && object.path("effort").path("supported_levels").isArray()) {
            levels.clear();
            levels.add("none");
            object.path("effort").path("supported_levels").forEach(level -> levels.add(level.asText()));
        }
        JsonNode capabilities = object.path("capabilities");
        if ("anthropic".equals(provider) && capabilities.isObject()) {
            levels.clear();
            JsonNode types = capabilities.path("thinking").path("types");
            if (types.path("disabled").path("supported").asBoolean()) levels.add("none");
            if (types.path("adaptive").path("supported").asBoolean()) {
                mode = "adaptive";
                LEVELS.stream().filter(level -> capabilities.path("effort").path(level).path("supported").asBoolean())
                        .forEach(levels::add);
            } else if (types.path("enabled").path("supported").asBoolean()) {
                mode = "budget";
                levels.addAll(List.of("low", "medium", "high"));
            }
        }
        int limit = object.path("max_output_tokens").asInt(object.path("max_tokens").asInt(0));
        String label = object.path("display_name").asText(object.path("name").asText(id));
        return new Model(id, label, LEVELS.stream().filter(levels::contains).toList(),
                mode, limit > 0 ? limit : null);
    }

    private boolean isWritingModel(String provider, String id) {
        if (!"openai".equals(provider)) return true;
        return id.matches("(gpt-[456]|o[134]).*") && !id.matches(".*(audio|realtime|transcribe|search|tts).*");
    }

    private List<Model> presets(String provider, ManagedModelConfiguration.ProviderSnapshot snapshot) {
        List<String> ids = switch (provider) {
            case "minimax" -> List.of("MiniMax-M4", "MiniMax-M3.1-Flash", "MiniMax-M3", "MiniMax-M2.7");
            case "deepseek" -> List.of("deepseek-flash", "deepseek-v4-pro");
            case "openai" -> List.of("gpt-6.2-astra", "gpt-6.2-sol", "gpt-5.4");
            case "anthropic" -> List.of("claude-sonnet-4-6", "claude-opus-4-6", "claude-sonnet-4-5");
            default -> throw new IllegalArgumentException("未知模型厂商");
        };
        return java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(snapshot.settings().getModel().getChat()),
                        java.util.stream.Stream.concat(ids.stream(), snapshot.manualModels().stream()))
                .filter(StringUtils::hasText).distinct().map(id -> fallbackModel(provider, id)).toList();
    }

    private Model fallbackModel(String provider, String id) {
        List<String> levels = List.of();
        String mode = "native";
        if ("minimax".equals(provider) && (id.equals("MiniMax-M4") || id.equals("MiniMax-M3.1-Flash"))) {
            levels = List.of("low", "medium", "high", "xhigh", "max");
            mode = "adaptive";
        } else if ("deepseek".equals(provider) && (id.equals("deepseek-flash") || id.equals("deepseek-v4-pro"))) {
            levels = List.of("none", "low", "high", "max");
        } else if ("openai".equals(provider) && id.matches("gpt-[56].*")
                && !id.matches(".*(chat|pro|search|codex).*")) {
            levels = List.of("low", "medium", "high");
        } else if ("anthropic".equals(provider) && (id.startsWith("claude-opus-4-6") || id.startsWith("claude-sonnet-4-6"))) {
            levels = List.of("none", "low", "medium", "high", "max");
            mode = "adaptive";
        } else if ("anthropic".equals(provider) && (id.startsWith("claude-sonnet-4-5") || id.startsWith("claude-haiku-4-5"))) {
            levels = List.of("none", "low", "medium", "high");
            mode = "budget";
        }
        return new Model(id, id, levels, mode, null);
    }

    /**
     * 可公开的模型设置。
     *
     * @param defaultProviderId 当前部署使用的默认厂商，不可用时为 null
     * @param providers 可使用的厂商元数据
     */
    public record Providers(String defaultProviderId, List<Provider> providers, boolean managed) {
        public Providers(String defaultProviderId, List<Provider> providers) {
            this(defaultProviderId, providers, false);
        }
    }

    /**
     * 厂商目录状态。
     *
     * @param id 稳定的厂商标识
     * @param label 界面展示名称
     * @param configured 服务端已配置凭证，未验证其权限及有效性
     * @param dynamic 是否提供动态目录
     * @param defaultModel 该厂商用于聊天的部署默认模型
     */
    public record Provider(String id, String label, boolean configured, boolean dynamic, Model defaultModel) {}

    /**
     * 单个厂商的写作模型目录。
     *
     * @param source dynamic、preset 或动态查询失败后的 fallback
     * @param models 模型及其可用的思考能力
     */
    public record Catalog(String source, List<Model> models) {}

    /**
     * 客户端可以展示的模型与能力。
     *
     * @param id 可提交给厂商的模型 ID
     * @param label 展示名称
     * @param efforts 由低到高的可选档位。空列表只允许厂商默认行为
     * @param thinkingMode 适配器使用的思考参数形式
     * @param maxOutputTokens 厂商公布的输出限额，未知时为空
     */
    public record Model(String id, String label, List<String> efforts, String thinkingMode, Integer maxOutputTokens) {}

    private record CachedCatalog(long version, Catalog catalog, Instant expiresAt) {}
}
