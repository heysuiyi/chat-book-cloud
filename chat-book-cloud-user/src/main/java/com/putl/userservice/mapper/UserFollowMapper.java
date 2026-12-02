package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.putl.userservice.mapper.entity.UserFollowDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserFollowMapper extends BaseMapper<UserFollowDO> {
    @Select("SELECT * FROM user_follow WHERE user_id = #{userId} AND follow_id = #{followId}")
    UserFollowDO findIncludingDeleted(@Param("userId") Integer userId, @Param("followId") Integer followId);

    @Update("""
            UPDATE user_follow
            SET deleted = 0, status = #{status}, create_time = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
            WHERE id = #{id}
            """)
    void restore(@Param("id") Integer id, @Param("status") int status);
}
