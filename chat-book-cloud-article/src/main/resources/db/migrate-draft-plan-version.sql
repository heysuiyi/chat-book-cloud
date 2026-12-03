-- 已部署的文章库执行一次。新库直接使用更新后的 create.sql。
ALTER TABLE article_draft
    ADD COLUMN source_plan_version int NULL COMMENT '已确认的来源计划版本',
    ADD UNIQUE KEY uk_article_draft_source_plan (source_session_id, source_plan_version);
