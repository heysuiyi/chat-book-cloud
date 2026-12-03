-- Apply once to an existing article database initialized with the original indexes.
-- Fresh databases receive these indexes via create.sql.
ALTER TABLE article
    ADD INDEX idx_article_status_time (status, create_time, id),
    ADD INDEX idx_article_category_status_time (category, status, create_time, id),
    ADD INDEX idx_article_content_type_status_time (content_type, status, create_time, id),
    ADD INDEX idx_article_user_status_time (user_id, status, create_time, id);

ALTER TABLE system_tag
    ADD INDEX idx_system_tag_name_status (name, status);

-- Add the replacement indexes first so the foreign keys always have a supporting index.
ALTER TABLE article_author_tag_rel
    ADD INDEX idx_article_author_tag_rel_tag_article (author_tag_id, article_id);
ALTER TABLE article_author_tag_rel DROP INDEX idx_article_author_tag_rel_tag_id;

ALTER TABLE article_system_tag_rel
    ADD INDEX idx_article_system_tag_rel_tag_article (system_tag_id, article_id);
ALTER TABLE article_system_tag_rel DROP INDEX idx_article_system_tag_rel_tag_id;
