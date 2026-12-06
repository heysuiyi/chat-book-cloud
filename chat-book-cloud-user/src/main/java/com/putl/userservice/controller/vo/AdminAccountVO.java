package com.putl.userservice.controller.vo;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.putl.userservice.service.AccountManagementPolicy.Permissions;

public record AdminAccountVO(@JsonUnwrapped UserVO user, Permissions permissions) {}
