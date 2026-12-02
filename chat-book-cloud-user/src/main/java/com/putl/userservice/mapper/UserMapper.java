package com.putl.userservice.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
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
}
