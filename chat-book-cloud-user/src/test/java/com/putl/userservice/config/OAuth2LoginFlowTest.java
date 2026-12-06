package com.putl.userservice.config;

import com.putl.userservice.controller.OAuth2LoginController;
import com.putl.userservice.security.oauth.OAuthUserResolver;
import com.putl.userservice.security.oauth.OAuthUserResolverFactory;
import com.putl.userservice.security.OAuth2LoginFailureHandler;
import com.putl.userservice.security.OAuth2LoginRedirect;
import com.putl.userservice.security.OAuth2LoginSuccessHandler;
import com.putl.userservice.service.AuthApplicationService;
import com.putl.userservice.service.command.OAuthLoginCommand;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(OAuth2LoginFlowTest.Config.class)
@TestPropertySource(properties = {
        "GOOGLE_CLIENT_ID=test-client",
        "GOOGLE_CLIENT_SECRET=test-secret",
        "OAUTH2_PUBLIC_BASE_URL=http://localhost:8080",
        "oauth2.success.redirect-url=http://localhost:5173/login"
})
class OAuth2LoginFlowTest {
    private static final String PROVIDERS = "/user/account/oauth2/providers";
    private static final String START = "/user/oauth2/authorization/google";
    private static final String CALLBACK = "/user/oauth2/callback/google";
    private static final String LOGIN_FAILED = "http://localhost:5173/login?error=oauth_failed";

    @Autowired
    private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void createClient() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    void configuredProviderStartsAuthorizationAndReturnsCancelledUsersToLogin() throws Exception {
        mvc.perform(get(PROVIDERS))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data[0]").value("google"));

        var started = mvc.perform(get(START)).andExpect(status().isFound()).andReturn();
        var googleUrl = UriComponentsBuilder.fromUriString(started.getResponse().getRedirectedUrl()).build();
        assertThat(googleUrl.getHost()).isEqualTo("accounts.google.com");
        String state = UriUtils.decode(googleUrl.getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        var session = (MockHttpSession) started.getRequest().getSession(false);
        mvc.perform(get(CALLBACK).session(session)
                        .param("error", "access_denied")
                        .param("state", state))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl(LOGIN_FAILED))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void unconfiguredProviderListIsEmptyAndOldLinksReturnToLogin() throws Exception {
        var registrations = new StaticListableBeanFactory().getBeanProvider(ClientRegistrationRepository.class);
        var controller = new OAuth2LoginController(registrations, new OAuth2LoginRedirect("http://localhost:5173/login"));
        var disabledMvc = MockMvcBuilders.standaloneSetup(controller).build();

        disabledMvc.perform(get(PROVIDERS)).andExpect(jsonPath("$.data").isEmpty());
        disabledMvc.perform(get(START)).andExpect(redirectedUrl(LOGIN_FAILED));
        disabledMvc.perform(get(CALLBACK)).andExpect(redirectedUrl(LOGIN_FAILED));
    }

    @Test
    void rejectedLocalAccountReturnsToLoginAfterSuccessfulProviderAuthorization() throws Exception {
        var factory = mock(OAuthUserResolverFactory.class);
        var auth = mock(AuthApplicationService.class);
        var resolver = mock(OAuthUserResolver.class);
        var principal = mock(OAuth2User.class);
        var command = mock(OAuthLoginCommand.class);
        when(principal.getAttributes()).thenReturn(Map.of("sub", "test-user"));
        when(factory.getResolver("google")).thenReturn(resolver);
        when(resolver.resolve(principal.getAttributes())).thenReturn(command);
        when(auth.login(command)).thenThrow(new AuthenticationException("Account disabled"));

        var redirect = new OAuth2LoginRedirect("http://localhost:5173/login");
        var handler = new OAuth2LoginSuccessHandler(factory, auth, redirect);
        var authentication = new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google");
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(null, response, authentication);

        assertThat(response.getRedirectedUrl()).isEqualTo(LOGIN_FAILED);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({OAuth2Config.class, OAuth2LoginController.class, OAuth2LoginFailureHandler.class, OAuth2LoginRedirect.class})
    static class Config {
        @Bean
        OAuth2LoginSuccessHandler successHandler() {
            return mock(OAuth2LoginSuccessHandler.class);
        }
    }
}
