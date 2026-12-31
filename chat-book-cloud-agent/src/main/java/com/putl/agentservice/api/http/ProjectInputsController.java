package com.putl.agentservice.api.http;

import com.putl.agentservice.model.dto.ProjectFile;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.ProjectInputs;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public record ProjectInputsController(WritingPlanService plans, ProjectInputs inputs) {
    public record Upload(Integer sessionId, List<ProjectFile> files) {}
    public record Reference(String projectInputId) {}

    @PostMapping("/agent/project-inputs")
    public CommonResult<Reference> upload(@RequestBody Upload upload) {
        var user = UserContext.getUserId();
        var session = plans.requireOwnedSession(upload.sessionId(), user);
        return CommonResult.success(new Reference(inputs.stage(user, session.getId(), upload.files())));
    }
}
