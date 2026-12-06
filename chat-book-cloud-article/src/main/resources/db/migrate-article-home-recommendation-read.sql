SET @qualified_read_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article_home_recommendation_item'
              AND column_name = 'qualified_read_at'),
    'SELECT 1',
    'ALTER TABLE article_home_recommendation_item ADD COLUMN qualified_read_at DATETIME(3) NULL'
);
PREPARE qualified_read_migration FROM @qualified_read_ddl;
EXECUTE qualified_read_migration;
DEALLOCATE PREPARE qualified_read_migration;
