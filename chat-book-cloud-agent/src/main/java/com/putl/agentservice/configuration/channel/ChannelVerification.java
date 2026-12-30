package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.ModelCallScheduler;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.provider.ModelProviderRegistry;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.ModelVendor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static com.putl.agentservice.configuration.channel.ChannelAdministration.*;
import static com.putl.agentservice.configuration.channel.ModelDirectory.*;

@Service
public class ChannelVerification {
    private static final Logger log = LoggerFactory.getLogger(ChannelVerification.class);
    private final ModelDirectoryRepository repository;
    private final ChannelCredentials credentials;
    private final ModelCatalogService catalog;
    private final ModelProviderRegistry providers;
    private final ChannelVerificationResults results;
    private final ModelCallScheduler scheduler;

    ChannelVerification(ModelDirectoryRepository repository, ChannelCredentials credentials,
                        ModelCatalogService catalog, ModelProviderRegistry providers, ChannelVerificationResults results,
                        ModelCallScheduler scheduler) {
        this.repository = repository;
        this.credentials = credentials;
        this.catalog = catalog;
        this.providers = providers;
        this.results = results;
        this.scheduler = scheduler;
    }

    public Discovery discover(long id, String actor) {
        var directory = repository.load();
        var channel = channel(directory, id);
        var provider = provider(directory, channel.providerId());
        var settings = credentials.settings(channel, provider.adapterCode(), null);
        ModelCatalogService.Catalog upstream;
        try {
            upstream = catalog.discoverForAdmin(provider.adapterCode(), settings);
        } catch (ResponseStatusException ex) {
            return results.discovery(channel, List.of(), ex.getReason(),
                    ex instanceof ModelCatalogService.CatalogAccessDenied, actor);
        }
        return results.discovery(channel, upstream.models(), null, false, actor);
    }

    public void test(long channelId, long modelId, String actor) {
        var directory = repository.load();
        var channel = channel(directory, channelId);
        var provider = provider(directory, channel.providerId());
        var binding = binding(directory, channelId, modelId);
        var metadata = repository.discovery(channelId).filter(value -> value.connectionVersion() == channel.connectionVersion())
                .flatMap(value -> value.models().stream().filter(model -> model.id().equals(binding.upstreamModelId())).findFirst())
                .orElseGet(() -> catalog.describeModel(provider.adapterCode(), binding.upstreamModelId()));
        var request = ModelRequest.builder().model(binding.upstreamModelId()).addUserMessage("Reply OK.")
                .maxOutputTokens(64).build();
        var candidate = new ModelCallScheduler.Candidate<Void>(provider.id(), binding.upstreamModelId(), control -> {
            var current = repository.load();
            var currentChannel = channel(current, channelId);
            var currentBinding = binding(current, channelId, modelId);
            if (currentChannel.connectionVersion() != channel.connectionVersion()
                    || !currentBinding.upstreamModelId().equals(binding.upstreamModelId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "渠道或模型已变更，请重新测试");
            }
            var settings = credentials.settings(currentChannel, provider.adapterCode(), null);
            settings.setTimeoutMs(Math.min(settings.getTimeoutMs() == null ? 15000 : settings.getTimeoutMs(), 15000));
            try {
                control.throwIfCancelled();
                providers.resolve(provider.adapterCode()).verify(request, settings);
                return null;
            } catch (ModelDispatchException ex) {
                control.throwIfCancelled();
                throw ex;
            } catch (RuntimeException ex) {
                control.throwIfCancelled();
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "模型调用验证失败，请检查凭证、渠道和模型 ID");
            }
        });
        scheduler.execute(List.of(candidate), false, actor, StreamingControl.noop());
        results.tested(channel, binding, metadata, actor);
    }

    @Scheduled(initialDelayString = "${agent.model-management.discovery-initial-ms:10000}",
            fixedDelayString = "${agent.model-management.discovery-delay-ms:60000}")
    public void refreshEnabledChannels() {
        try {
            var directory = repository.load();
            for (var channel : directory.channels()) {
                var provider = provider(directory, channel.providerId());
                if (channel.enabled() && channel.configured() && provider.enabled()
                        && ModelVendor.resolve(provider.adapterCode()).dynamicCatalog() && discoveryDue(channel)) {
                    refresh(channel.id());
                }
            }
        } catch (org.springframework.dao.DataAccessException ex) {
            log.warn("Unable to load Agent channels for discovery ({})", ex.getClass().getSimpleName());
        }
    }

    private boolean discoveryDue(Channel channel) {
        return repository.discovery(channel.id()).filter(value -> value.connectionVersion() == channel.connectionVersion())
                .map(value -> value.lastAttemptAt().plus(value.lastError() == null ? 360 : 5, ChronoUnit.MINUTES)
                        .isBefore(Instant.now())).orElse(true);
    }

    private void refresh(long id) {
        try {
            discover(id, "system");
        } catch (RuntimeException ex) {
            log.warn("Agent channel discovery failed. channelId={}, error={}", id, ex.getClass().getSimpleName());
        }
    }
}
