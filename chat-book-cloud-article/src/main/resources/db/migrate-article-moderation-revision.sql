CREATE TABLE IF NOT EXISTS article_moderation_revision (
    id                INT AUTO_INCREMENT PRIMARY KEY,
    moderation_id     INT NOT NULL,
    article_id        INT NOT NULL,
    author_id         INT NOT NULL,
    title             VARCHAR(48) NOT NULL,
    summary           VARCHAR(255) NOT NULL,
    content           LONGTEXT NOT NULL,
    content_format    VARCHAR(8) NOT NULL,
    submission_reason VARCHAR(500) NOT NULL,
    submitted_at      DATETIME NOT NULL,
    approved          BOOLEAN NULL,
    review_reason     VARCHAR(500) NULL,
    reviewer_id       INT NULL,
    reviewed_at       DATETIME NULL,
    KEY idx_moderation_revision_decision (moderation_id, id),
    KEY idx_moderation_revision_queue (reviewed_at, moderation_id),
    KEY idx_moderation_revision_author (author_id, reviewed_at, id)
);
