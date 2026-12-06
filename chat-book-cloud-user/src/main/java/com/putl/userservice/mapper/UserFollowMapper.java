package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.userservice.common.enums.FriendRelationEnum;
import com.putl.userservice.controller.vo.FollowCounts;
import com.putl.userservice.controller.vo.FollowPage;
import com.putl.userservice.controller.vo.FriendProfile;
import com.putl.userservice.mapper.entity.UserFollowDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface UserFollowMapper extends BaseMapper<UserFollowDO> {
    @Select("""
            SELECT (SELECT COUNT(*) FROM user_follow
                    WHERE follow_id = #{userId} AND deleted = 0 AND status IN (0, 1)) AS fansCount,
                   (SELECT COUNT(*) FROM user_follow
                    WHERE user_id = #{userId} AND deleted = 0 AND status IN (0, 1)) AS followCount
            """)
    FollowCounts findFollowCounts(@Param("userId") Integer userId);

    @Select("""
            <script>
            SELECT f.id AS relationId, u.id AS userId, p.username, p.photo, p.profile,
                   EXISTS(SELECT 1 FROM user_follow r WHERE r.user_id = #{userId}
                          AND r.follow_id = u.id AND r.deleted = 0 AND r.status IN (0, 1)) AS following
            FROM user_follow f
            <choose>
                <when test="fans">JOIN user u ON u.id = f.user_id</when>
                <otherwise>JOIN user u ON u.id = f.follow_id</otherwise>
            </choose>
            LEFT JOIN user_info p ON p.user_id = u.id
            WHERE f.deleted = 0 AND f.status IN (0, 1)
            <choose>
                <when test="fans">AND f.follow_id = #{userId}</when>
                <otherwise>AND f.user_id = #{userId}</otherwise>
            </choose>
            <if test="before != null">AND f.id &lt; #{before}</if>
            <if test="query != ''">AND (LOCATE(#{query}, p.username) &gt; 0 OR CAST(u.id AS CHAR) = #{query})</if>
            ORDER BY f.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<FollowPage.Item> findFollowPage(@Param("userId") Integer userId, @Param("fans") boolean fans,
                                        @Param("query") String query, @Param("before") Integer before,
                                        @Param("limit") int limit);

    @Select("SELECT * FROM user_follow WHERE user_id = #{userId} AND follow_id = #{followId}")
    UserFollowDO findIncludingDeleted(@Param("userId") Integer userId, @Param("followId") Integer followId);

    @Update("""
            UPDATE user_follow
            SET deleted = 0, status = #{status}, create_time = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
            WHERE id = #{id}
            """)
    void restore(@Param("id") Integer id, @Param("status") int status);

    @Select("""
            SELECT COALESCE(
                (SELECT CASE WHEN status = 1 THEN 'Friend' ELSE 'Follow' END
                 FROM user_follow WHERE user_id = #{userId} AND follow_id = #{targetId} AND deleted = 0),
                (SELECT 'Followed_By' FROM user_follow
                 WHERE user_id = #{targetId} AND follow_id = #{userId} AND deleted = 0 AND status IN (0, 1)),
                'Not_Friend')
            """)
    FriendRelationEnum findRelation(@Param("userId") Integer userId, @Param("targetId") Integer targetId);

    @Select("""
            SELECT follow_id FROM user_follow
            WHERE user_id = #{userId} AND deleted = 0 AND status = 1
            ORDER BY id
            """)
    List<Integer> findFriendIds(@Param("userId") Integer userId);

    @Select("""
            SELECT u.id AS userId, p.username, p.photo, p.profile
            FROM user_follow f
            JOIN user u ON u.id = f.follow_id
            JOIN user_info p ON p.user_id = u.id
            WHERE f.user_id = #{userId} AND f.deleted = 0 AND f.status = 1
            ORDER BY f.id
            """)
    List<FriendProfile> findFriendProfiles(@Param("userId") Integer userId);
}
