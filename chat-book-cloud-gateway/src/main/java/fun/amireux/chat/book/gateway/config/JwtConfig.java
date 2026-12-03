package fun.amireux.chat.book.gateway.config;

import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JwtConfig {

    @Bean
    public JwtUtil jwtUtil(@Value("${CHAT_BOOK_JWT_SECRET:}") String signingSecret) {
        return new JwtUtil(JwtUtil.requireSigningSecret(signingSecret), "auth-service");
    }
}
