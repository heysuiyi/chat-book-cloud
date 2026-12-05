CREATE TABLE IF NOT EXISTS agent_model_provider (
    id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    adapter_code VARCHAR(32) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(120) NOT NULL,
    endpoint_ref VARCHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    connection_version BIGINT NOT NULL DEFAULT 1,
    legacy_source_version BIGINT NULL,
    UNIQUE KEY uk_agent_channel_code (provider_id, code),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    model_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    preferred_channel_id BIGINT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    UNIQUE KEY uk_agent_model_key (provider_id, model_key),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id),
    FOREIGN KEY (preferred_channel_id) REFERENCES agent_model_channel(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel_binding (
    channel_id BIGINT NOT NULL,
    model_id BIGINT NOT NULL,
    upstream_model_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    metadata JSON NULL,
    verification VARCHAR(16) NULL,
    verified_connection_version BIGINT NULL,
    verified_at TIMESTAMP(6) NULL,
    PRIMARY KEY (channel_id, model_id),
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id),
    FOREIGN KEY (model_id) REFERENCES agent_model(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_channel_discovery (
    channel_id BIGINT PRIMARY KEY,
    connection_version BIGINT NOT NULL,
    models JSON NULL,
    last_success_at TIMESTAMP(6) NULL,
    last_attempt_at TIMESTAMP(6) NOT NULL,
    last_error VARCHAR(255) NULL,
    FOREIGN KEY (channel_id) REFERENCES agent_model_channel(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_task_default (
    provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    task_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    model_id BIGINT NOT NULL,
    PRIMARY KEY (provider_id, task_code),
    FOREIGN KEY (provider_id) REFERENCES agent_model_provider(id),
    FOREIGN KEY (model_id) REFERENCES agent_model(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_model_config_state (
    id TINYINT PRIMARY KEY,
    default_provider_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    managed BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (default_provider_id) REFERENCES agent_model_provider(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO agent_model_provider (id, adapter_code, display_name) VALUES
    ('minimax', 'minimax', 'MiniMax'), ('deepseek', 'deepseek', 'DeepSeek'),
    ('openai', 'openai', 'OpenAI'), ('anthropic', 'anthropic', 'Anthropic'), ('gemini', 'gemini', 'Gemini');
INSERT IGNORE INTO agent_model_config_state (id) VALUES (1);
