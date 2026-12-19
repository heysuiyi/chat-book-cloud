-- MySQL 8，维护窗口内使用有两库权限的迁移账号执行。先完成文章工作稿迁移。
-- 已有两个 ID 的记录不换绑。未同时满足作者和版本链归属的记录保留，按末尾查询人工核查。
USE chat_book_agent;
SET @index_sql = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
        AND table_name = 'agent_session' AND index_name = 'idx_session_workspace'
), 'SELECT 1', 'ALTER TABLE agent_session ADD KEY idx_session_workspace (user_id, target_article_id, update_time, id)');
PREPARE create_workspace_index FROM @index_sql;
EXECUTE create_workspace_index;
DEALLOCATE PREPARE create_workspace_index;

START TRANSACTION;
UPDATE agent_session s
JOIN chat_book_article.article_draft d ON d.id = s.target_draft_id AND d.user_id = s.user_id
JOIN chat_book_article.article a ON a.workspace_draft_id = d.id AND a.user_id = s.user_id
SET s.target_article_id = a.id, s.notebook_mode = 'WRITING', s.update_time = s.update_time
WHERE s.target_article_id IS NULL AND s.status <> 'DELETED';

UPDATE agent_session s
JOIN chat_book_article.article a ON a.id = s.target_article_id AND a.user_id = s.user_id
JOIN chat_book_article.article_draft d ON d.id = a.workspace_draft_id AND d.user_id = s.user_id
SET s.target_draft_id = d.id, s.notebook_mode = 'WRITING', s.update_time = s.update_time
WHERE s.target_draft_id IS NULL AND s.status <> 'DELETED' AND a.moderation_id IS NULL AND a.status IN (0,1,2,3);
COMMIT;

SELECT s.id, s.user_id, s.target_article_id, s.target_draft_id
FROM agent_session s
LEFT JOIN chat_book_article.article a ON a.id = s.target_article_id AND a.user_id = s.user_id
LEFT JOIN chat_book_article.article_draft d ON d.id = a.workspace_draft_id
    AND d.id = s.target_draft_id AND d.user_id = s.user_id
WHERE s.status <> 'DELETED' AND (s.target_article_id IS NOT NULL OR s.target_draft_id IS NOT NULL)
    AND d.id IS NULL;
