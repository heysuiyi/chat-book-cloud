package com.putl.agentservice.controller;

import com.putl.agentservice.configuration.ManagedModelConfiguration;
import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.web.bind.annotation.PostMapping;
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
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final ModelCatalogService catalog;
    private final Optional<ManagedModelDirectory> directory;

    public AdminModelConfigurationController(ManagedModelConfiguration configuration, JwtUtil jwt, ModelCatalogService catalog) {
        this(configuration, jwt, catalog, Optional.empty());
    }

    @Autowired
    public AdminModelConfigurationController(ManagedModelConfiguration configuration, JwtUtil jwt, ModelCatalogService catalog,
                                             Optional<ManagedModelDirectory> directory) {
        this.configuration = configuration;
        this.jwt = jwt;
        this.catalog = catalog;
        this.directory = directory;
    }

    @GetMapping
    public CommonResult<AdminView> list(HttpServletRequest request) {
        requireAdminAccessToken(request);
        return CommonResult.success(configuration.adminView());
    }

    @PutMapping("/providers/{id}")
    public CommonResult<ProviderView> updateProvider(@PathVariable String id, @RequestBody ProviderUpdate request,
                                                     HttpServletRequest caller) {
        String actor = requireAdminAccessToken(caller);
        requireLegacyWrites();
        if (request == null) throw new IllegalArgumentException("厂商配置不能为空");
        ModelVendor vendor = ModelVendor.resolve(id);
        if (vendor.dynamicCatalog() && !request.clearApiKey()
                && (Boolean.TRUE.equals(request.enabled()) || request.models() != null || request.apiKey() != null)) {
            var models = request.models();
            if (models == null) throw new IllegalArgumentException("请从厂商目录选择任务模型");
            var settings = configuration.catalogSettings(id, request.version(), request.apiKey());
            var available = catalog.discoverForAdmin(id, settings).models().stream()
                    .map(ModelCatalogService.Model::id).collect(java.util.stream.Collectors.toSet());
            if (!available.contains(models.getChat()) || !available.contains(models.getNotebook())
                    || !available.contains(models.getGenerate()) || !available.contains(models.getOptimize())) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "任务模型必须来自当前 API Key 可用的模型目录");
            }
        }
        return CommonResult.success(configuration.saveProvider(id, request, actor));
    }

    /**
     * 使用已保存或本次输入的 API Key 实时查询目录。临时密钥不会保存，
     * 响应只包括目录结果，厂商错误正文也不会透传。
     */
    @PostMapping("/providers/{id}/models")
    public CommonResult<ModelCatalogService.Catalog> queryModels(@PathVariable String id,
                                                               @RequestBody CatalogRequest request,
                                                               HttpServletRequest caller) {
        requireAdminAccessToken(caller);
        if (request == null) throw new IllegalArgumentException("目录查询参数不能为空");
        return CommonResult.success(catalog.discoverForAdmin(id,
                configuration.catalogSettings(id, request.version(), request.apiKey())));
    }

    public record CatalogRequest(Long version, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String apiKey) {
        @Override public String toString() { return "CatalogRequest[version=" + version + "]"; }
    }

    @PutMapping("/default")
    public CommonResult<AdminView> updateDefault(@RequestBody DefaultUpdate request, HttpServletRequest caller) {
        String actor = requireAdminAccessToken(caller);
        requireLegacyWrites();
        return CommonResult.success(configuration.saveDefault(request, actor));
    }

    private String requireAdminAccessToken(HttpServletRequest request) {
        return requireAdminAccessToken(request, jwt);
    }

    private void requireLegacyWrites() {
        if (directory.filter(ManagedModelDirectory::legacyWritesDisabled).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "旧配置已导入，请使用渠道管理修改配置");
        }
    }

    /** Sensitive configuration requests require a current administrator access JWT at the service boundary. */
    static String requireAdminAccessToken(HttpServletRequest request, JwtUtil jwt) {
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
