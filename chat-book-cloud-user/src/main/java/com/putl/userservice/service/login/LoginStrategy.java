package com.putl.userservice.service.login;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.service.command.LoginCommand;

/**
 * 登录策略
 */
public interface LoginStrategy {
    // 是否支持当前登录方式
    boolean supports(LoginMethod loginMethod);

    // 登录
    AuthenticatedUser authenticate(LoginCommand command);
}
