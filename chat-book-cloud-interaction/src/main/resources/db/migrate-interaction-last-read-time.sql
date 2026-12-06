-- Apply to an existing Interaction database before deploying the service.
SET @add_last_read_time = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user_foot' AND column_name = 'last_read_time'),
    'SELECT 1',
    'ALTER TABLE user_foot ADD COLUMN last_read_time DATETIME(6) NULL,
        ADD INDEX idx_foot_user_last_read (user_id, document_type, read_stat, last_read_time, id)'
);
PREPARE add_last_read_time FROM @add_last_read_time;
EXECUTE add_last_read_time;
DEALLOCATE PREPARE add_last_read_time;

-- The shared activity timestamp is the only available estimate for older reads.
UPDATE user_foot
SET last_read_time = COALESCE(update_time, create_time), update_time = update_time
WHERE document_type = 1 AND read_stat = 1 AND last_read_time IS NULL;
