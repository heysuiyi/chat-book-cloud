package com.putl.userservice.service.login.impl;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.mapper.entity.UserDO;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.command.CaptchaLoginCommand;
import com.putl.userservice.service.command.LoginCommand;
import com.putl.userservice.service.CaptchaService;
import com.putl.userservice.service.AccountService;
import com.putl.userservice.service.login.AuthenticatedUser;
import com.putl.userservice.service.login.LoginStrategy;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationCodeLoginStrategy implements LoginStrategy {

    private final AccountService accountService;
    private final CaptchaService captchaService;

    @Override
    public boolean supports(LoginMethod loginMethod) {
        return LoginMethod.VERIFICATION_CODE == loginMethod;
    }

    @Override
    public AuthenticatedUser authenticate(LoginCommand command) {
        CaptchaLoginCommand loginCommand = (CaptchaLoginCommand) command;
        if (StringUtils.isBlank(loginCommand.captcha())) {
            throw new AuthenticationException("Verification code is required");
        }

        if (StringUtils.isBlank(loginCommand.email())) {
            throw new AuthenticationException("Email is required");
        }

        if (!captchaService.verifyCaptcha(loginCommand.email(), loginCommand.captcha())) {
            throw new AuthenticationException("Verification code is invalid or expired");
        }

        // 验证码校验通过后，后续用户装载逻辑与其他策略保持一致。
        UserDO userDO = accountService.getUserByUsernameOrEmail(null, loginCommand.email());
        accountService.ensureUserEnabled(userDO);
        UserInfoDO userInfo = accountService.getUserProfile(userDO.getId());
        log.info("User login succeeded: {}", userInfo != null ? userInfo.getUsername() : userDO.getEmail());
        return new AuthenticatedUser(userDO.getId(), userInfo);
    }
}
