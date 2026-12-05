-- Apply after the draft and article schema migrations, before deploying the services.
-- Legacy Agent drafts did not store the ID of any separately imported article.
ALTER TABLE article ADD COLUMN workspace_draft_id int NULL,
    ADD UNIQUE KEY uk_article_workspace_draft (workspace_draft_id);
ALTER TABLE article_info MODIFY COLUMN content longtext NOT NULL,
    ADD COLUMN content_format varchar(8) NOT NULL DEFAULT 'HTML';

START TRANSACTION;
INSERT INTO article (workspace_draft_id, user_id, title, abstract_text, article_type,
                     creation_statement, status, create_time, update_time)
SELECT d.id, d.user_id, LEFT(COALESCE(d.title, ''), 48), LEFT(COALESCE(d.summary, ''), 255),
       'ORIGINAL', 'AI_ASSISTED', 0, d.create_time, d.update_time
FROM article_draft d
WHERE d.status = 'DRAFT';
INSERT INTO article_info (article_id, user_id, title, content, content_format)
SELECT a.id, d.user_id, COALESCE(d.title, ''), COALESCE(d.content, ''), 'MARKDOWN'
FROM article a JOIN article_draft d ON d.id = a.workspace_draft_id;
COMMIT;
