CREATE TABLE IF NOT EXISTS article_reader_topic_follow
(
    user_id       INT      NOT NULL,
    system_tag_id INT      NOT NULL,
    create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, system_tag_id),
    KEY idx_reader_topic_follow_tag (system_tag_id),
    CONSTRAINT fk_reader_topic_follow_tag FOREIGN KEY (system_tag_id) REFERENCES system_tag(id) ON DELETE CASCADE
) COMMENT '读者主动关注的系统主题';
