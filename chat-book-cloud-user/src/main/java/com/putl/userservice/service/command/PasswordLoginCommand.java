package com.putl.userservice.service.command;

import com.putl.userservice.projectobject.LoginMethod;

public record PasswordLoginCommand(
        String username,
        String email,
        String password
) implements LoginCommand {

    @Override
    public LoginMethod loginMethod() {
        return LoginMethod.PASSWORD;
    }
}
