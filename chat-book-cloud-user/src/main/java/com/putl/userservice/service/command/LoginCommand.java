package com.putl.userservice.service.command;

import com.putl.userservice.projectobject.LoginMethod;

public sealed interface LoginCommand permits PasswordLoginCommand, CaptchaLoginCommand, RegisterCommand, OAuthLoginCommand {

    LoginMethod loginMethod();
}
