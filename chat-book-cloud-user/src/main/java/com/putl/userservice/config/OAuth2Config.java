package com.putl.userservice.config;

import com.putl.userservice.security.OAuth2LoginFailureHandler;
import com.putl.userservice.security.OAuth2LoginSuccessHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
@Conditional(OAuth2Config.GoogleConfigured.class)
class OAuth2Config {
    private static final String AUTHORIZATION_PATH = "/user/oauth2/authorization";
    private static final String CALLBACK_PATH = "/user/oauth2/callback";

    @Bean
    ClientRegistrationRepository clientRegistrationRepository(Environment environment) {
        String publicBaseUrl = environment.getProperty("OAUTH2_PUBLIC_BASE_URL");
        if (!StringUtils.hasText(publicBaseUrl)) {
            publicBaseUrl = "{baseScheme}://{baseHost}{basePort}";
        }
        return new InMemoryClientRegistrationRepository(CommonOAuth2Provider.GOOGLE
                .getBuilder("google")
                .clientId(environment.getRequiredProperty("GOOGLE_CLIENT_ID"))
                .clientSecret(environment.getRequiredProperty("GOOGLE_CLIENT_SECRET"))
                .scope("profile", "email")
                .redirectUri(publicBaseUrl.replaceFirst("/+$", "")
                        + "/api" + CALLBACK_PATH + "/{registrationId}")
                .build());
    }

    @Bean
    @Order(1)
    SecurityFilterChain userOAuth2FilterChain(HttpSecurity http,
                                              OAuth2LoginSuccessHandler successHandler,
                                              OAuth2LoginFailureHandler failureHandler) throws Exception {
        return http
                .securityMatcher(AUTHORIZATION_PATH + "/**", CALLBACK_PATH + "/**")
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .oauth2Login(oauth2 -> oauth2
                        .authorizationEndpoint(endpoint -> endpoint.baseUri(AUTHORIZATION_PATH))
                        .redirectionEndpoint(endpoint -> endpoint.baseUri(CALLBACK_PATH + "/*"))
                        .successHandler(successHandler)
                        .failureHandler(failureHandler))
                .build();
    }

    static class GoogleConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Environment environment = context.getEnvironment();
            return StringUtils.hasText(environment.getProperty("GOOGLE_CLIENT_ID"))
                    && StringUtils.hasText(environment.getProperty("GOOGLE_CLIENT_SECRET"));
        }
    }
}
