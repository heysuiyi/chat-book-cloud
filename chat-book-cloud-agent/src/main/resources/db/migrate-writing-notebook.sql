-- 已部署的 Agent 库执行一次。新库直接使用更新后的 create.sql。
ALTER TABLE agent_session
    ADD COLUMN notebook_mode varchar(16) NOT NULL DEFAULT 'CHAT' COMMENT 'CHAT/WRITING',
    ADD COLUMN plan_version int NOT NULL DEFAULT 0 COMMENT '计划书版本，0 表示暂无计划',
    ADD COLUMN writing_plan longtext NULL COMMENT '当前计划书 JSON，写作状态下冻结';

UPDATE agent_session SET notebook_mode = 'WRITING' WHERE target_draft_id IS NOT NULL;
