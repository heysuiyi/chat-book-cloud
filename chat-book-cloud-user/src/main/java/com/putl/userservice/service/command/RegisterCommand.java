package com.putl.userservice.service.command;

import com.putl.userservice.projectobject.LoginMethod;

public record RegisterCommand(
        String email,
        String username,
        String password,
        String captcha
) implements LoginCommand {

    @Override
    public LoginMethod loginMethod() {
        return LoginMethod.REGISTER;
    }
}
