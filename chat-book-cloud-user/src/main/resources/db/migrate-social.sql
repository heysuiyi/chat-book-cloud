-- Run with writes to the old Social service paused.
CREATE TABLE IF NOT EXISTS chat_book_user.user_follow LIKE chat_book_social.user_follow;

START TRANSACTION;

INSERT INTO chat_book_user.user_follow (user_id, follow_id, status, create_time, update_time, deleted)
SELECT existing.user_id, existing.follow_id, existing.status, existing.create_time, existing.update_time, existing.deleted
FROM chat_book_social.user_follow AS existing
LEFT JOIN chat_book_user.user_follow AS migrated
    ON migrated.user_id = existing.user_id AND migrated.follow_id = existing.follow_id
WHERE migrated.id IS NULL;

COMMIT;
