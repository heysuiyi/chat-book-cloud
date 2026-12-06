package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.putl.agentservice.configuration.channel.ChannelAdministration.*;
import static com.putl.agentservice.configuration.channel.ModelDirectory.*;
import static com.putl.agentservice.configuration.channel.ModelManagementRevisions.conflict;

@Service
class ChannelVerificationResults {
    private final ModelDirectoryRepository repository;
    private final ModelManagementRevisions revisions;

    ChannelVerificationResults(ModelDirectoryRepository repository, ModelManagementRevisions revisions) {
        this.repository = repository;
        this.revisions = revisions;
    }

    @Transactional
    public Discovery discovery(Channel tested, List<ModelCatalogService.Model> models, String error,
                               boolean accessDenied, String actor) {
        State state = repository.lockState();
        var directory = repository.load();
        requireCurrent(tested, directory);
        Instant now = Instant.now();
        var previous = repository.discovery(tested.id())
                .filter(value -> value.connectionVersion() == tested.connectionVersion()).orElse(null);
        var discovery = error == null
                ? new Discovery(tested.connectionVersion(), List.copyOf(models), now, now, null)
                : new Discovery(tested.connectionVersion(), previous == null ? List.of() : previous.models(),
                previous == null ? null : previous.lastSuccessAt(), now, error);
        repository.saveDiscovery(tested.id(), discovery);
        var discovered = discovery.models().stream().collect(Collectors.toMap(ModelCatalogService.Model::id,
                Function.identity(), (first, duplicate) -> first));
        if (refreshBindings(directory, tested, error == null ? discovered : Map.of(), accessDenied, now)) {
            revisions.publish(state, "CHANNEL_VERIFICATION", actor);
        }
        return discovery;
    }

    @Transactional
    public void tested(Channel tested, Binding original, ModelCatalogService.Model metadata, String actor) {
        State state = repository.lockState();
        var directory = repository.load();
        requireCurrent(tested, directory);
        var binding = binding(directory, tested.id(), original.modelId());
        if (!binding.upstreamModelId().equals(original.upstreamModelId())) throw conflict("模型已变更，请重新测试");
        repository.saveBinding(verified(binding, tested, metadata, "CALL", Instant.now()));
        revisions.publish(state, "MODEL_TESTED", actor);
    }

    private boolean refreshBindings(ModelDirectory directory, Channel channel,
                                    Map<String, ModelCatalogService.Model> models, boolean denied, Instant now) {
        boolean changed = false;
        for (var binding : directory.bindings()) {
            if (binding.channelId() != channel.id()) continue;
            var metadata = models.get(binding.upstreamModelId());
            if (denied && binding.verifiedConnectionVersion() != null) {
                repository.saveBinding(new Binding(binding.channelId(), binding.modelId(), binding.upstreamModelId(),
                        binding.enabled(), binding.metadata(), null, null, null));
                changed = true;
            } else if (metadata != null && "CALL".equals(binding.verification()) && binding.verified(channel, now)) {
                var current = binding.metadata();
                if (current != null && !Objects.equals(current.contextWindowTokens(), metadata.contextWindowTokens())) {
                    var updated = new ModelCatalogService.Model(current.id(), current.label(), current.efforts(),
                            current.thinkingMode(), current.maxOutputTokens(), metadata.contextWindowTokens());
                    repository.saveBinding(verified(binding, channel, updated, "CALL", binding.verifiedAt()));
                    changed = true;
                }
            } else if (metadata != null) {
                repository.saveBinding(verified(binding, channel, metadata, "CATALOG", now));
                changed = true;
            }
        }
        return changed;
    }

    private static Binding verified(Binding binding, Channel channel, ModelCatalogService.Model metadata,
                                    String kind, Instant now) {
        return new Binding(binding.channelId(), binding.modelId(), binding.upstreamModelId(), binding.enabled(),
                metadata, kind, channel.connectionVersion(), now);
    }

    private static void requireCurrent(Channel tested, ModelDirectory directory) {
        if (channel(directory, tested.id()).connectionVersion() != tested.connectionVersion()) {
            throw conflict("渠道连接已变更，请重新验证");
        }
    }
}
