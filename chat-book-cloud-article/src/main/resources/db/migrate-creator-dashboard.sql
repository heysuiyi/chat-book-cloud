-- Apply once to existing article databases before deploying the dashboard.
-- New databases already include the index in create.sql.
ALTER TABLE article ADD INDEX idx_article_user_status_id (user_id, status, id);
