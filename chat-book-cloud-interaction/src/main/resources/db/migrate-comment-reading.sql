CREATE TABLE IF NOT EXISTS review_reading_task
(
    comment_id     INT          NOT NULL PRIMARY KEY,
    article_id     INT          NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    lease_token    CHAR(36)     NULL,
    lease_until    DATETIME     NULL,
    reply_id       INT          NULL UNIQUE,
    source_version CHAR(64)     NULL,
    citations      JSON         NULL,
    INDEX idx_review_reading_queue (status, lease_until, comment_id),
    INDEX idx_review_reading_article (article_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
