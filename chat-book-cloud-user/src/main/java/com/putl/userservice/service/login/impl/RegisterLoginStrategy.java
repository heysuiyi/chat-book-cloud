package com.putl.userservice.service.login.impl;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.service.command.LoginCommand;
import com.putl.userservice.service.command.RegisterCommand;
import com.putl.userservice.service.AccountService;
import com.putl.userservice.service.login.AuthenticatedUser;
import com.putl.userservice.service.login.LoginStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RegisterLoginStrategy implements LoginStrategy {

    private final AccountService accountService;

    @Override
    public boolean supports(LoginMethod loginMethod) {
        return LoginMethod.REGISTER == loginMethod;
    }

    @Override
    public AuthenticatedUser authenticate(LoginCommand command) {
        RegisterCommand registerCommand = (RegisterCommand) command;
        // 注册成功后直接返回认证结果，由应用服务统一补发 Token。
        return accountService.register(registerCommand);
    }
}
