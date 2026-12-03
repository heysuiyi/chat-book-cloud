package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.userservice.controller.vo.PublicUserProfile;
import com.putl.userservice.mapper.entity.UserDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * [User]表数据库访问层
 *
 * @author putl
 * @since 2024-12-29 17:36:33
 */
@Mapper()
public interface UserMapper extends BaseMapper<UserDO> {

    @Select("SELECT id FROM user WHERE id IN (#{firstId}, #{secondId}) ORDER BY id FOR UPDATE")
    List<Integer> lockUserPair(@Param("firstId") Integer firstId, @Param("secondId") Integer secondId);

    String PUBLIC_PROFILES = """
            SELECT u.id AS userId, COALESCE(p.username, CONCAT('user_', u.id)) AS username, p.photo, p.profile
            FROM user u LEFT JOIN user_info p ON p.user_id = u.id
            WHERE u.status = 0
            """;

    @Select(PUBLIC_PROFILES + " AND u.id = #{id}")
    PublicUserProfile findPublicProfile(@Param("id") Integer id);

    @Select(PUBLIC_PROFILES + """
              AND (u.id = #{userId,jdbcType=INTEGER} OR LOCATE(#{keyword}, p.username) > 0)
            ORDER BY (u.id <=> #{userId,jdbcType=INTEGER}) DESC, u.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<PublicUserProfile> searchPublicProfiles(@Param("keyword") String keyword, @Param("userId") Integer userId,
                                                @Param("limit") int limit, @Param("offset") long offset);
}
