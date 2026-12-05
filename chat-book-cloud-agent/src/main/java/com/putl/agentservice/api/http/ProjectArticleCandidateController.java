package com.putl.agentservice.api.http;

import com.putl.agentservice.draft.ProjectArticleCandidate;
import com.putl.agentservice.draft.ProjectCandidateConfirmation;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/draft/project")
public class ProjectArticleCandidateController {

    private final ProjectArticleCandidate candidates;

    private final ProjectCandidateConfirmation confirmation;

    public ProjectArticleCandidateController(ProjectArticleCandidate candidates, ProjectCandidateConfirmation confirmation) {
        this.candidates = candidates;
        this.confirmation = confirmation;
    }

    @Operation(summary = "预览并复验基于项目证据的文章候选")
    @PostMapping("/candidate")
    public CommonResult<ProjectArticleCandidate.Result> preview(@RequestBody ProjectArticleCandidate.Request request) {
        return CommonResult.success(candidates.preview(request));
    }

    @Operation(summary = "准备与草稿基准版本绑定的待确认候选")
    @PostMapping("/candidate/prepare")
    public CommonResult<ProjectCandidateConfirmation.Preparation> prepare(
            @RequestBody ProjectCandidateConfirmation.PrepareRequest request) {
        return CommonResult.success(confirmation.prepare(request));
    }

    @Operation(summary = "将作者确认的候选保存为待采用版本")
    @PostMapping("/candidate/confirm")
    public CommonResult<ProjectCandidateConfirmation.Confirmation> confirm(
            @RequestBody ProjectCandidateConfirmation.ConfirmRequest request) {
        return CommonResult.success(confirmation.confirm(request));
    }
}
