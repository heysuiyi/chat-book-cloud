SET NAMES utf8mb4;

create table user
(
    id          int auto_increment
        primary key,
    email       varchar(255) default ''                not null comment '邮箱',
    password    varchar(120) default ''                not null,
    status      tinyint      default 0                 not null comment '账号状态 0-正常 1-禁用',
    create_time datetime     default CURRENT_TIMESTAMP not null,
    update_time datetime     default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP,
    constraint user_pk_2
        unique (email, password),
    key idx_user_create_time (create_time, id),
    key idx_user_status_create_time (status, create_time, id),
    key idx_user_status_id (status, id)
)
    comment '用户表';

create table user_info
(
    id          int auto_increment comment '用户信息表id'
        primary key,
    user_id     int          default 0                                                                            not null comment '用户id',
    username    varchar(64)  default ''                                                                           not null comment '用户名',
    photo       varchar(255) default 'https://haowallpaper.com/link/common/file/getCroppingImg/15539078305452352' not null comment '用户头像、照片',
    -- UTF-8 bytes for 这个人很懒，什么也没写, independent of the SQL client's encoding.
    profile     varchar(255) default _utf8mb4 0xE8BF99E4B8AAE4BABAE5BE88E68792EFBC8CE4BB80E4B988E4B99FE6B2A1E58699 not null comment '个人简介',
    role        tinyint      default 0                                                                            not null comment '角色(0普通用户，1管理员)',
    create_time datetime     default (now())                                                                      not null comment '创建时间',
    update_time datetime     default (now())                                                                      not null comment '最后一次修改时间'
)
    comment '用户信息表' row_format = DYNAMIC default charset = utf8mb4;

create unique index uk_user_info_user_id
    on user_info (user_id);

create unique index uk_user_info_username
    on user_info (username);

create index idx_user_info_role_user
    on user_info (role, user_id);

create table admin_operation_log
(
    id            bigint auto_increment comment '主键ID'
        primary key,
    operator_id   int                                    null comment '操作人ID',
    operator_name varchar(64)  default ''                not null comment '操作人名称',
    action        varchar(64)  default ''                not null comment '操作类型',
    target_type   varchar(32)  default ''                not null comment '对象类型',
    target_id     int                                    null comment '对象ID',
    target_key    varchar(128)                           null,
    result        varchar(16) default 'SUCCESS'          not null,
    result_code   int                                    null,
    audit_request_id char(36)                            null,
    audit_position int default 0                         not null,
    detail        text                                   null comment '操作详情JSON',
    ip            varchar(64)  default ''                not null comment '操作人IP',
    create_time   datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    key idx_admin_operation_log_operator_id (operator_id),
    key idx_admin_operation_log_target (target_type, target_id),
    key idx_admin_operation_log_action (action),
    unique key uk_admin_operation_request (audit_request_id, audit_position),
    key idx_admin_operation_log_result_time (result, create_time, id),
    key idx_admin_operation_log_create_time (create_time)
)
    comment '管理员操作日志表' row_format = DYNAMIC;

create table user_follow
(
    id          int auto_increment
        primary key,
    user_id     int                                not null comment '关注者用户ID',
    follow_id   int                                not null comment '被关注者用户ID',
    status      int      default 0                 null comment '状态：0-关注 1-好友 2-拉黑',
    create_time datetime default CURRENT_TIMESTAMP null comment '关注时间',
    update_time datetime                           null,
    deleted     tinyint  default 0                 null comment '逻辑删除',
    constraint uk_follow
        unique (user_id, follow_id),
    key idx_user_follow_friends (user_id, deleted, status, id, follow_id)
)
    comment '用户关注关系表' charset = utf8mb4;

create index idx_follow_id
    on user_follow (follow_id);

create index idx_user_id
    on user_follow (user_id);

create table if not exists user_follow_notification
(
    id          bigint auto_increment primary key,
    sender_id   int                                not null,
    receiver_id int                                not null,
    mutual      tinyint                            not null,
    create_time datetime default CURRENT_TIMESTAMP not null,
    key idx_follow_notification_receiver (receiver_id, create_time, id)
) engine = InnoDB default charset = utf8mb4;
