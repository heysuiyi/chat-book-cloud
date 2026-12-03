package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.userservice.controller.vo.PublicUserProfile;
import com.putl.userservice.controller.vo.UserVO;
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

    record LockedUser(Integer id, Integer status) {
    }

    @Select("SELECT id, status FROM user WHERE id IN (#{firstId}, #{secondId}) ORDER BY id FOR UPDATE")
    List<LockedUser> lockUserPair(@Param("firstId") Integer firstId, @Param("secondId") Integer secondId);

    UserVO findUserView(@Param("id") int id);

    List<UserVO> findUserViews(@Param("ids") List<Integer> ids);

    IPage<UserVO> findUserPage(Page<UserVO> page, @Param("keyword") String keyword,
                              @Param("role") Integer role, @Param("status") Integer status);

    @Select("""
            SELECT u.id, u.email, u.password, u.create_time, u.update_time, u.status
            FROM user_info p JOIN user u ON u.id = p.user_id
            WHERE p.username = #{username}
            """)
    UserDO findAccountByUsername(@Param("username") String username);

    String PUBLIC_PROFILES = """
            SELECT u.id AS userId, COALESCE(p.username, CONCAT('user_', u.id)) AS username, p.photo, p.profile
            FROM user u LEFT JOIN user_info p ON p.user_id = u.id
            WHERE u.status = 0
            """;

    @Select(PUBLIC_PROFILES + " AND u.id = #{id}")
    PublicUserProfile findPublicProfile(@Param("id") Integer id);

    @Select("<script>" + PUBLIC_PROFILES + """
              AND (<if test="userId != null">u.id = #{userId} OR</if> LOCATE(#{keyword}, p.username) > 0)
            ORDER BY <if test="userId != null">(u.id = #{userId}) DESC,</if> u.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<PublicUserProfile> searchPublicProfiles(@Param("keyword") String keyword, @Param("userId") Integer userId,
                                                @Param("limit") int limit, @Param("offset") long offset);
}
