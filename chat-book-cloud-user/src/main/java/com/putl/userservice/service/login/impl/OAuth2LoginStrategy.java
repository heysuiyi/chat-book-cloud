package com.putl.userservice.service.login.impl;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.service.AccountService;
import com.putl.userservice.service.command.LoginCommand;
import com.putl.userservice.service.command.OAuthLoginCommand;
import com.putl.userservice.service.login.AuthenticatedUser;
import com.putl.userservice.service.login.LoginStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OAuth2LoginStrategy implements LoginStrategy {

    private final AccountService accountService;

    @Override
    public boolean supports(LoginMethod loginMethod) {
        return LoginMethod.GOOGLE == loginMethod || LoginMethod.GITHUB == loginMethod;
    }

    @Override
    public AuthenticatedUser authenticate(LoginCommand command) {
        OAuthLoginCommand loginCommand = (OAuthLoginCommand) command;
        // Provider 差异已经由 resolver 层处理，这里只保留统一的 OAuth 登录逻辑。
        return accountService.oauth2Login(loginCommand);
    }
}
