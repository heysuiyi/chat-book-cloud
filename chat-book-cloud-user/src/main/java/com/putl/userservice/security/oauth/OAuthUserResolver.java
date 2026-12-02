package com.putl.userservice.security.oauth;

import com.putl.userservice.service.command.OAuthLoginCommand;

import java.util.Map;

public interface OAuthUserResolver {

    String support();

    OAuthLoginCommand resolve(Map<String, Object> attributes);
}
