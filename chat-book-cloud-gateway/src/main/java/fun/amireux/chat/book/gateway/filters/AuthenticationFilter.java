package fun.amireux.chat.book.gateway.filters;

import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import fun.amireux.chat.book.gateway.config.AuthenticationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.CollectionUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

import java.util.List;


@Slf4j
@Component
@RequiredArgsConstructor
public class AuthenticationFilter implements GlobalFilter, Ordered {

    private static final List<PathPattern> INTERNAL_API_PATHS = List.of(
            PathPatternParser.defaultInstance.parse("/api/user/internal/admin-audit/**"),
            PathPatternParser.defaultInstance.parse("/api/interaction/internal/**"),
            PathPatternParser.defaultInstance.parse("/api/article/internal/comment-reading/**"),
            PathPatternParser.defaultInstance.parse("/api/agent/internal/comment-reading/**"),
            PathPatternParser.defaultInstance.parse("/api/article/queryCount"),
            PathPatternParser.defaultInstance.parse("/api/article/queryPendingReviewCount")
    );

    private static final List<String> PUBLIC_AUTH_PATH_PATTERNS = List.of(
            "/api/user/account/login",
            "/api/user/account/login/password",
            "/api/user/account/login/captcha",
            "/api/user/account/register",
            "/api/user/account/captcha",
            "/api/user/account/refresh",
            "/api/user/account/logout",
            "/api/user/account/oauth2/providers",
            "/api/user/oauth2/authorization/google",
            "/api/user/oauth2/callback/google"
    );

    private final JwtUtil jwtUtil;
    private final AuthenticationProperties authenticationProperties;
    private final AntPathMatcher antPathMatcher = new AntPathMatcher();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        var requestPath = request.getPath().pathWithinApplication();
        if (INTERNAL_API_PATHS.stream().anyMatch(pattern -> pattern.matches(requestPath))) {
            exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return exchange.getResponse().setComplete();
        }
        String path = request.getURI().getPath();
        boolean skipTokenVerification = isPublicAuthPath(path);

        String token = extractToken(request);
        String userId = null;
        String username = null;
        String roles = null;
        String tokenType = null;

        if (token != null && token.startsWith("Bearer ")) {
            token = token.substring(7);
        }

        if (token != null && !skipTokenVerification) {
            try {
                com.auth0.jwt.interfaces.DecodedJWT decodedJWT = jwtUtil.verifyToken(token);

                // Extract token type (null for pre-existing tokens without a type claim)
                try {
                    tokenType = decodedJWT.getClaim("type").asString();
                } catch (Exception ignored) {
                    // pre-existing tokens have no type claim
                }

                if (!decodedJWT.getClaim("id").isNull()) {
                    userId = String.valueOf(decodedJWT.getClaim("id").asLong());
                    if (userId == null || "null".equals(userId)) {
                        userId = decodedJWT.getClaim("id").asString();
                    }
                }
                username = decodedJWT.getClaim("username").asString();
                if (!decodedJWT.getClaim("roles").isNull()) {
                     roles = decodedJWT.getClaim("roles").asString();
                }
            } catch (fun.amireux.chat.book.framework.common.exceptions.AuthenticationException e) {
                // Re-throw auth exceptions as 401
                throw e;
            } catch (Exception e) {
                log.error("Token verification failed: {}", e.getMessage());
            }
        } else if (token != null) {
            log.debug("Skip token verification on public auth path: {}", path);
        }

        List<AuthenticationProperties.AuthenticationRule> rules = authenticationProperties.getRules();
        boolean isMandatory = false;

        if (!CollectionUtils.isEmpty(rules)) {
            for (AuthenticationProperties.AuthenticationRule rule : rules) {
                if (antPathMatcher.match(rule.getPattern(), path)) {
                    isMandatory = true;
                    log.info("[ 身份认证 ]: 功能 {}，接口 {}", rule.getName(), path);
                    break;
                }
            }
        }

        // Reject refresh tokens on protected routes — treat as unauthenticated
        boolean refreshToken = JwtUtil.TOKEN_TYPE_REFRESH.equals(tokenType);
        if (refreshToken && isMandatory) {
            log.warn("Refresh token used on protected route: {}", path);
            throw new AuthenticationException("Refresh token cannot be used to access protected resources");
        }

        if (isMandatory && userId == null) {
            throw new AuthenticationException("未找到有效认证信息");
        }

        // 解析设备信息
        String userAgent = request.getHeaders().getFirst("User-Agent");
        String deviceInfo = DeviceUtil.getDeviceInfo(userAgent);
        log.info("[ 身份认证 ]: 用户 {}，设备 {}", userId, deviceInfo);

        // 无论是否必选，只要有身份信息，就传递给下游
        ServerHttpRequest.Builder builder = request.mutate().headers(headers -> {
            headers.remove("X-User-Id");
            headers.remove("X-User-Name");
            headers.remove("X-User-Roles");
            headers.remove("X-Internal-Token");
            headers.set("X-Device-Info", deviceInfo);
        });

        if (userId != null && !refreshToken) {
            // 生成内部签名，防止篡改
            // 数据拼接：userId + "::" + roles (roles 可能为 null)
            String rawData = userId + "::" + roles;
            String internalToken = InternalTokenUtil.generateSignature(rawData, authenticationProperties.getInternalSecret());

            builder.header("X-User-Id", userId)
                    .header("X-Internal-Token", internalToken);

            if (username != null) {
                builder.header("X-User-Name", username);
            }
            if (roles != null) {
                builder.header("X-User-Roles", roles);
            }
        }

        return chain.filter(exchange.mutate().request(builder.build()).build());
    }

    private String extractToken(ServerHttpRequest request) {
        String token = request.getHeaders().getFirst("Authorization");
        if (token == null || token.isEmpty()) {
            token = request.getHeaders().getFirst("token");
        }
        if (token == null || token.isEmpty()) {
            token = request.getQueryParams().getFirst("token");
        }
        if (token == null || token.isEmpty()) {
            List<String> protocols = request.getHeaders().get("Sec-WebSocket-Protocol");
            if (!CollectionUtils.isEmpty(protocols)) {
                for (String protocol : protocols) {
                    if (protocol != null && !protocol.isEmpty()) {
                        String[] parts = protocol.split(",");
                        for (String part : parts) {
                            String trimmed = part.trim();
                            if (trimmed.length() > 20) {
                                token = trimmed;
                                break;
                            }
                        }
                    }
                    if (token != null) break;
                }
            }
        }
        return token;
    }

    private boolean isPublicAuthPath(String path) {
        for (String pattern : PUBLIC_AUTH_PATH_PATTERNS) {
            if (antPathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getOrder() {
        return -50;
    }
}
