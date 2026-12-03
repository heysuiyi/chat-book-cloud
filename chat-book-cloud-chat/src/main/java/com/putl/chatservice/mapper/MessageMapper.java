package com.putl.chatservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.chatservice.controller.vo.ConversationPreview;
import com.putl.chatservice.entity.MessageDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 消息 Mapper 接口
 */
@Mapper
public interface MessageMapper extends BaseMapper<MessageDO> {

    /**
     * 查询两个用户之间的历史消息
     */
    @Select("""
            <script>
            SELECT * FROM message
            WHERE ((sender_id = #{userId1} AND receiver_id = #{userId2})
                OR (sender_id = #{userId2} AND receiver_id = #{userId1}))
              AND is_deleted = 0
              <if test="beforeId != null">AND id &lt; #{beforeId}</if>
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<MessageDO> selectHistoryMessages(@Param("userId1") Integer userId1,
                                           @Param("userId2") Integer userId2,
                                           @Param("limit") Integer limit,
                                           @Param("offset") long offset,
                                           @Param("beforeId") Integer beforeId);

    @Select("""
            <script>
            SELECT user_id, content, sent_time, id AS message_id, unread_count
            FROM (
                SELECT user_id, content, sent_time, id,
                       SUM(is_unread) OVER (PARTITION BY user_id) AS unread_count,
                       ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY id DESC) AS message_rank
                FROM (
                    SELECT receiver_id AS user_id, content, sent_time, id, 0 AS is_unread
                    FROM message
                    WHERE is_deleted = 0 AND sender_id = #{userId} AND receiver_id IN
                    <foreach collection="targetIds" item="targetId" open="(" separator="," close=")">
                        #{targetId}
                    </foreach>
                    UNION ALL
                    SELECT sender_id AS user_id, content, sent_time, id, CASE WHEN status = 1 THEN 1 ELSE 0 END
                    FROM message
                    WHERE is_deleted = 0 AND receiver_id = #{userId} AND sender_id IN
                    <foreach collection="targetIds" item="targetId" open="(" separator="," close=")">
                        #{targetId}
                    </foreach>
                ) AS conversation_messages
            ) AS ranked
            WHERE message_rank = 1
            </script>
            """)
    List<ConversationPreview> selectConversationPreviews(@Param("userId") Integer userId,
                                                         @Param("targetIds") List<Integer> targetIds);

    /**
     * 统计用户未读消息数
     */
    @Select("SELECT COUNT(*) FROM message " +
            "WHERE receiver_id = #{userId} " +
            "AND status = 1 " +
            "AND is_deleted = 0")
    Integer countUnreadMessages(@Param("userId") Integer userId);

    /**
     * 标记消息为已读
     */
    @Update("""
            <script>
            UPDATE message SET status = 2, read_time = NOW()
            WHERE receiver_id = #{userId} AND sender_id = #{targetUserId} AND status = 1 AND is_deleted = 0
            <if test="throughId != null">AND id &lt;= #{throughId}</if>
            </script>
            """)
    void markMessagesAsRead(@Param("userId") Integer userId, @Param("targetUserId") Integer targetUserId,
                            @Param("throughId") Integer throughId);
}
