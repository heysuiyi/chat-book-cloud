package com.putl.userservice.service;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.putl.userservice.projectobject.LoginVO;
import com.putl.userservice.common.enums.RoleEnum;
import com.putl.userservice.mapper.entity.UserInfoDO;
import com.putl.userservice.service.login.AuthenticatedUser;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AuthTokenService {

    private final JwtUtil jwtUtil;
    private final RefreshTokenService refreshTokenService;
    private final AccountService accountService;

    // 接收策略层产出的认证结果，统一进入 Token 签发流程。
    public LoginVO issueTokens(AuthenticatedUser authenticatedUser) {
        return issueTokens(authenticatedUser.userId(), authenticatedUser.userInfo());
    }

    // 统一封装 claims 构建、JWT 签发和 refresh token 持久化逻辑。
    public LoginVO issueTokens(Integer userId, UserInfoDO userInfo) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("id", userId);

        if (userInfo != null && StringUtils.isNotBlank(userInfo.getUsername())) {
            claims.put("username", userInfo.getUsername());
        }

        claims.put("roles", resolveRoleClaim(userInfo));
        return issueTokens(claims, userId);
    }

    public LoginVO refresh(String refreshToken) {
        if (StringUtils.isBlank(refreshToken)) {
            throw new AuthenticationException("refreshToken is required");
        }

        DecodedJWT decoded = verifyRefreshToken(refreshToken);
        String jti = jwtUtil.getJti(decoded);
        Integer userId = refreshTokenService.consume(jti);
        if (userId == null) {
            throw new AuthenticationException("Refresh token has been revoked or expired");
        }
        return issueTokens(accountService.loadEnabledUser(userId));
    }

    public void revoke(String refreshToken) {
        if (StringUtils.isBlank(refreshToken)) {
            return;
        }

        try {
            DecodedJWT decoded = verifyRefreshToken(refreshToken);
            refreshTokenService.delete(jwtUtil.getJti(decoded));
        } catch (Exception ignored) {
            // 登出只做尽力撤销，不把无效 token 当作业务错误抛出。
        }
    }

    private DecodedJWT verifyRefreshToken(String refreshToken) {
        DecodedJWT decoded;
        try {
            decoded = jwtUtil.verifyToken(refreshToken);
        } catch (JWTVerificationException exception) {
            throw new AuthenticationException("Refresh token is invalid or expired", exception);
        }
        if (!JwtUtil.TOKEN_TYPE_REFRESH.equals(jwtUtil.getTokenType(decoded))) {
            throw new AuthenticationException("Invalid token type: expected refresh token");
        }
        return decoded;
    }

    private LoginVO issueTokens(Map<String, Object> claims, Integer userId) {
        String accessToken = jwtUtil.generateAccessToken(claims);
        String refreshToken = jwtUtil.generateRefreshToken(claims);

        DecodedJWT refreshJwt = jwtUtil.verifyToken(refreshToken);
        Instant refreshExpiresAt = refreshJwt.getExpiresAt().toInstant();
        refreshTokenService.store(jwtUtil.getJti(refreshJwt), userId, refreshExpiresAt);

        return new LoginVO(accessToken, refreshToken, jwtUtil.getAccessExpirationSeconds());
    }

    private String resolveRoleClaim(UserInfoDO userInfo) {
        if (userInfo != null && userInfo.getRole() == RoleEnum.ADMIN) {
            return "ROLE_ADMIN";
        }
        return "ROLE_USER";
    }
}
