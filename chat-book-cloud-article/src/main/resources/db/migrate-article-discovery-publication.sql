-- Apply after migrate-article-first-publication.sql.
SET @article_discovery_publication_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article'
              AND column_name = 'discovery_published_at'),
    'SELECT 1',
    'ALTER TABLE article ADD COLUMN discovery_published_at DATETIME
        GENERATED ALWAYS AS (COALESCE(first_published_at, create_time)) VIRTUAL'
);
PREPARE article_discovery_publication_migration FROM @article_discovery_publication_ddl;
EXECUTE article_discovery_publication_migration;
DEALLOCATE PREPARE article_discovery_publication_migration;

SET @article_discovery_index_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = 'article'
              AND index_name = 'idx_article_discovery_publication'),
    'SELECT 1',
    'ALTER TABLE article ADD INDEX idx_article_discovery_publication
        (status, moderation_id, discovery_published_at, id)'
);
PREPARE article_discovery_index_migration FROM @article_discovery_index_ddl;
EXECUTE article_discovery_index_migration;
DEALLOCATE PREPARE article_discovery_index_migration;
