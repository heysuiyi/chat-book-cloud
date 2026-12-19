-- 可选离线回填。使用支持 DELIMITER 的 MySQL 8 客户端，在文章库中执行。
-- 前置条件：已升级工作稿身份、版本、治理表结构，相关表均为 InnoDB，运行账号可创建和执行存储过程。
-- 备份后暂停文章与工作稿写入。请在关联历史会话之前执行。整批使用同一个事务。
-- 以 article 为准保留文章状态、作者、标题、摘要、正文格式及时间。仅建立编辑历史，不猜测来源会话。
-- 已关联、已删除、治理下架、正文缺失、归属不一致或格式未知的文章均跳过。
DELIMITER $$
DROP PROCEDURE IF EXISTS cb_backfill_legacy_article_workspaces_v1$$
CREATE PROCEDURE cb_backfill_legacy_article_workspaces_v1()
SQL SECURITY INVOKER
BEGIN
    DECLARE finished BOOLEAN DEFAULT FALSE;
    DECLARE article_key INT;
    DECLARE draft_key INT;
    DECLARE migrated BIGINT DEFAULT 0;
    DECLARE candidates CURSOR FOR
        SELECT a.id
        FROM article a
        JOIN article_info i ON i.article_id = a.id AND i.user_id = a.user_id
        WHERE a.workspace_draft_id IS NULL AND a.user_id > 0
          AND a.status IN (0, 1, 2, 3) AND a.moderation_id IS NULL
          AND i.content IS NOT NULL AND i.content_format IN ('HTML', 'MARKDOWN')
        ORDER BY a.id;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET finished = TRUE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    OPEN candidates;
    backfill: LOOP
        FETCH candidates INTO article_key;
        IF finished THEN
            LEAVE backfill;
        END IF;

        -- 与 createEditorHistory 相同，HTML 和 Markdown 原样保存，不把文章 ID 用作草稿 ID。
        INSERT INTO article_draft (user_id, title, summary, content, current_version_no, status)
        SELECT a.user_id, a.title, a.abstract_text, i.content, 1, 'DRAFT'
        FROM article a
        JOIN article_info i ON i.article_id = a.id AND i.user_id = a.user_id
        WHERE a.id = article_key AND a.workspace_draft_id IS NULL;
        IF ROW_COUNT() <> 1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Legacy article changed during workspace migration';
        END IF;
        SET draft_key = LAST_INSERT_ID();
        IF EXISTS (SELECT 1 FROM article_draft_version WHERE draft_id = draft_key) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unexpected historical versions for new workspace draft';
        END IF;

        INSERT INTO article_draft_version (draft_id, version_no, source_type, title, summary, content, adopted)
        SELECT id, 1, 'USER_EDIT', title, summary, content, 1
        FROM article_draft WHERE id = draft_key;
        IF ROW_COUNT() <> 1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Could not initialize workspace history';
        END IF;

        UPDATE article
        SET workspace_draft_id = draft_key, update_time = update_time
        WHERE id = article_key AND workspace_draft_id IS NULL;
        IF ROW_COUNT() <> 1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Could not link legacy article to its workspace draft';
        END IF;
        SET migrated = migrated + 1;
    END LOOP;
    CLOSE candidates;
    COMMIT;
    SELECT migrated AS initialized_workspaces;
END$$
CALL cb_backfill_legacy_article_workspaces_v1()$$
DROP PROCEDURE cb_backfill_legacy_article_workspaces_v1$$
DELIMITER ;
