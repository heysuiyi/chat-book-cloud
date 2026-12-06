package com.putl.agentservice.configuration.channel;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static com.putl.agentservice.configuration.channel.ModelDirectory.*;

@Repository
public class ModelDirectoryRepository {
    private static final RowMapper<State> STATE = (rs, row) ->
            new State(rs.getLong("revision"), rs.getBoolean("managed"), rs.getString("default_provider_id"));
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public ModelDirectoryRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public State state() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT * FROM agent_model_config_state WHERE id=1", STATE));
    }

    State lockState() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT * FROM agent_model_config_state WHERE id=1 FOR UPDATE", STATE));
    }

    void publish(State state) {
        jdbc.update("UPDATE agent_model_config_state SET revision=?, managed=?, default_provider_id=? WHERE id=1",
                state.revision(), state.managed(), state.defaultProviderId());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ModelDirectory load() {
        var state = state();
        var providers = jdbc.query("SELECT * FROM agent_model_provider ORDER BY id", (rs, row) ->
                new Provider(rs.getString("id"), rs.getString("adapter_code"), rs.getString("display_name"), rs.getBoolean("enabled")));
        var channels = jdbc.query("""
                SELECT c.*, s.namespace IS NOT NULL AS configured
                FROM agent_model_channel c LEFT JOIN system_config s
                  ON s.namespace=CONCAT('agent.ai.channel.', c.id) AND s.config_key='api_key' AND s.value_type='STRING'
                ORDER BY c.id
                """, (rs, row) -> new Channel(rs.getLong("id"), rs.getString("provider_id"), rs.getString("code"),
                rs.getString("name"), rs.getString("endpoint_ref"), rs.getString("base_url"), rs.getBoolean("enabled"),
                rs.getLong("connection_version"), rs.getBoolean("configured"), rs.getObject("legacy_source_version", Long.class)));
        var models = jdbc.query("SELECT * FROM agent_model ORDER BY id", (rs, row) ->
                new Model(rs.getLong("id"), rs.getString("provider_id"), rs.getString("model_key"),
                        rs.getString("display_name"), rs.getObject("preferred_channel_id", Long.class), rs.getBoolean("enabled")));
        var bindings = jdbc.query("SELECT * FROM agent_model_channel_binding ORDER BY channel_id, model_id", (rs, row) ->
                new Binding(rs.getLong("channel_id"), rs.getLong("model_id"), rs.getString("upstream_model_id"),
                        rs.getBoolean("enabled"), metadata(rs.getString("metadata")), rs.getString("verification"),
                        rs.getObject("verified_connection_version", Long.class), timestamp(rs, "verified_at")));
        var defaults = jdbc.query("SELECT * FROM agent_model_task_default ORDER BY provider_id, task_code", (rs, row) ->
                new TaskDefault(rs.getString("provider_id"), rs.getString("task_code"), rs.getLong("model_id")));
        var windows = jdbc.query("SELECT * FROM agent_upstream_context_window WHERE context_window_tokens IS NOT NULL",
                (rs, row) -> new UpstreamContextWindow(rs.getLong("channel_id"), rs.getString("upstream_model_id"),
                        rs.getInt("context_window_tokens")));
        return new ModelDirectory(state, List.copyOf(providers), List.copyOf(channels), List.copyOf(models),
                List.copyOf(bindings), List.copyOf(defaults), List.copyOf(windows));
    }

    Optional<Discovery> discovery(long channelId) {
        return jdbc.query("""
                SELECT d.*, p.adapter_code FROM agent_model_channel_discovery d
                JOIN agent_model_channel c ON c.id=d.channel_id
                JOIN agent_model_provider p ON p.id=c.provider_id
                WHERE d.channel_id=?
                """, (rs, row) -> {
                    String adapter = rs.getString("adapter_code");
                    var models = discoveredModels(rs.getString("models")).stream()
                            .map(model -> model.withContextFallback(adapter)).toList();
                    return new Discovery(rs.getLong("connection_version"), models, timestamp(rs, "last_success_at"),
                            timestamp(rs, "last_attempt_at"), rs.getString("last_error"));
                }, channelId).stream().findFirst();
    }

    void insertChannel(String provider, String code, String name, String endpoint, String baseUrl,
                       boolean enabled, Long legacyVersion) {
        jdbc.update("""
                INSERT INTO agent_model_channel (provider_id, code, name, endpoint_ref, base_url, enabled, legacy_source_version)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, provider, code, name, endpoint, baseUrl, enabled, legacyVersion);
    }

    void updateChannel(Channel channel, String name, String endpoint, String baseUrl, boolean enabled, long connectionVersion) {
        jdbc.update("""
                UPDATE agent_model_channel SET name=?, endpoint_ref=?, base_url=?, enabled=?, version=version+1, connection_version=?
                WHERE id=?
                """, name, endpoint, baseUrl, enabled, connectionVersion, channel.id());
    }

    void setChannelEnabled(long id, boolean enabled) {
        jdbc.update("UPDATE agent_model_channel SET enabled=?, version=version+1 WHERE id=?", enabled, id);
    }

    void setProviderEnabled(String providerId, boolean enabled) {
        jdbc.update("UPDATE agent_model_provider SET enabled=?, version=version+1 WHERE id=?", enabled, providerId);
    }

    long insertModel(String provider, String key, String label, Long channel, boolean enabled) {
        jdbc.update("""
                INSERT INTO agent_model (provider_id, model_key, display_name, preferred_channel_id, enabled)
                VALUES (?, ?, ?, ?, ?)
                """, provider, key, label, channel, enabled);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_model WHERE provider_id=? AND model_key=?", Long.class, provider, key));
    }

    void updateModel(long id, String label, Long channel, boolean enabled) {
        jdbc.update("""
                UPDATE agent_model SET display_name=?, preferred_channel_id=?, enabled=?, version=version+1 WHERE id=?
                """, label, channel, enabled, id);
    }

    void saveUpstreamContextWindow(long channelId, String upstreamId, Integer tokens) {
        jdbc.update("""
                INSERT INTO agent_upstream_context_window (channel_id, upstream_model_id, context_window_tokens)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE context_window_tokens=VALUES(context_window_tokens)
                """, channelId, upstreamId, tokens);
    }

    void saveBinding(Binding binding) {
        jdbc.update("""
                INSERT INTO agent_model_channel_binding
                    (channel_id, model_id, upstream_model_id, enabled, metadata, verification,
                     verified_connection_version, verified_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE upstream_model_id=VALUES(upstream_model_id), enabled=VALUES(enabled),
                    metadata=VALUES(metadata), verification=VALUES(verification),
                    verified_connection_version=VALUES(verified_connection_version), verified_at=VALUES(verified_at)
                """, binding.channelId(), binding.modelId(), binding.upstreamModelId(), binding.enabled(),
                serialize(binding.metadata()), binding.verification(), binding.verifiedConnectionVersion(),
                binding.verifiedAt() == null ? null : java.sql.Timestamp.from(binding.verifiedAt()));
    }

    void saveDefault(String provider, String task, long modelId) {
        jdbc.update("""
                INSERT INTO agent_model_task_default (provider_id, task_code, model_id) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE model_id=VALUES(model_id)
                """, provider, task, modelId);
    }

    void clearDefault(String provider, String task) {
        jdbc.update("DELETE FROM agent_model_task_default WHERE provider_id=? AND task_code=?", provider, task);
    }

    void saveDiscovery(long channelId, Discovery discovery) {
        jdbc.update("""
                INSERT INTO agent_model_channel_discovery
                    (channel_id, connection_version, models, last_success_at, last_attempt_at, last_error)
                VALUES (?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE connection_version=VALUES(connection_version), models=VALUES(models),
                    last_success_at=VALUES(last_success_at), last_attempt_at=VALUES(last_attempt_at), last_error=VALUES(last_error)
                """, channelId, discovery.connectionVersion(), serialize(discovery.models()),
                discovery.lastSuccessAt() == null ? null : java.sql.Timestamp.from(discovery.lastSuccessAt()),
                java.sql.Timestamp.from(discovery.lastAttemptAt()), discovery.lastError());
    }

    private ModelCatalogService.Model metadata(String value) {
        return value == null ? null : deserialize(value, new TypeReference<>() {});
    }

    private List<ModelCatalogService.Model> discoveredModels(String value) {
        return value == null ? List.of() : deserialize(value, new TypeReference<>() {});
    }

    private <T> T deserialize(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("模型目录元数据格式无效");
        }
    }

    private String serialize(Object value) {
        if (value == null) return null;
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("无法保存模型目录元数据");
        }
    }

    private static Instant timestamp(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
