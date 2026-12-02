package com.putl.userservice.service.command;

import com.putl.userservice.projectobject.LoginMethod;

public record OAuthLoginCommand(
        LoginMethod loginMethod,
        String email,
        String username,
        String photo
) implements LoginCommand {
}
