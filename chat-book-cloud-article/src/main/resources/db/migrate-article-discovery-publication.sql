-- Apply after migrate-article-first-publication.sql.
-- MySQL may evaluate the indexed expression before applying the dynamic create_time default.
SET @article_discovery_publication_definition = 'discovery_published_at DATETIME GENERATED ALWAYS AS (
    CASE WHEN YEAR(COALESCE(first_published_at, create_time)) > 0
         THEN COALESCE(first_published_at, create_time) END
) VIRTUAL';
SET @article_discovery_publication_ddl = CASE
    WHEN NOT EXISTS (SELECT 1 FROM information_schema.columns
                     WHERE table_schema = DATABASE() AND table_name = 'article'
                       AND column_name = 'discovery_published_at')
        THEN CONCAT('ALTER TABLE article ADD COLUMN ', @article_discovery_publication_definition)
    WHEN EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'article'
                   AND column_name = 'discovery_published_at' AND LOWER(generation_expression) NOT LIKE '%year(%')
        THEN CONCAT('ALTER TABLE article MODIFY COLUMN ', @article_discovery_publication_definition)
    ELSE 'SELECT 1'
END;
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
