CREATE TABLE IF NOT EXISTS article_search_pending (
    article_id INT PRIMARY KEY,
    generation CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    queued_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_article_search_pending_age (queued_at, article_id)
) ENGINE=InnoDB;

CREATE TRIGGER IF NOT EXISTS article_search_insert AFTER INSERT ON article FOR EACH ROW
    INSERT INTO article_search_pending (article_id, generation) VALUES (NEW.id, UUID())
    ON DUPLICATE KEY UPDATE generation = UUID();

DELIMITER //
CREATE TRIGGER IF NOT EXISTS article_search_update AFTER UPDATE ON article FOR EACH ROW
BEGIN
    IF NOT (OLD.status <=> NEW.status AND OLD.moderation_id <=> NEW.moderation_id
            AND BINARY OLD.title <=> BINARY NEW.title
            AND BINARY OLD.abstract_text <=> BINARY NEW.abstract_text
            AND OLD.create_time <=> NEW.create_time) THEN
        INSERT INTO article_search_pending (article_id, generation) VALUES (NEW.id, UUID())
        ON DUPLICATE KEY UPDATE generation = UUID();
    END IF;
END//
CREATE TRIGGER IF NOT EXISTS article_search_content_update AFTER UPDATE ON article_info FOR EACH ROW
BEGIN
    IF NOT (BINARY OLD.content <=> BINARY NEW.content
            AND OLD.content_format <=> NEW.content_format) THEN
        INSERT INTO article_search_pending (article_id, generation) VALUES (NEW.article_id, UUID())
        ON DUPLICATE KEY UPDATE generation = UUID();
    END IF;
END//
DELIMITER ;

CREATE TRIGGER IF NOT EXISTS article_search_delete AFTER DELETE ON article FOR EACH ROW
    INSERT INTO article_search_pending (article_id, generation) VALUES (OLD.id, UUID())
    ON DUPLICATE KEY UPDATE generation = UUID();

CREATE TRIGGER IF NOT EXISTS article_search_content_insert AFTER INSERT ON article_info FOR EACH ROW
    INSERT INTO article_search_pending (article_id, generation) VALUES (NEW.article_id, UUID())
    ON DUPLICATE KEY UPDATE generation = UUID();

CREATE TRIGGER IF NOT EXISTS article_search_content_delete AFTER DELETE ON article_info FOR EACH ROW
    INSERT INTO article_search_pending (article_id, generation) VALUES (OLD.article_id, UUID())
    ON DUPLICATE KEY UPDATE generation = UUID();

-- Seed existing published articles. Running this again queues a rebuild.
INSERT INTO article_search_pending (article_id, generation)
SELECT id, UUID() FROM article WHERE status = 2 AND moderation_id IS NULL
ON DUPLICATE KEY UPDATE generation = UUID();
