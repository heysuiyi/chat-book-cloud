package com.putl.agentservice.controller;

import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.configuration.ManagedModelConfiguration.AdminView;
import com.putl.agentservice.configuration.ManagedModelConfiguration.DefaultUpdate;
import com.putl.agentservice.configuration.ManagedModelConfiguration.ProviderUpdate;
import com.putl.agentservice.configuration.ManagedModelConfiguration.ProviderView;
import com.auth0.jwt.exceptions.JWTVerificationException;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理员可查询配置状态、更新模型以及替换或清除 API Key。所有响应均为脱敏视图。 */
@RestController
@RequestMapping("/agent/admin/model-config")
@RequireAdmin
public class AdminModelConfigurationController {
    private final ManagedModelConfiguration configuration;
    private final JwtUtil jwt;

    public AdminModelConfigurationController(ManagedModelConfiguration configuration, JwtUtil jwt) {
        this.configuration = configuration;
        this.jwt = jwt;
    }

    @GetMapping
    public CommonResult<AdminView> list(HttpServletRequest request) {
        requireAdminAccessToken(request);
        return CommonResult.success(configuration.adminView());
    }

    @PutMapping("/providers/{id}")
    public CommonResult<ProviderView> updateProvider(@PathVariable String id, @RequestBody ProviderUpdate request,
                                                     HttpServletRequest caller) {
        return CommonResult.success(configuration.saveProvider(id, request, requireAdminAccessToken(caller)));
    }

    @PutMapping("/default")
    public CommonResult<AdminView> updateDefault(@RequestBody DefaultUpdate request, HttpServletRequest caller) {
        return CommonResult.success(configuration.saveDefault(request, requireAdminAccessToken(caller)));
    }

    /** Sensitive configuration requests require a current administrator access JWT at the service boundary. */
    private String requireAdminAccessToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "需要管理员访问令牌");
        }
        try {
            var claims = jwt.verifyToken(authorization.substring(7));
            if (!JwtUtil.TOKEN_TYPE_ACCESS.equals(jwt.getTokenType(claims))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "需要管理员访问令牌");
            }
            String roleClaim = claims.getClaim("roles").asString();
            var idClaim = claims.getClaim("id");
            Long numericId = idClaim.asLong();
            String actor = numericId == null ? idClaim.asString() : numericId.toString();
            if (actor == null || actor.isBlank() || roleClaim == null || Arrays.stream(roleClaim.split(","))
                    .map(String::strip).noneMatch(role -> role.equals("ROLE_ADMIN") || role.equals("admin"))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员权限");
            }
            return actor;
        } catch (JWTVerificationException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "管理员会话无效");
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonResult<Void>> invalidBody() {
        return ResponseEntity.badRequest().body(CommonResult.error(400, "模型配置请求格式无效"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<CommonResult<Void>> requestRejected(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode())
                .body(CommonResult.error(ex.getStatusCode().value(), ex.getReason()));
    }
}
