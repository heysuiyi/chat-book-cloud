-- 在已有 Agent 数据库执行。新库由 create.sql 初始化。
CREATE TABLE IF NOT EXISTS agent_first_draft_section (
    session_id       INT NOT NULL,
    plan_version     INT NOT NULL,
    rule_version     VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    section_position INT NOT NULL,
    section_title    TEXT NOT NULL,
    section_summary  TEXT NULL,
    markdown         LONGTEXT NOT NULL,
    PRIMARY KEY (session_id, plan_version, rule_version, section_position)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '按节首稿的已完成产物';
