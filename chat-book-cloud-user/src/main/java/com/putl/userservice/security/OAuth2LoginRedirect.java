package com.putl.userservice.security;

import com.putl.userservice.projectobject.LoginVO;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;

@Component
public class OAuth2LoginRedirect {
    private final String loginUrl;

    public OAuth2LoginRedirect(@Value("${oauth2.success.redirect-url:http://localhost:5173/login}") String loginUrl) {
        this.loginUrl = loginUrl;
    }

    public void succeeded(HttpServletResponse response, LoginVO tokens) throws IOException {
        redirect(response, UriComponentsBuilder.fromUriString(loginUrl)
                .queryParam("accessToken", "{accessToken}")
                .queryParam("refreshToken", "{refreshToken}")
                .encode().buildAndExpand(tokens.getAccessToken(), tokens.getRefreshToken()).toUriString());
    }

    public void failed(HttpServletResponse response) throws IOException {
        redirect(response, UriComponentsBuilder.fromUriString(loginUrl)
                .replaceQueryParam("error", "oauth_failed").build().toUriString());
    }

    private void redirect(HttpServletResponse response, String url) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.sendRedirect(url);
    }
}
