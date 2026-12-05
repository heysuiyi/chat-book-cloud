package com.putl.agentservice.api.http;

import com.putl.agentservice.client.engine.catalog.ModelCatalogService;
import com.putl.agentservice.configuration.channel.ManagedModelDirectory;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;


/** 配置页和输入栏共享的厂商目录接口。所有响应只包含可公开的配置元数据。 */
@RestController
@RequestMapping("/agent/models")
public class ModelCatalogController {

    private final ManagedModelDirectory directory;

    public ModelCatalogController(ManagedModelDirectory directory) {
        this.directory = directory;
    }

    /** 返回厂商标识、默认模型及凭证配置状态。 */
    @GetMapping("/providers")
    public CommonResult<ModelCatalogService.Providers> providers() {
        return CommonResult.success(directory.providers());
    }

    /**
     * 从指定厂商读取文本模型和思考档位，或返回该厂商的预置目录。
     *
     * @param providerId 已注册厂商标识
     * @return 目录及其来源
     */
    @GetMapping
    public CommonResult<ModelCatalogService.Catalog> models(@RequestParam("providerId") String providerId) {
        return CommonResult.success(directory.catalog(providerId));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<CommonResult<Void>> unavailable(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(CommonResult.error(ex.getStatusCode().value(), ex.getReason()));
    }
}
