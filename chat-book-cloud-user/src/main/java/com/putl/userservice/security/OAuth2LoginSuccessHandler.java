package com.putl.userservice.security;

import com.putl.userservice.projectobject.LoginVO;
import com.putl.userservice.security.oauth.OAuthResolveException;
import com.putl.userservice.security.oauth.OAuthUserResolver;
import com.putl.userservice.security.oauth.OAuthUserResolverFactory;
import com.putl.userservice.service.command.OAuthLoginCommand;
import com.putl.userservice.service.AuthApplicationService;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@RequiredArgsConstructor
@Slf4j
public class OAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final OAuthUserResolverFactory oAuthUserResolverFactory;
    private final AuthApplicationService authApplicationService;
    private final OAuth2LoginRedirect loginRedirect;

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication
    ) throws IOException {
        OAuth2AuthenticationToken oauthToken = (OAuth2AuthenticationToken) authentication;
        OAuth2User oauth2User = oauthToken.getPrincipal();
        String provider = oauthToken.getAuthorizedClientRegistrationId();
        LoginVO loginVO;
        try {
            OAuthUserResolver resolver = oAuthUserResolverFactory.getResolver(provider);
            OAuthLoginCommand command = resolver.resolve(oauth2User.getAttributes());
            loginVO = authApplicationService.login(command);
        } catch (OAuthResolveException | AuthenticationException ex) {
            loginRedirect.failed(response);
            return;
        } catch (RuntimeException ex) {
            log.warn("Unable to create an application session after OAuth login", ex);
            loginRedirect.failed(response);
            return;
        }
        loginRedirect.succeeded(response, loginVO);
    }
}
