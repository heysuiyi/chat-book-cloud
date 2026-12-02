package com.putl.userservice.service.login;

import com.putl.userservice.mapper.entity.UserInfoDO;

public record AuthenticatedUser(
        Integer userId,
        UserInfoDO userInfo
) {
}
