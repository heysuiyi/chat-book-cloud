-- 已部署的文章库先执行此迁移。新库使用更新后的 create.sql。
CREATE TABLE IF NOT EXISTS article_draft_review
(
    id          bigint AUTO_INCREMENT PRIMARY KEY,
    draft_id    int NOT NULL,
    version_no  int NOT NULL,
    review_id   char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_json  longtext NOT NULL,
    report_json longtext NOT NULL,
    UNIQUE KEY uk_draft_review_version (draft_id, version_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '草稿版本当前登记的独立审稿依据';

CREATE TABLE IF NOT EXISTS article_draft_review_approval
(
    draft_id    int NOT NULL,
    version_no  int NOT NULL,
    approval_id char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_id   char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (draft_id, version_no, approval_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '关联审批和已提交的审稿归档';
