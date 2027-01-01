package com.putl.agentservice.configuration.channel;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelTarget;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.dto.AgentModelSelection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
public class ManagedModelDirectory {
    private static final Logger log = LoggerFactory.getLogger(ManagedModelDirectory.class);
    private final ModelDirectoryRepository repository;
    private final ChannelCredentials credentials;
    private volatile ModelDirectory loaded;

    ManagedModelDirectory(ModelDirectoryRepository repository, ChannelCredentials credentials) {
        this.repository = repository;
        this.credentials = credentials;
    }

    ModelDirectory current() {
        long revision = repository.state().revision();
        ModelDirectory cached = loaded;
        return cached != null && cached.state().revision() >= revision ? cached : reload();
    }

    private synchronized ModelDirectory reload() {
        var snapshot = repository.load();
        if (loaded == null || snapshot.state().revision() >= loaded.state().revision()) loaded = snapshot;
        return loaded;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelayString = "${agent.model-management.reconcile-ms:3000}")
    public void reconcile() {
        try {
            current();
        } catch (org.springframework.dao.DataAccessException ex) {
            log.warn("Unable to reconcile Agent model directory ({})", ex.getClass().getSimpleName());
        }
    }

    public ModelCatalogService.Providers providers() {
        var directory = published();
        Instant now = Instant.now();
        var providers = directory.providers().stream().filter(provider -> directory.models().stream()
                        .anyMatch(model -> model.providerId().equals(provider.id()) && directory.route(model, now).isPresent()))
                .map(provider -> new ModelCatalogService.Provider(provider.id(), provider.displayName(), true,
                        ModelVendor.resolve(provider.adapterCode()).dynamicCatalog(),
                        directory.defaultModel(provider.id(), "chat").flatMap(model -> directory.route(model, now))
                                .map(ModelDirectory.Route::publicModel).orElse(null)))
                .toList();
        String selected = directory.state().defaultProviderId();
        return new ModelCatalogService.Providers(
                providers.stream().anyMatch(provider -> provider.id().equals(selected) && provider.defaultModel() != null)
                        ? selected : null, providers, true);
    }

    public ModelCatalogService.Catalog catalog(String providerId) {
        var directory = published();
        String provider = ModelVendor.resolve(providerId).id();
        Instant now = Instant.now();
        var models = directory.models().stream().filter(model -> model.providerId().equals(provider))
                .flatMap(model -> directory.route(model, now).stream()).map(ModelDirectory.Route::publicModel).toList();
        if (models.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该厂商暂无可用模型");
        return new ModelCatalogService.Catalog("managed", models);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<ModelTarget> targets(AgentModelSelection selection, String taskCode) {
        return routes(selection, taskCode).stream().map(ManagedModelDirectory::target).toList();
    }

    /** 预算预检只使用已发布的公共模型信息，不读取渠道凭证。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<ModelCatalogService.Model> candidates(AgentModelSelection selection, String taskCode) {
        return routes(selection, taskCode).stream().map(ModelDirectory.Route::publicModel).toList();
    }

    private List<ModelDirectory.Route> routes(AgentModelSelection selection, String taskCode) {
        var directory = published();
        if (selection == null || !selection.automatic()) {
            return List.of(select(directory, selection, taskCode));
        }
        Instant now = Instant.now();
        return directory.providers().stream()
                .sorted(Comparator.comparing(provider -> !provider.id().equals(directory.state().defaultProviderId())))
                .flatMap(provider -> directory.defaultModel(provider.id(), taskDefault(taskCode))
                        .flatMap(model -> directory.route(model, now)).stream())
                .toList();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ResolvedModel resolveTarget(ModelTarget target) {
        for (int attempt = 0; attempt < 3; attempt++) {
            var directory = published();
            var route = directory.model(target.providerId(), target.modelId())
                    .flatMap(model -> directory.route(model, Instant.now())).orElseThrow(ManagedModelDirectory::unavailable);
            var settings = credentials.settings(route.channel(), route.provider().adapterCode(), null);
            if (repository.state().revision() == directory.state().revision()) {
                settings.setPublicModelId(route.model().modelKey());
                return new ResolvedModel(route.provider().adapterCode(), route.binding().upstreamModelId(),
                        route.publicModel(), settings, route.channel().id());
            }
        }
        throw new IllegalStateException("模型配置正在更新，请稍后重试");
    }

    private ModelDirectory published() {
        try {
            var directory = current();
            if (directory.state().managed()) return directory;
        } catch (org.springframework.dao.DataAccessException ex) {
            log.debug("Cannot load the published Agent directory", ex);
        }
        throw new ModelDispatchException(ModelDispatchException.Code.MODEL_DIRECTORY_NOT_READY);
    }

    private static ModelTarget target(ModelDirectory.Route route) {
        return new ModelTarget(route.provider().id(), route.model().modelKey());
    }

    private static ModelDispatchException unavailable() {
        return new ModelDispatchException(ModelDispatchException.Code.MODEL_ROUTE_UNAVAILABLE);
    }

    private ModelDirectory.Route select(ModelDirectory directory, AgentModelSelection selection, String taskCode) {
        String provider = selection != null && StringUtils.hasText(selection.providerId())
                ? ModelVendor.resolve(selection.providerId()).id() : directory.state().defaultProviderId();
        boolean explicit = selection != null && StringUtils.hasText(selection.modelId());
        var model = explicit ? directory.model(provider, selection.modelId().strip())
                : directory.defaultModel(provider, selection == null ? taskDefault(taskCode) : "chat");
        return model.flatMap(value -> directory.route(value, Instant.now())).orElseThrow(ManagedModelDirectory::unavailable);
    }

    private static String taskDefault(String taskCode) {
        return switch (taskCode) {
            case "article_reading" -> ModelDirectory.COMMENT_READING;
            case "article_generate" -> "generate";
            case "notebook_summarize" -> "notebook";
            case "article_optimize", "draft_edit_step", "draft_edit_review",
                 "draft_evidence_review", "article_summary" -> "optimize";
            default -> "chat";
        };
    }

    public record ResolvedModel(String adapterCode, String upstreamModelId, ModelCatalogService.Model metadata,
                                AgentModelProperties.Provider settings, long channelId) {
        @Override public String toString() {
            return "ResolvedModel[adapterCode=" + adapterCode + ", upstreamModelId=" + upstreamModelId + "]";
        }
    }
}
