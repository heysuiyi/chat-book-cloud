package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Non-secret configuration loaded together from a single database snapshot. */
public record ModelDirectory(State state, List<Provider> providers, List<Channel> channels,
                             List<Model> models, List<Binding> bindings, List<TaskDefault> defaults) {
    public record State(long revision, boolean managed, String defaultProviderId) {}
    public record Provider(String id, String adapterCode, String displayName, boolean enabled) {}
    public record Channel(long id, String providerId, String code, String name, String endpointRef, String baseUrl,
                          boolean enabled, long connectionVersion, boolean configured, Long legacySourceVersion) {}
    public record Model(long id, String providerId, String modelKey, String displayName,
                        Long preferredChannelId, boolean enabled) {}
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
            Integer contextWindow = metadata.contextWindowTokens();
            if (contextWindow == null) {
                contextWindow = ModelCatalogService.publishedContextWindow(provider.adapterCode(), binding.upstreamModelId());
            }
            return new ModelCatalogService.Model(model.modelKey(), model.displayName(),
                    metadata.efforts(), metadata.thinkingMode(), metadata.maxOutputTokens(), contextWindow);
        }
    }

    public Optional<Model> model(String providerId, String modelKey) {
        return models.stream().filter(model -> model.providerId().equals(providerId)
                && model.modelKey().equals(modelKey)).findFirst();
    }

    public Optional<Model> defaultModel(String providerId, String taskCode) {
        return defaults.stream().filter(value -> value.providerId().equals(providerId)
                && value.taskCode().equals(taskCode)).findFirst()
                .flatMap(value -> models.stream().filter(model -> model.id() == value.modelId()).findFirst());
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
