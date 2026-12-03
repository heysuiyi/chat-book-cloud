-- 已部署的文章库执行一次。新库使用更新后的 create.sql。
CREATE TABLE IF NOT EXISTS article_draft_repair_run
(
    id                   bigint AUTO_INCREMENT PRIMARY KEY,
    draft_id             int NOT NULL,
    base_version_no      int NOT NULL,
    operation_id         char(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_json           longtext NOT NULL,
    result_json          longtext NULL,
    candidate_version_no int NULL,
    UNIQUE KEY uk_draft_repair_operation (draft_id, operation_id)
) ENGINE = InnoDB COMMENT '定点修复运行快照和已提交结果';
