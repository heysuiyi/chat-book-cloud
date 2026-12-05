package com.putl.agentservice.controller;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.putl.agentservice.configuration.channel.ChannelAdministration;
import com.putl.agentservice.configuration.channel.ChannelVerification;
import com.putl.agentservice.configuration.channel.LegacyModelMigration;
import com.putl.agentservice.configuration.channel.ModelDirectory;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JwtUtil;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;

import static com.putl.agentservice.configuration.channel.ChannelManagementCommands.*;

@RestController
@RequestMapping("/agent/admin/model-config/directory")
@RequireAdmin
public class ChannelManagementController {
    private final ChannelAdministration administration;
    private final ChannelVerification verification;
    private final LegacyModelMigration migration;
    private final JwtUtil jwt;

    public ChannelManagementController(ChannelAdministration administration, ChannelVerification verification,
                                       LegacyModelMigration migration, JwtUtil jwt) {
        this.administration = administration;
        this.verification = verification;
        this.migration = migration;
        this.jwt = jwt;
    }

    @GetMapping
    public CommonResult<ModelDirectory> directory(HttpServletRequest caller) {
        actor(caller);
        return CommonResult.success(administration.view());
    }

    @PostMapping("/import")
    public CommonResult<Long> importLegacy(@RequestBody Revision request, HttpServletRequest caller) {
        return CommonResult.success(migration.importLegacy(request.revision(), actor(caller)));
    }

    @PostMapping("/activate")
    public CommonResult<Long> activate(@RequestBody Revision request, HttpServletRequest caller) {
        return CommonResult.success(migration.activate(request.revision(), actor(caller)));
    }

    @PostMapping("/channels/{id}/import-models")
    public CommonResult<Long> importModels(@PathVariable long id, @RequestBody Revision request, HttpServletRequest caller) {
        return CommonResult.success(migration.importDiscoveredModels(id, request.revision(), actor(caller)));
    }

    @PutMapping("/providers/{id}/status")
    public CommonResult<Long> providerStatus(@PathVariable String id, @RequestBody Availability request, HttpServletRequest caller) {
        return CommonResult.success(administration.setProviderAvailability(id, request, actor(caller)));
    }

    @PostMapping("/channels")
    public CommonResult<Long> createChannel(@RequestBody ChannelEdit request, HttpServletRequest caller) {
        return CommonResult.success(administration.createChannel(request, actor(caller)));
    }

    @PutMapping("/channels/{id}")
    public CommonResult<Long> editChannel(@PathVariable long id, @RequestBody ChannelEdit request, HttpServletRequest caller) {
        return CommonResult.success(administration.editChannel(id, request, actor(caller)));
    }

    @PutMapping("/channels/{id}/status")
    public CommonResult<Long> channelStatus(@PathVariable long id, @RequestBody Availability request, HttpServletRequest caller) {
        return CommonResult.success(administration.setChannelAvailability(id, request, actor(caller)));
    }

    @GetMapping("/channels/{id}/discovery")
    public CommonResult<ModelDirectory.Discovery> savedDiscovery(@PathVariable long id, HttpServletRequest caller) {
        actor(caller);
        return CommonResult.success(administration.discovery(id));
    }

    @PostMapping("/channels/{id}/discovery")
    public CommonResult<ModelDirectory.Discovery> discover(@PathVariable long id, HttpServletRequest caller) {
        return CommonResult.success(verification.discover(id, actor(caller)));
    }

    @PutMapping("/channels/{id}/bindings")
    public CommonResult<Long> binding(@PathVariable long id, @RequestBody BindingEdit request, HttpServletRequest caller) {
        return CommonResult.success(administration.saveBinding(id, request, actor(caller)));
    }

    @PostMapping("/channels/{channelId}/bindings/{modelId}/test")
    public CommonResult<Void> test(@PathVariable long channelId, @PathVariable long modelId, HttpServletRequest caller) {
        verification.test(channelId, modelId, actor(caller));
        return CommonResult.success(null);
    }

    @PostMapping("/models")
    public CommonResult<Long> createModel(@RequestBody ModelEdit request, HttpServletRequest caller) {
        return CommonResult.success(administration.createModel(request, actor(caller)));
    }

    @PutMapping("/models/{id}")
    public CommonResult<Long> editModel(@PathVariable long id, @RequestBody ModelEdit request, HttpServletRequest caller) {
        return CommonResult.success(administration.editModel(id, request, actor(caller)));
    }

    @PutMapping("/models/{id}/status")
    public CommonResult<Long> modelStatus(@PathVariable long id, @RequestBody Availability request, HttpServletRequest caller) {
        return CommonResult.success(administration.setModelAvailability(id, request, actor(caller)));
    }

    @PutMapping("/defaults")
    public CommonResult<Long> defaults(@RequestBody Defaults request, HttpServletRequest caller) {
        return CommonResult.success(administration.saveDefaults(request, actor(caller)));
    }

    private String actor(HttpServletRequest caller) {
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

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<CommonResult<Void>> rejected(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(CommonResult.error(ex.getStatusCode().value(), ex.getReason()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonResult<Void>> invalidBody() {
        return ResponseEntity.badRequest().body(CommonResult.error(400, "渠道管理请求格式无效"));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<CommonResult<Void>> unavailableDirectory() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(CommonResult.error(503, "渠道管理暂不可用，请检查配置表和数据库状态"));
    }
}
