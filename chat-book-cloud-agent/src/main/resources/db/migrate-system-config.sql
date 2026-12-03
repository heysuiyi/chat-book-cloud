CREATE TABLE IF NOT EXISTS system_config (
    namespace VARCHAR(80) NOT NULL,
    config_key VARCHAR(80) NOT NULL,
    value_type VARCHAR(16) NOT NULL,
    encrypted_value BLOB NOT NULL,
    nonce BINARY(12) NOT NULL,
    key_id VARCHAR(64) NOT NULL,
    crypto_version INT NOT NULL,
    version BIGINT NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (namespace, config_key)
);

CREATE TABLE IF NOT EXISTS system_config_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    namespace VARCHAR(80) NOT NULL,
    config_key VARCHAR(80) NOT NULL,
    version BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    updated_by VARCHAR(64) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_system_config_audit_version (namespace, config_key, version)
);
