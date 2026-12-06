SET @article_first_publication_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'article'
              AND column_name = 'first_published_at'),
    'SELECT 1',
    'ALTER TABLE article ADD COLUMN first_published_at DATETIME NULL COMMENT ''首次公开时间'''
);
PREPARE article_first_publication_migration FROM @article_first_publication_ddl;
EXECUTE article_first_publication_migration;
DEALLOCATE PREPARE article_first_publication_migration;

-- Backfill from the earliest approval available. For known public works without approval history,
-- use creation as the legacy estimate instead of treating their next publication as a new work.
UPDATE article
LEFT JOIN (
    SELECT article_id, MIN(create_time) AS first_approved_at
    FROM article_review_log
    WHERE review_action = 'APPROVE'
    GROUP BY article_id
) approval ON approval.article_id = article.id
SET article.first_published_at = COALESCE(approval.first_approved_at, article.create_time)
WHERE article.first_published_at IS NULL
  AND (approval.first_approved_at IS NOT NULL OR article.status IN (2, 3));
