package com.putl.agentservice.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;

final class AgentAdminAccess {
    private AgentAdminAccess() {}

    static String requireActor(HttpServletRequest caller, JwtUtil jwt) {
        String authorization = caller.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "需要管理员访问令牌");
        }
        try {
            var claims = jwt.verifyToken(authorization.substring(7));
            if (!JwtUtil.TOKEN_TYPE_ACCESS.equals(jwt.getTokenType(claims))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "需要管理员访问令牌");
            }
            String role = claims.getClaim("roles").asString();
            var id = claims.getClaim("id");
            Long numericId = id.asLong();
            String actor = numericId == null ? id.asString() : numericId.toString();
            if (actor == null || actor.isBlank() || role == null || Arrays.stream(role.split(","))
                    .map(String::strip).noneMatch(value -> value.equals("ROLE_ADMIN") || value.equals("admin"))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员权限");
            }
            return actor;
        } catch (JWTVerificationException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "管理员会话无效");
        }
    }
}
