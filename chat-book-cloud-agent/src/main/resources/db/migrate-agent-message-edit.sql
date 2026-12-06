SET @agent_edit_sql = IF(
    (SELECT COUNT(*) FROM information_schema.columns
     WHERE table_schema = DATABASE() AND table_name = 'agent_message' AND column_name = 'archived_by') = 0,
    'ALTER TABLE agent_message ADD COLUMN archived_by VARCHAR(64) NULL',
    'SELECT 1'
);
PREPARE agent_edit_stmt FROM @agent_edit_sql;
EXECUTE agent_edit_stmt;
DEALLOCATE PREPARE agent_edit_stmt;

CREATE TABLE IF NOT EXISTS agent_conversation_turn (
    session_id INT NOT NULL,
    request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    edit_message_id INT NULL,
    active TINYINT NOT NULL,
    PRIMARY KEY (session_id, request_id),
    KEY idx_agent_turn_active (session_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
