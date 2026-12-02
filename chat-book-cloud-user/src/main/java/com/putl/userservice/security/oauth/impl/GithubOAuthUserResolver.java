package com.putl.userservice.security.oauth.impl;

import com.putl.userservice.projectobject.LoginMethod;
import com.putl.userservice.security.oauth.OAuthResolveException;
import com.putl.userservice.security.oauth.OAuthUserResolver;
import com.putl.userservice.service.command.OAuthLoginCommand;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class GithubOAuthUserResolver implements OAuthUserResolver {

    @Override
    public String support() {
        return "github";
    }

    @Override
    public OAuthLoginCommand resolve(Map<String, Object> attributes) {
        String email = (String) attributes.get("email");
        if (StringUtils.isBlank(email)) {
            throw new OAuthResolveException("no_email", "Github account email is required");
        }

        Object avatarUrl = attributes.get("avatar_url");
        return new OAuthLoginCommand(
                LoginMethod.GITHUB,
                email,
                (String) attributes.get("login"),
                avatarUrl != null ? avatarUrl.toString() : null
        );
    }
}
