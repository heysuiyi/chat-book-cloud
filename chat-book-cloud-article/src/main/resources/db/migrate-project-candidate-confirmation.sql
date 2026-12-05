-- 旧库先执行迁移，再部署 Agent 和 Article。新库已包含此字段。
SET @project_confirmation_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_draft_version' AND COLUMN_NAME = 'confirmation_id'),
    'SELECT 1',
    'ALTER TABLE article_draft_version
          ADD COLUMN confirmation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
          ADD UNIQUE KEY uk_draft_version_confirmation (draft_id, confirmation_id)'
);
PREPARE project_confirmation_migration FROM @project_confirmation_ddl;
EXECUTE project_confirmation_migration;
DEALLOCATE PREPARE project_confirmation_migration;
