package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.ExtractSummaryRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.dto.PreciseDraftEdit;
import com.putl.agentservice.model.dto.ProposeDraftFactsRequest;
import com.putl.agentservice.model.dto.RepairDraftRequest;
import com.putl.agentservice.model.dto.ReviewDraftRequest;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftFactProposalReport;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;
import com.putl.agentservice.model.vo.DraftRepairResponse;
import com.putl.agentservice.model.vo.DraftReviewReport;

public interface DraftRevisionService {

    /**
     * 从用户确认的基准草稿产生候选。按任务选择单次模型调用或改写循环。
     * 仅在生成完成且文章服务确认基准仍有效时保存候选。
     *
     * @param request 写作会话、关联草稿、基准版本、任务类型和要求
     * @return 已保存的候选版本、基准版本和可预览的文章内容
     * @throws IllegalArgumentException 会话、草稿或基准不匹配
     * @throws IllegalStateException 模型、校验或候选持久化失败
     */
    DraftOptimizeResponse optimizeDraft(OptimizeDraftRequest request);

    DraftOptimizeResponse preciseEdit(Integer sessionId, Integer draftId, Integer baseVersionNo, PreciseDraftEdit edit,
                                           String approvalId);

    /** 对作者指定的当前草稿快照进行只读证据审查。 */
    DraftReviewReport reviewDraft(ReviewDraftRequest request);

    DraftReviewReport reviewDraft(ReviewDraftRequest request, String approvalId);

    DraftReviewReport recoverArchivedReview(Integer draftId, Integer userId, Integer versionNo, String approvalId);

    /** 为当前已采用稿件提议待作者确认的书稿数值标注。 */
    DraftFactProposalReport proposeFacts(ProposeDraftFactsRequest request);

    /** 复验作者的定点修复，通过后保存待采用候选。 */
    DraftRepairResponse repairDraft(RepairDraftRequest request);

    DraftRepairResponse repairDraft(RepairDraftRequest request, StreamingControl control);

    DraftRepairResponse recoverCompletedRepair(Integer draftId, Integer userId, Integer baseVersionNo, String approvalId);

    DraftRepairResponse resumeRepairAdoption(Integer draftId, Integer userId, Integer baseVersionNo, String approvalId);

    ArticleSummaryResponse extractSummary(ExtractSummaryRequest request);

    /**
     * 在草稿仍处于候选的基准版本时应用候选。
     *
     * @param request 写作会话、关联草稿、候选和预览时显示的基准版本
     * @throws IllegalArgumentException 会话不可访问或参数缺失
     * @throws IllegalStateException 文章服务拒绝版本切换或写入失败
     */
    void adoptVersion(AdoptDraftVersionRequest request);
}
