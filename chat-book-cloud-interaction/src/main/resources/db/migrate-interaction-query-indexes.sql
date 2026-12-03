-- Run once on an existing chat_book_interaction database created with the old indexes.
ALTER TABLE review
    ADD INDEX idx_review_article_time (text_id, create_time, id),
    ADD INDEX idx_review_user_time (user_id, create_time, id),
    ADD INDEX idx_review_status_time (status, create_time, id),
    ADD INDEX idx_review_time (create_time, id),
    DROP INDEX idx_text_id,
    DROP INDEX idx_user_id,
    DROP INDEX idx_review_status;

ALTER TABLE user_foot
    ADD INDEX idx_foot_author_type (document_user_id, document_type),
    ADD INDEX idx_foot_document_type (document_id, document_type),
    ADD INDEX idx_foot_user_history (user_id, document_type, read_stat, update_time, create_time, id),
    ADD INDEX idx_foot_user_collection (user_id, document_type, collection_stat, document_id),
    DROP INDEX idx_document_user,
    DROP INDEX idx_document_id;
