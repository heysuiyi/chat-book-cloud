-- Apply once to an existing user database after user_follow has been created or migrated.
-- Fresh databases receive these indexes via create.sql.
ALTER TABLE user
    ADD INDEX idx_user_create_time (create_time, id),
    ADD INDEX idx_user_status_create_time (status, create_time, id),
    ADD INDEX idx_user_status_id (status, id);

ALTER TABLE user_info
    ADD INDEX idx_user_info_role_user (role, user_id);

ALTER TABLE user_follow
    ADD INDEX idx_user_follow_friends (user_id, deleted, status, id, follow_id);
