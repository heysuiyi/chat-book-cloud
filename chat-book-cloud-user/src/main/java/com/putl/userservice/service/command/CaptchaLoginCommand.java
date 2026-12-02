package com.putl.userservice.service.command;

import com.putl.userservice.projectobject.LoginMethod;

public record CaptchaLoginCommand(
        String email,
        String captcha
) implements LoginCommand {

    @Override
    public LoginMethod loginMethod() {
        return LoginMethod.VERIFICATION_CODE;
    }
}
