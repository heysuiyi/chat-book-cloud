package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Non-secret configuration loaded together from a single database snapshot. */
public record ModelDirectory(State state, List<Provider> providers, List<Channel> channels,
                             List<Model> models, List<Binding> bindings, List<TaskDefault> defaults) {
    static final String COMMENT_READING = "comment_reading";

    public record State(long revision, boolean managed, String defaultProviderId) {}
    public record Provider(String id, String adapterCode, String displayName, boolean enabled) {}
    public record Channel(long id, String providerId, String code, String name, String endpointRef, String baseUrl,
                          boolean enabled, long connectionVersion, boolean configured, Long legacySourceVersion) {}
    public record Model(long id, String providerId, String modelKey, String displayName,
                        Long preferredChannelId, boolean enabled, Integer contextWindowTokens) {}
    public record Binding(long channelId, long modelId, String upstreamModelId, boolean enabled,
                          ModelCatalogService.Model metadata, String verification,
                          Long verifiedConnectionVersion, Instant verifiedAt) {
        public boolean verified(Channel channel, Instant now) {
            return Objects.equals(verifiedConnectionVersion, channel.connectionVersion())
                    && verifiedAt != null
                    && ("CALL".equals(verification) || ("CATALOG".equals(verification)
                    && verifiedAt.plus(7, ChronoUnit.DAYS).isAfter(now)));
        }
    }
    public record TaskDefault(String providerId, String taskCode, long modelId) {}
    public record Discovery(long connectionVersion, List<ModelCatalogService.Model> models,
                            Instant lastSuccessAt, Instant lastAttemptAt, String lastError) {}
    public record Route(Provider provider, Channel channel, Model model, Binding binding) {
        public ModelCatalogService.Model publicModel() {
            var metadata = binding.metadata();
            int contextWindow = model.contextWindowTokens() != null ? model.contextWindowTokens()
                    : automaticContextWindow(provider, model, binding);
            return new ModelCatalogService.Model(model.modelKey(), model.displayName(),
                    metadata.efforts(), metadata.thinkingMode(), metadata.maxOutputTokens(), contextWindow);
        }
    }

    public Optional<Model> model(String providerId, String modelKey) {
        return models.stream().filter(model -> model.providerId().equals(providerId)
                && model.modelKey().equals(modelKey)).findFirst();
    }

    public Optional<Model> defaultModel(String providerId, String taskCode) {
        var selection = defaults.stream().filter(value -> value.providerId().equals(providerId)
                && value.taskCode().equals(taskCode)).findFirst();
        if (selection.isEmpty() && COMMENT_READING.equals(taskCode)) return defaultModel(providerId, "chat");
        return selection.flatMap(value -> models.stream().filter(model -> model.id() == value.modelId()).findFirst());
    }

    @JsonProperty("automaticContextWindows")
    public Map<Long, Integer> automaticContextWindows() {
        Map<Long, Integer> windows = new HashMap<>();
        for (Model model : models) {
            var provider = providers.stream().filter(value -> value.id().equals(model.providerId())).findFirst().orElseThrow();
            var binding = bindings.stream().filter(value -> value.modelId() == model.id()
                    && Objects.equals(value.channelId(), model.preferredChannelId())).findFirst().orElse(null);
            windows.put(model.id(), automaticContextWindow(provider, model, binding));
        }
        return windows;
    }

    private static int automaticContextWindow(Provider provider, Model model, Binding binding) {
        return ModelCatalogService.contextWindowOrDefault(provider.adapterCode(),
                binding == null ? model.modelKey() : binding.upstreamModelId(),
                binding == null || binding.metadata() == null ? null : binding.metadata().contextWindowTokens());
    }

    public Optional<Route> route(Model model, Instant now) {
        if (!model.enabled() || model.preferredChannelId() == null) return Optional.empty();
        var provider = providers.stream().filter(value -> value.id().equals(model.providerId()) && value.enabled()).findFirst();
        var channel = channels.stream().filter(value -> value.id() == model.preferredChannelId()
                && value.providerId().equals(model.providerId()) && value.enabled() && value.configured()).findFirst();
        if (provider.isEmpty() || channel.isEmpty()) return Optional.empty();
        return bindings.stream().filter(value -> value.channelId() == channel.get().id() && value.modelId() == model.id()
                        && value.enabled() && value.metadata() != null && value.verified(channel.get(), now))
                .findFirst().map(binding -> new Route(provider.get(), channel.get(), model, binding));
    }
}
