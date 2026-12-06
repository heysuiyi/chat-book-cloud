package com.putl.userservice.controller;

import com.putl.userservice.security.OAuth2LoginRedirect;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class OAuth2LoginController {
    private final ObjectProvider<ClientRegistrationRepository> registrations;
    private final OAuth2LoginRedirect loginRedirect;

    @GetMapping("/account/oauth2/providers")
    public ResponseEntity<CommonResult<List<String>>> providers() {
        var repository = registrations.getIfAvailable();
        List<String> providers = repository != null && repository.findByRegistrationId("google") != null
                ? List.of("google")
                : List.of();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResult.success(providers));
    }

    // Spring Security handles these URLs when Google OAuth is configured.
    @GetMapping({"/oauth2/authorization/google", "/oauth2/callback/google"})
    public void unavailable(HttpServletResponse response) throws IOException {
        loginRedirect.failed(response);
    }
}
