-- 已部署的文章库执行一次。新库直接使用更新后的 create.sql。
ALTER TABLE article_draft_version
    ADD COLUMN base_version_no int NULL COMMENT '产生该候选内容时所使用的草稿版本';

-- 旧版优化候选号由当时的当前版本加一分配。首稿没有基准版本。
UPDATE article_draft_version
SET base_version_no = version_no - 1
WHERE source_type = 'OPTIMIZE' AND version_no > 1;
