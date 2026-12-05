package com.putl.agentservice.api.http;

import com.putl.agentservice.runtime.resource.ProjectReadLoop;
import com.putl.agentservice.runtime.resource.ProjectResourceReader;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadRequest;
import com.putl.agentservice.runtime.resource.ProjectResourceReader.ReadResult;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/resources")
public class ProjectResourceController {

    private final ProjectResourceReader reader;

    private final ProjectReadLoop readLoop;

    public ProjectResourceController(ProjectResourceReader reader, ProjectReadLoop readLoop) {
        this.reader = reader;
        this.readLoop = readLoop;
    }

    @Operation(summary = "从项目资料快照读取版本化原文及适用约定")
    @PostMapping("/read")
    public CommonResult<ReadResult> read(@RequestBody ReadRequest request) {
        return CommonResult.success(reader.read(request));
    }

    @Operation(summary = "按任务从同一快照选择并读取证据")
    @PostMapping("/collect")
    public CommonResult<ProjectReadLoop.Result> collect(@RequestBody ProjectReadLoop.Request request) {
        return CommonResult.success(readLoop.collect(request));
    }
}
