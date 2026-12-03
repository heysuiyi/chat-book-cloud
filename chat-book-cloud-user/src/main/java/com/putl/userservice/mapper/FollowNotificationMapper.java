package com.putl.userservice.mapper;

import com.putl.userservice.controller.vo.FollowNotification;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface FollowNotificationMapper {
    @Insert("""
            INSERT INTO user_follow_notification (sender_id, receiver_id, mutual)
            VALUES (#{senderId}, #{receiverId}, #{mutual})
            """)
    int insert(@Param("senderId") Integer senderId, @Param("receiverId") Integer receiverId,
               @Param("mutual") boolean mutual);

    @Select("""
            SELECT n.id, n.sender_id AS senderId, p.username AS senderName,
                   CASE WHEN n.mutual = 1 THEN 'MUTUAL_FOLLOW' ELSE 'FOLLOW' END AS actionType,
                   n.create_time AS createTime
            FROM user_follow_notification n
            LEFT JOIN user_info p ON p.user_id = n.sender_id
            WHERE n.receiver_id = #{receiverId}
            ORDER BY n.create_time DESC, n.id DESC
            LIMIT 50
            """)
    List<FollowNotification> findRecent(@Param("receiverId") Integer receiverId);
}
