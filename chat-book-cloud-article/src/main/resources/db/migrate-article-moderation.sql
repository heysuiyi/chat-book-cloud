SET @article_moderation_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article' AND column_name = 'moderation_id'),
    'SELECT 1',
    'ALTER TABLE article ADD COLUMN moderation_id INT NULL'
);
PREPARE article_moderation_migration FROM @article_moderation_ddl;
EXECUTE article_moderation_migration;
DEALLOCATE PREPARE article_moderation_migration;

CREATE TABLE IF NOT EXISTS article_moderation (
    id                 INT AUTO_INCREMENT PRIMARY KEY,
    article_id         INT NOT NULL,
    author_id          INT NOT NULL,
    article_title      VARCHAR(48) NOT NULL,
    article_updated_at DATETIME NOT NULL,
    reason             VARCHAR(500) NOT NULL,
    operator_id        INT NOT NULL,
    create_time        DATETIME NOT NULL,
    restored_by        INT NULL,
    restored_at        DATETIME NULL,
    KEY idx_moderation_author_time (author_id, create_time, id),
    KEY idx_moderation_author_restore (author_id, restored_at, id),
    KEY idx_moderation_article (article_id, id)
);
