package com.putl.userservice.service.login.impl;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.command.LoginCommand;
import com.putl.userservice.service.command.PasswordLoginCommand;
import com.putl.userservice.service.AccountService;
import com.putl.userservice.service.login.AuthenticatedUser;
import com.putl.userservice.service.login.LoginStrategy;
import com.putl.userservice.utils.PwdUtil;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordLoginStrategy implements LoginStrategy {

    private final AccountService accountService;

    @Override
    public boolean supports(LoginMethod loginMethod) {
        return LoginMethod.PASSWORD == loginMethod;
    }

    @Override
    public AuthenticatedUser authenticate(LoginCommand command) {
        PasswordLoginCommand loginCommand = (PasswordLoginCommand) command;
        if (StringUtils.isBlank(loginCommand.password())) {
            throw new AuthenticationException("Password is required");
        }

        // 策略内部只处理“如何认证”，不参与 Token 签发。
        UserDO userDO = accountService.getUserByUsernameOrEmail(loginCommand.username(), loginCommand.email());
        accountService.ensureUserEnabled(userDO);
        if (!PwdUtil.checkPassword(loginCommand.password(), userDO.getPassword())) {
            log.error("Password check failed");
            throw new AuthenticationException("Password is invalid");
        }

        UserInfoDO userInfo = accountService.getUserProfile(userDO.getId());
        log.info("User login succeeded: {}", userInfo != null ? userInfo.getUsername() : userDO.getEmail());
        return new AuthenticatedUser(userDO.getId(), userInfo);
    }
}
