package com.putl.agentservice.api.http;

import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.ExtractSummaryRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftFactProposalReport;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.draft.DraftRevisionService;
import com.putl.agentservice.tool.ToolExecutor;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Agent 草稿")
@RestController
@RequestMapping("/agent/draft")
public class DraftWorkflowController {

    private final FirstDraftService firstDraftService;
    private final DraftRevisionService draftRevisionService;
    private final ToolExecutor tools;

    public DraftWorkflowController(FirstDraftService firstDraftService,
                                DraftRevisionService draftRevisionService,
                                ToolExecutor tools) {
        this.firstDraftService = firstDraftService;
        this.draftRevisionService = draftRevisionService;
        this.tools = tools;
    }

    @Operation(summary = "从会话生成草稿")
    @PostMapping("/generate")
    public CommonResult<DraftGenerateResponse> generate(@RequestBody GenerateDraftRequest request) {
        if (request.getApprovalId() != null) {
            tools.requireDraftAuthorization(UserContext.getUserId(), request);
        }
        return CommonResult.success(firstDraftService.generateDraft(request));
    }

    @Operation(summary = "发起草稿优化")
    @PostMapping("/optimize")
    public CommonResult<DraftOptimizeResponse> optimize(@RequestBody OptimizeDraftRequest request) {
        return CommonResult.success(draftRevisionService.optimizeDraft(request));
    }

    @Operation(summary = "根据指定版本和资料对草稿审稿")
    @PostMapping("/review")
    public CommonResult<DraftReviewReport> review(@RequestBody ReviewDraftRequest request) {
        return CommonResult.success(draftRevisionService.reviewDraft(request));
    }

    @Operation(summary = "为指定章稿版本提议数值事实标注")
    @PostMapping("/facts/propose")
    public CommonResult<DraftFactProposalReport> proposeFacts(@RequestBody ProposeDraftFactsRequest request) {
        return CommonResult.success(draftRevisionService.proposeFacts(request));
    }

    @Operation(summary = "定点修复审稿断言并复验候选")
    @PostMapping("/review/repair")
    public CommonResult<DraftRepairResponse> repair(@RequestBody RepairDraftRequest request) {
        return CommonResult.success(draftRevisionService.repairDraft(request));
    }

    @Operation(summary = "提取文章摘要")
    @PostMapping("/summary")
    public CommonResult<ArticleSummaryResponse> extractSummary(@RequestBody ExtractSummaryRequest request) {
        return CommonResult.success(draftRevisionService.extractSummary(request));
    }

    @Operation(summary = "采用某个草稿版本")
    @PostMapping("/version/adopt")
    public CommonResult<Void> adopt(@RequestBody AdoptDraftVersionRequest request) {
        draftRevisionService.adoptVersion(request);
        return CommonResult.success();
    }
}
