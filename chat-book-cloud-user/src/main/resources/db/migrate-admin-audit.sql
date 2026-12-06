-- Run against the User service database before deploying the unified audit.
-- Keep the original account events and classify them as successful changes.
SET @audit_columns = (
    SELECT GROUP_CONCAT(CONCAT('ADD COLUMN ', expected.definition) ORDER BY expected.position SEPARATOR ', ')
    FROM (
        SELECT 1 AS position, 'target_key' AS name, 'target_key VARCHAR(128) NULL' AS definition
        UNION ALL SELECT 2, 'result', 'result VARCHAR(16) NOT NULL DEFAULT ''SUCCESS'''
        UNION ALL SELECT 3, 'result_code', 'result_code INT NULL'
        UNION ALL SELECT 4, 'audit_request_id', 'audit_request_id CHAR(36) NULL'
        UNION ALL SELECT 5, 'audit_position', 'audit_position INT NOT NULL DEFAULT 0'
    ) expected
    WHERE NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'admin_operation_log'
          AND column_name = expected.name
    )
);
SET @audit_ddl = IF(@audit_columns IS NULL, 'SELECT 1', CONCAT('ALTER TABLE admin_operation_log ', @audit_columns));
PREPARE migrate_audit FROM @audit_ddl;
EXECUTE migrate_audit;
DEALLOCATE PREPARE migrate_audit;

SET @audit_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'admin_operation_log'
      AND index_name = 'uk_admin_operation_request'), 'SELECT 1',
    'ALTER TABLE admin_operation_log ADD UNIQUE KEY uk_admin_operation_request (audit_request_id, audit_position)');
PREPARE migrate_audit FROM @audit_ddl;
EXECUTE migrate_audit;
DEALLOCATE PREPARE migrate_audit;

SET @audit_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'admin_operation_log'
      AND index_name = 'idx_admin_operation_log_result_time'), 'SELECT 1',
    'ALTER TABLE admin_operation_log ADD KEY idx_admin_operation_log_result_time (result, create_time, id)');
PREPARE migrate_audit FROM @audit_ddl;
EXECUTE migrate_audit;
DEALLOCATE PREPARE migrate_audit;
