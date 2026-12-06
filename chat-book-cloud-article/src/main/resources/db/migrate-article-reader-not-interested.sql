CREATE TABLE IF NOT EXISTS article_reader_not_interested
(
    user_id     INT      NOT NULL,
    article_id  INT      NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, article_id),
    KEY idx_reader_not_interested_article (article_id),
    CONSTRAINT fk_reader_not_interested_article FOREIGN KEY (article_id) REFERENCES article(id) ON DELETE CASCADE
) COMMENT '读者的单篇文章不感兴趣反馈';
