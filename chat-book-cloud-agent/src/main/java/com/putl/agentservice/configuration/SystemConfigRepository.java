package com.putl.agentservice.configuration;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** 系统配置的 MySQL 权威存储，仓储只读取和写入密文。 */
@Repository
public class SystemConfigRepository {
    private final JdbcTemplate jdbc;

    public SystemConfigRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 读取主库当前提交的配置行。 */
    public Optional<Row> find(String namespace, String name) {
        List<Row> rows = jdbc.query("""
                SELECT version, value_type, encrypted_value, nonce, key_id, crypto_version, updated_by, updated_at
                FROM system_config WHERE namespace = ? AND config_key = ?
                """, (rs, i) -> new Row(rs.getLong("version"), rs.getString("value_type"),
                new ConfigEncryption.EncryptedValue(rs.getBytes("encrypted_value"), rs.getBytes("nonce"),
                        rs.getString("key_id"), rs.getInt("crypto_version")),
                rs.getString("updated_by"), rs.getTimestamp("updated_at").toInstant().toString()), namespace, name);
        return rows.stream().findFirst();
    }

    /** 比较基准版本后保存，0 表示首次创建。调用方在同一事务中写审计。 */
    public boolean save(String namespace, String name, long expected, Row row) {
        var value = row.encrypted();
        if (expected == 0) {
            return jdbc.update("""
                    INSERT INTO system_config (namespace, config_key, value_type, encrypted_value, nonce, key_id,
                        crypto_version, version, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, namespace, name, row.type(), value.ciphertext(), value.nonce(), value.keyId(),
                    value.cryptoVersion(), row.version(), row.updatedBy()) == 1;
        }
        return jdbc.update("""
                UPDATE system_config SET value_type = ?, encrypted_value = ?, nonce = ?, key_id = ?, crypto_version = ?,
                    version = ?, updated_by = ? WHERE namespace = ? AND config_key = ? AND version = ?
                """, row.type(), value.ciphertext(), value.nonce(), value.keyId(), value.cryptoVersion(),
                row.version(), row.updatedBy(), namespace, name, expected) == 1;
    }

    /** 审计流水仅接受操作元数据。 */
    public void audit(String namespace, String name, long version, String action, String actor) {
        jdbc.update("""
                INSERT INTO system_config_audit (namespace, config_key, version, action, updated_by)
                VALUES (?, ?, ?, ?, ?)
                """, namespace, name, version, action, actor);
    }

    public record Row(long version, String type, ConfigEncryption.EncryptedValue encrypted,
                      String updatedBy, String updatedAt) {}
}
