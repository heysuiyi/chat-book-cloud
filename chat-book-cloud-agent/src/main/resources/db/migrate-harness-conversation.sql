CREATE TABLE IF NOT EXISTS agent_harness_conversation (
    session_id INT NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL,
    snapshot LONGTEXT NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Harness 私有会话快照与审批恢复点';

SET @agent_writer_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE() AND table_name = 'agent_conversation_turn' AND column_name = 'writer_id') = 0,
    'ALTER TABLE agent_conversation_turn ADD COLUMN writer_id CHAR(36) CHARACTER SET ascii NULL, ADD COLUMN lease_until DATETIME NULL',
    'SELECT 1'
);
PREPARE agent_writer_stmt FROM @agent_writer_sql;
EXECUTE agent_writer_stmt;
DEALLOCATE PREPARE agent_writer_stmt;
