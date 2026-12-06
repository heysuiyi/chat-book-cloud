package com.putl.interactionservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.interactionservice.controller.vo.NotificationVO;
import com.putl.interactionservice.entity.UserFootDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface UserFootMapper extends BaseMapper<UserFootDO> {

    // Read the author's feet once and expand each row against the four actions.
    @Select("""
        SELECT /*+ NO_BNL(a) */ f.id,
               f.user_id AS senderId,
               a.action_type AS actionType,
               f.document_id AS articleId,
               COALESCE(f.update_time, f.create_time) AS createTime
        FROM user_foot f
        STRAIGHT_JOIN (
            SELECT 1 AS priority, 'PRAISE' AS action_type
            UNION ALL SELECT 2, 'COLLECT'
            UNION ALL SELECT 3, 'COMMENT'
            UNION ALL SELECT 4, 'BROWSE'
        ) a
        WHERE f.document_user_id = #{userId}
          AND f.document_type = 1
          AND CASE a.priority
                  WHEN 1 THEN f.praise_stat
                  WHEN 2 THEN f.collection_stat
                  WHEN 3 THEN f.comment_stat
                  WHEN 4 THEN f.read_stat
              END = 1
        ORDER BY createTime DESC, a.priority, f.id
        """)
    List<NotificationVO> selectNotifications(@Param("userId") int userId);

    @Insert("""
        INSERT INTO user_foot (user_id, document_id, document_type, document_user_id)
        VALUES (#{userId}, #{articleId}, 1, #{authorId})
        ON DUPLICATE KEY UPDATE id = user_foot.id
        """)
    void insertMissingArticleFoot(@Param("articleId") Integer articleId, @Param("userId") Integer userId,
                                  @Param("authorId") Integer authorId);

    @Update("""
        UPDATE user_foot
        SET update_time = CASE WHEN read_stat = 1 THEN update_time ELSE CURRENT_TIMESTAMP END,
            read_stat = 1,
            last_read_time = GREATEST(COALESCE(last_read_time, CURRENT_TIMESTAMP(6)), CURRENT_TIMESTAMP(6))
        WHERE user_id = #{userId} AND document_id = #{articleId} AND document_type = 1
        """)
    void recordArticleRead(@Param("articleId") Integer articleId, @Param("userId") Integer userId);
}
