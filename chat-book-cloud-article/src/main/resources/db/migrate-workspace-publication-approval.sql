CREATE TABLE IF NOT EXISTS article_publication_approval (
    article_id int NOT NULL,
    draft_id int NOT NULL,
    user_id int NOT NULL,
    version_no int NOT NULL,
    approval_id char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result_status varchar(32) NOT NULL,
    PRIMARY KEY (article_id, approval_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '工作台提交发布的审批回执';
