SET @agent_context_window_sql = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'agent_model' AND COLUMN_NAME = 'context_window_tokens'),
    'SELECT 1',
    'ALTER TABLE agent_model ADD COLUMN context_window_tokens INT NULL'
);
PREPARE agent_context_window_stmt FROM @agent_context_window_sql;
EXECUTE agent_context_window_stmt;
DEALLOCATE PREPARE agent_context_window_stmt;
