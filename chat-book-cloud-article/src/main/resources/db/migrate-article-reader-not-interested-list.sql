-- Apply after migrate-article-reader-not-interested.sql.
SET @article_not_interested_list_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = 'article_reader_not_interested'
              AND index_name = 'idx_reader_not_interested_time'),
    'SELECT 1',
    'ALTER TABLE article_reader_not_interested ADD INDEX idx_reader_not_interested_time (user_id, create_time, article_id)'
);
PREPARE article_not_interested_list_migration FROM @article_not_interested_list_ddl;
EXECUTE article_not_interested_list_migration;
DEALLOCATE PREPARE article_not_interested_list_migration;
