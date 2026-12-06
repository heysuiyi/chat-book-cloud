package com.putl.agentservice.configuration.channel;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.putl.agentservice.configuration.channel.ChannelManagementCommands.*;
import static com.putl.agentservice.configuration.channel.ModelDirectory.*;
import static com.putl.agentservice.configuration.channel.ModelManagementRevisions.conflict;

@Service
public class ChannelAdministration {
    static final Set<String> TASKS = Set.of("chat", "generate", "notebook", "optimize", COMMENT_READING);
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    private static final Pattern CHANNEL_CODE = Pattern.compile("[a-z0-9][a-z0-9-]{0,47}");
    private final ModelDirectoryRepository repository;
    private final ChannelCredentials credentials;
    private final ModelManagementRevisions revisions;

    ChannelAdministration(ModelDirectoryRepository repository, ChannelCredentials credentials,
                          ModelManagementRevisions revisions) {
        this.repository = repository;
        this.credentials = credentials;
        this.revisions = revisions;
    }

    public ModelDirectory view() {
        return repository.load();
    }

    public Discovery discovery(long id) {
        channel(repository.load(), id);
        return repository.discovery(id).orElse(null);
    }

    @Transactional
    public long createChannel(ChannelEdit request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var provider = provider(directory, request.providerId());
        if (request.code() == null || !CHANNEL_CODE.matcher(request.code()).matches()) {
            throw new IllegalArgumentException("渠道编码须使用小写字母、数字或连字符");
        }
        if (request.clearApiKey()) throw new IllegalArgumentException("新渠道无需清除凭证");
        if (directory.channels().stream().anyMatch(value -> value.providerId().equals(provider.id())
                && value.code().equals(request.code()))) throw conflict("渠道编码已存在");
        credentials.endpoint(provider.adapterCode(), request.endpointRef(), request.baseUrl());
        repository.insertChannel(provider.id(), request.code(), label(request.name(), 120), request.endpointRef(),
                request.baseUrl(), false, null);
        var channel = repository.load().channels().stream().filter(value ->
                value.providerId().equals(provider.id()) && value.code().equals(request.code())).findFirst().orElseThrow();
        credentials.save(channel.id(), request.apiKey(), false, actor);
        return revisions.publish(state, "CHANNEL_CREATED", actor);
    }

    @Transactional
    public long editChannel(long id, ChannelEdit request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var channel = channel(directory, id);
        var provider = provider(directory, channel.providerId());
        credentials.endpoint(provider.adapterCode(), request.endpointRef(), request.baseUrl());
        if (request.clearApiKey() && request.apiKey() != null) throw new IllegalArgumentException("不能同时替换和清除 API Key");
        boolean connectionChanged = !channel.endpointRef().equals(request.endpointRef())
                || !Objects.equals(channel.baseUrl(), request.baseUrl())
                || request.apiKey() != null || request.clearApiKey();
        if (connectionChanged && !request.clearApiKey() && directory.models().stream()
                .map(model -> directory.route(model, Instant.now())).flatMap(java.util.Optional::stream)
                .anyMatch(route -> route.channel().id() == id)) {
            throw conflict("请先验证新的渠道并切换首选渠道，或停用当前渠道后修改连接");
        }
        credentials.save(id, request.apiKey(), request.clearApiKey(), actor);
        repository.updateChannel(channel, label(request.name(), 120), request.endpointRef(), request.baseUrl(),
                channel.enabled() && !request.clearApiKey(), channel.connectionVersion() + (connectionChanged ? 1 : 0));
        return revisions.publish(state, "CHANNEL_UPDATED", actor);
    }

    @Transactional
    public long setChannelAvailability(long id, Availability request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var channel = channel(directory, id);
        if (request.enabled()) {
            if (!channel.configured() || directory.bindings().stream().noneMatch(binding -> binding.channelId() == id
                    && binding.enabled() && binding.verified(channel, Instant.now()))) {
                throw conflict("请先配置凭证并验证至少一个已启用的模型绑定");
            }
        }
        repository.setChannelEnabled(id, request.enabled());
        return finishAvailability(state, request.replacement(), "CHANNEL_STATUS", actor);
    }

    @Transactional
    public long setProviderAvailability(String id, Availability request, String actor) {
        var state = revisions.lock(request.revision());
        provider(repository.load(), id);
        repository.setProviderEnabled(id, request.enabled());
        return finishAvailability(state, request.replacement(), "PROVIDER_STATUS", actor);
    }

    @Transactional
    public long createModel(ModelEdit request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        provider(directory, request.providerId());
        checkModelId(request.modelKey());
        if (directory.model(request.providerId(), request.modelKey()).isPresent()) throw conflict("模型 ID 已存在");
        repository.insertModel(request.providerId(), request.modelKey(), label(request.displayName(), 160), null, false);
        return revisions.publish(state, "MODEL_CREATED", actor);
    }

    @Transactional
    public long editModel(long id, ModelEdit request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var model = model(directory, id);
        Long preferred = request.preferredChannelId();
        if (preferred != null) {
            sameProvider(model, channel(directory, preferred));
            binding(directory, preferred, id);
        }
        repository.updateModel(id, label(request.displayName(), 160), preferred, model.enabled());
        if (model.enabled() && !java.util.Objects.equals(model.preferredChannelId(), preferred)) requireRoute(id);
        return revisions.publish(state, "MODEL_UPDATED", actor);
    }

    @Transactional
    public long setUpstreamContextWindow(long channelId, ContextWindowEdit request, String actor) {
        String upstreamId = request.upstreamModelId();
        checkModelId(upstreamId);
        Integer tokens = request.contextWindowTokens();
        if (tokens != null && tokens <= 0) {
            throw new IllegalArgumentException("上下文大小须为正整数");
        }
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var selected = channel(directory, channelId);
        boolean bound = directory.bindings().stream().anyMatch(binding -> binding.channelId() == channelId
                && binding.upstreamModelId().equals(upstreamId));
        boolean discovered = !bound && repository.discovery(channelId)
                .filter(result -> result.connectionVersion() == selected.connectionVersion())
                .stream().flatMap(result -> result.models().stream()).anyMatch(model -> model.id().equals(upstreamId));
        if (!bound && !discovered) throw missing("当前渠道未找到该上游模型");
        repository.saveUpstreamContextWindow(channelId, upstreamId, tokens);
        return revisions.publish(state, "UPSTREAM_CONTEXT_WINDOW_UPDATED", actor);
    }

    @Transactional
    public long setModelAvailability(long id, Availability request, String actor) {
        var state = revisions.lock(request.revision());
        var model = model(repository.load(), id);
        repository.updateModel(id, model.displayName(), model.preferredChannelId(), request.enabled());
        if (request.enabled()) requireRoute(id);
        return finishAvailability(state, request.replacement(), "MODEL_STATUS", actor);
    }

    @Transactional
    public long saveBinding(long channelId, BindingEdit request, String actor) {
        var state = revisions.lock(request.revision());
        var directory = repository.load();
        var model = model(directory, request.modelId());
        var channel = channel(directory, channelId);
        sameProvider(model, channel);
        checkModelId(request.upstreamModelId());
        var old = directory.bindings().stream().filter(value -> value.channelId() == channelId
                && value.modelId() == model.id() && value.upstreamModelId().equals(request.upstreamModelId()))
                .findFirst().orElse(null);
        var configured = new Binding(channelId, model.id(), request.upstreamModelId(), request.enabled(),
                old == null ? null : old.metadata(), old == null ? null : old.verification(),
                old == null ? null : old.verifiedConnectionVersion(), old == null ? null : old.verifiedAt());
        repository.saveBinding(applyDiscovery(channel, configured));
        return revisions.publish(state, "BINDING_UPDATED", actor);
    }

    private Binding applyDiscovery(Channel channel, Binding binding) {
        Instant now = Instant.now();
        if ("CALL".equals(binding.verification()) && binding.verified(channel, now)) return binding;
        var discovery = repository.discovery(channel.id()).filter(result ->
                result.connectionVersion() == channel.connectionVersion() && result.lastSuccessAt() != null
                        && result.lastError() == null && result.lastSuccessAt().plus(java.time.Duration.ofDays(7)).isAfter(now));
        return discovery.flatMap(result -> result.models().stream()
                .filter(model -> model.id().equals(binding.upstreamModelId())).findFirst()
                .map(model -> new Binding(binding.channelId(), binding.modelId(), binding.upstreamModelId(),
                        binding.enabled(), model, "CATALOG", channel.connectionVersion(), result.lastSuccessAt())))
                .orElse(binding);
    }

    @Transactional
    public long saveDefaults(Defaults request, String actor) {
        var state = revisions.lock(request.revision());
        String selected = applyDefaults(request, state.defaultProviderId());
        return revisions.publish(state, state.managed(), selected, "DEFAULTS_UPDATED", actor);
    }

    private String applyDefaults(Defaults request, String currentDefault) {
        var directory = repository.load();
        if (request.models() != null && !request.models().isEmpty()) {
            provider(directory, request.providerId());
            request.models().forEach((task, id) -> {
                if (id == null && COMMENT_READING.equals(task)) {
                    repository.clearDefault(request.providerId(), task);
                    return;
                }
                if (!TASKS.contains(task) || id == null) throw new IllegalArgumentException("任务默认模型参数无效");
                var model = model(directory, id);
                if (!model.providerId().equals(request.providerId()) || directory.route(model, Instant.now()).isEmpty()) {
                    throw conflict("任务默认项必须使用该厂商已上架且可用的模型");
                }
                repository.saveDefault(request.providerId(), task, id);
            });
        }
        if (!StringUtils.hasText(request.defaultProviderId())) return currentDefault;
        var selected = provider(directory, request.defaultProviderId());
        requireDefaults(repository.load(), selected.id());
        return selected.id();
    }

    private long finishAvailability(State state, Defaults replacement, String action, String actor) {
        String selected = replacement == null ? state.defaultProviderId() : applyDefaults(replacement, state.defaultProviderId());
        return revisions.publish(state, state.managed(), selected, action, actor);
    }

    private void requireRoute(long id) {
        var directory = repository.load();
        if (directory.route(model(directory, id), Instant.now()).isEmpty()) {
            throw conflict("请先验证并启用首选渠道及其模型绑定");
        }
    }

    static void requireDefaults(ModelDirectory directory, String providerId) {
        if (TASKS.stream().anyMatch(task -> directory.defaultModel(providerId, task)
                .flatMap(model -> directory.route(model, Instant.now())).isEmpty())) {
            throw conflict("默认厂商的任务默认模型须可调用");
        }
    }

    static Provider provider(ModelDirectory directory, String id) {
        return directory.providers().stream().filter(provider -> provider.id().equals(id)).findFirst()
                .orElseThrow(() -> missing("厂商不存在"));
    }

    static Channel channel(ModelDirectory directory, long id) {
        return directory.channels().stream().filter(channel -> channel.id() == id).findFirst()
                .orElseThrow(() -> missing("渠道不存在"));
    }

    static Model model(ModelDirectory directory, long id) {
        return directory.models().stream().filter(model -> model.id() == id).findFirst()
                .orElseThrow(() -> missing("模型不存在"));
    }

    static Binding binding(ModelDirectory directory, long channelId, long modelId) {
        return directory.bindings().stream().filter(value -> value.channelId() == channelId && value.modelId() == modelId)
                .findFirst().orElseThrow(() -> missing("渠道与模型绑定不存在"));
    }

    private static void sameProvider(Model model, Channel channel) {
        if (!model.providerId().equals(channel.providerId())) throw new IllegalArgumentException("模型与渠道必须属于同一厂商");
    }

    static void checkModelId(String value) {
        if (value == null || !MODEL_ID.matcher(value).matches()) throw new IllegalArgumentException("模型 ID 格式无效");
    }

    private static String label(String value, int maxLength) {
        if (!StringUtils.hasText(value) || value.strip().length() > maxLength) throw new IllegalArgumentException("显示名称格式无效");
        return value.strip();
    }

    private static ResponseStatusException missing(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
