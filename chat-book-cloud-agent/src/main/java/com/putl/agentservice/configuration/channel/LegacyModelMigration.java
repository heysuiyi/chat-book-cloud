package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.configuration.LegacyModelConfigurationReader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static com.putl.agentservice.configuration.channel.ModelManagementRevisions.conflict;

@Service
public class LegacyModelMigration {
    private static final String LEGACY_CHANNEL = "legacy-default";
    private static final List<ModelVendor> LEGACY_VENDORS =
            List.of(ModelVendor.MINIMAX, ModelVendor.DEEPSEEK, ModelVendor.OPENAI, ModelVendor.ANTHROPIC);
    private final LegacyModelConfigurationReader legacy;
    private final ModelDirectoryRepository repository;
    private final ChannelCredentials credentials;
    private final ModelManagementRevisions revisions;

    LegacyModelMigration(LegacyModelConfigurationReader legacy, ModelDirectoryRepository repository,
                         ChannelCredentials credentials, ModelManagementRevisions revisions) {
        this.legacy = legacy;
        this.repository = repository;
        this.credentials = credentials;
        this.revisions = revisions;
    }

    @Transactional
    public long importLegacy(long expected, String actor) {
        var state = revisions.lock(expected);
        if (state.managed()) throw conflict("渠道目录已启用");
        var current = repository.load();
        boolean changed = false;
        for (ModelVendor vendor : LEGACY_VENDORS) {
            var source = legacy.provider(vendor.id());
            var channel = importedChannel(current, vendor.id());
            if (channel != null) {
                checkSource(channel, source.version());
            } else {
                importProvider(vendor, source, actor);
                changed = true;
            }
        }
        String selected = state.defaultProviderId() == null ? legacy.defaultProvider() : state.defaultProviderId();
        return changed ? revisions.publish(state, false, selected, "LEGACY_IMPORTED", actor) : state.revision();
    }

    @Transactional
    public long activate(long expected, String actor) {
        var state = revisions.lock(expected);
        if (state.managed()) return state.revision();
        var directory = repository.load();
        for (ModelVendor vendor : LEGACY_VENDORS) {
            var source = legacy.provider(vendor.id());
            if (source.usable()) {
                var channel = importedChannel(directory, vendor.id());
                if (channel == null) throw conflict("请先导入旧配置");
                checkSource(channel, source.version());
                if (directory.providers().stream().anyMatch(provider -> provider.id().equals(vendor.id()) && provider.enabled())) {
                    ChannelAdministration.requireDefaults(directory, vendor.id());
                }
            }
        }
        ChannelAdministration.requireDefaults(directory, state.defaultProviderId());
        return revisions.publish(state, true, state.defaultProviderId(), "DIRECTORY_ACTIVATED", actor);
    }

    private void importProvider(ModelVendor vendor, LegacyModelConfigurationReader.ProviderSnapshot source, String actor) {
        repository.insertChannel(vendor.id(), LEGACY_CHANNEL, vendor.displayName() + " · 旧配置",
                ChannelCredentials.PROVIDER_DEFAULT, null, source.usable(), source.version());
        var directory = repository.load();
        var channel = importedChannel(directory, vendor.id());
        String apiKey = source.settings().getApiKey();
        if (StringUtils.hasText(apiKey)) credentials.save(channel.id(), apiKey, false, actor);
        var defaults = source.settings().getModel();
        Map<String, String> taskModels = Map.of("chat", defaults.getChat(), "generate", defaults.getGenerate(),
                "notebook", defaults.getNotebook(), "optimize", defaults.getOptimize());
        var ids = new LinkedHashSet<>(taskModels.values());
        ids.addAll(source.manualModels());
        for (String id : ids) {
            ChannelAdministration.checkModelId(id);
            if (directory.model(vendor.id(), id).isPresent()) throw conflict("旧模型与已有配置冲突，请先完成导入");
            long modelId = repository.insertModel(vendor.id(), id, id, channel.id(), source.usable());
            repository.saveBinding(new ModelDirectory.Binding(channel.id(), modelId, id, true, null, null, null, null));
            taskModels.forEach((task, value) -> {
                if (value.equals(id)) repository.saveDefault(vendor.id(), task, modelId);
            });
        }
    }

    @Transactional
    public long importDiscoveredModels(long id, long expected, String actor) {
        var state = revisions.lock(expected);
        var directory = repository.load();
        var channel = ChannelAdministration.channel(directory, id);
        if (state.managed() || channel.legacySourceVersion() == null || !channel.enabled() || !channel.configured()) {
            throw conflict("仅可在切换前导入启用中的旧渠道目录");
        }
        var discovery = repository.discovery(id)
                .filter(result -> result.connectionVersion() == channel.connectionVersion() && result.lastError() == null
                        && result.lastSuccessAt() != null
                        && result.lastSuccessAt().plus(java.time.Duration.ofDays(7)).isAfter(java.time.Instant.now()))
                .orElseThrow(() -> conflict("请先成功获取该渠道的上游模型目录"));
        boolean changed = false;
        for (var metadata : discovery.models()) {
            if (directory.model(channel.providerId(), metadata.id()).isPresent()) continue;
            long modelId = repository.insertModel(channel.providerId(), metadata.id(), metadata.id(), id, true);
            repository.saveBinding(new ModelDirectory.Binding(id, modelId, metadata.id(), true, metadata, "CATALOG",
                    channel.connectionVersion(), discovery.lastSuccessAt()));
            changed = true;
        }
        return changed ? revisions.publish(state, "LEGACY_CATALOG_IMPORTED", actor) : state.revision();
    }

    private static void checkSource(ModelDirectory.Channel channel, long version) {
        if (!java.util.Objects.equals(channel.legacySourceVersion(), version)) {
            throw conflict("旧厂商配置在导入后发生变更，请按最新配置核对渠道后再切换");
        }
    }

    private static ModelDirectory.Channel importedChannel(ModelDirectory directory, String provider) {
        return directory.channels().stream().filter(channel -> channel.providerId().equals(provider)
                && LEGACY_CHANNEL.equals(channel.code())).findFirst().orElse(null);
    }
}
