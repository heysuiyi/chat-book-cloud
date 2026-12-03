package com.putl.chatservice.config;

import feign.RequestInterceptor;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FeignUserContextConfig {

    @Bean
    RequestInterceptor signedUserContext(
            @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}") String secret) {
        return request -> {
            String userId = UserContext.getUserId();
            if (userId != null) {
                request.header("X-User-Id", userId);
                request.header("X-Internal-Token", InternalTokenUtil.generateSignature(userId + "::null", secret));
            }
        };
    }
}
