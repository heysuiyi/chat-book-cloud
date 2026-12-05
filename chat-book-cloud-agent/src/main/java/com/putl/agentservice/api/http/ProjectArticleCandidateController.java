package com.putl.agentservice.api.http;

import com.putl.agentservice.draft.ProjectArticleCandidate;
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

    public ProjectArticleCandidateController(ProjectArticleCandidate candidates) {
        this.candidates = candidates;
    }

    @Operation(summary = "预览并复验基于项目证据的文章候选")
    @PostMapping("/candidate")
    public CommonResult<ProjectArticleCandidate.Result> preview(@RequestBody ProjectArticleCandidate.Request request) {
        return CommonResult.success(candidates.preview(request));
    }
}
