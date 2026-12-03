package com.putl.agentservice.service;

import com.putl.agentservice.model.dto.AdoptDraftVersionRequest;
import com.putl.agentservice.model.dto.ExtractSummaryRequest;
import com.putl.agentservice.model.dto.OptimizeDraftRequest;
import com.putl.agentservice.model.vo.ArticleSummaryResponse;
import com.putl.agentservice.model.vo.DraftOptimizeResponse;

public interface DraftOptimizationService {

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
