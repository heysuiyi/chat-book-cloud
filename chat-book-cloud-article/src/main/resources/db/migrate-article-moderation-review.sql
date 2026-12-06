SET @article_moderation_review_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article_moderation' AND column_name = 'review_request'),
    'SELECT 1',
    'ALTER TABLE article_moderation
        ADD COLUMN review_request VARCHAR(500) NULL,
        ADD COLUMN review_requested_at DATETIME NULL,
        ADD COLUMN review_approved BOOLEAN NULL,
        ADD COLUMN review_reason VARCHAR(500) NULL,
        ADD COLUMN reviewer_id INT NULL,
        ADD COLUMN reviewed_at DATETIME NULL,
        ADD KEY idx_moderation_author_review (author_id, reviewed_at, id)'
);
PREPARE article_moderation_review_migration FROM @article_moderation_review_ddl;
EXECUTE article_moderation_review_migration;
DEALLOCATE PREPARE article_moderation_review_migration;
