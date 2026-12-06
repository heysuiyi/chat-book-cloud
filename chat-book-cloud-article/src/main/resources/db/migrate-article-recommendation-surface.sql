SET @recommendation_surface_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article_home_recommendation_item'
              AND column_name = 'surface'),
    'SELECT 1',
    'ALTER TABLE article_home_recommendation_item
        ADD COLUMN surface VARCHAR(20) NOT NULL DEFAULT ''HOME'',
        ADD COLUMN source_article_id INT NULL,
        ADD COLUMN explanation VARCHAR(20) NOT NULL DEFAULT ''NONE'',
        DROP INDEX idx_home_recommendation_article_returned,
        ADD INDEX idx_home_recommendation_article_returned (article_id, surface, returned_at),
        ADD INDEX idx_recommendation_surface_returned (surface, returned_at)'
);
PREPARE recommendation_surface_migration FROM @recommendation_surface_ddl;
EXECUTE recommendation_surface_migration;
DEALLOCATE PREPARE recommendation_surface_migration;
