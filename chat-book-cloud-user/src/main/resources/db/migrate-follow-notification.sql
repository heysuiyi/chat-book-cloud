-- Run in the user service database before deploying the updated user service.
create table if not exists user_follow_notification
(
    id          bigint auto_increment primary key,
    sender_id   int                                not null,
    receiver_id int                                not null,
    mutual      tinyint                            not null,
    create_time datetime default CURRENT_TIMESTAMP not null,
    key idx_follow_notification_receiver (receiver_id, create_time, id)
) engine = InnoDB default charset = utf8mb4;
