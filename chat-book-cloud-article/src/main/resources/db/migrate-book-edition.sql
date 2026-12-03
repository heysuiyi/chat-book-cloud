-- 已部署的文章库执行一次。新库使用更新后的 create.sql。
CREATE TABLE IF NOT EXISTS article_book_edition
(
    id            char(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    user_id       int NOT NULL,
    manifest_json longtext NOT NULL,
    markdown      longtext NOT NULL,
    create_time   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '已冻结的书稿清单和 Markdown 导出';
