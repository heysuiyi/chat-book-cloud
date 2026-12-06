-- Apply after migrate-article-recommendation-surface.sql. Earlier batches have no recorded candidate source.
SET @article_home_candidate_source_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article_home_recommendation_item'
              AND column_name = 'candidate_source'),
    'SELECT 1',
    'ALTER TABLE article_home_recommendation_item ADD COLUMN candidate_source VARCHAR(20) NULL'
);
PREPARE article_home_candidate_source_migration FROM @article_home_candidate_source_ddl;
EXECUTE article_home_candidate_source_migration;
DEALLOCATE PREPARE article_home_candidate_source_migration;
