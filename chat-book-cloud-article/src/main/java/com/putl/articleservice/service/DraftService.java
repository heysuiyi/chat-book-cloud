package com.putl.articleservice.service;

import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.api.dto.ResumeDraftRepairRequest;

public interface DraftService {
    Integer currentVersion(Integer draftId);

    Integer createEditorHistory(Integer userId, String title, String summary, String content);

    void lockWorkspaceVersion(Integer draftId, Integer userId, Integer version);

    Integer saveEditorVersion(Integer draftId, Integer userId, Integer baseVersion, String title, String summary, String content);

    void renameEditorVersion(Integer draftId, Integer userId, Integer baseVersion, String title);

    /**
     * 创建草稿。提供来源会话及已确认计划版本时，重复提交复用同一草稿。
     *
     * @param request 草稿内容和可选的来源计划标识
     * @return 草稿 ID、当前版本和是否复用的标志
     */
    CreateDraftResponse createDraft(CreateDraftRequest request);

    /**
     * 为仍处于指定基准版本的草稿保存一个未采用的候选。
     *
     * @param request 候选正文及它所依据的草稿版本
     * @return 已分配的候选版本标识
     * @throws IllegalArgumentException 草稿不存在或基准已变化
     */
    CreateDraftResponse createDraftVersion(CreateDraftVersionRequest request);

    DraftRepairRunResult startDraftRepair(StartDraftRepairRequest request);

    DraftRepairRunResult finishDraftRepair(FinishDraftRepairRequest request);

    DraftRepairRunResult findCompletedDraftRepair(Integer draftId, Integer userId, Integer baseVersionNo,
                                                String operationId);

    DraftRepairRunResult resumeDraftRepairAdoption(ResumeDraftRepairRequest request);

    DraftDetailDTO getDraftDetail(Integer draftId);

    /**
     * 仅当候选基准仍为草稿当前版本时应用候选。重复采用当前候选可安全返回。
     *
     * @param request 草稿、候选和确认时的基准版本
     * @throws IllegalArgumentException 候选不存在或基准已变化
     */
    void adoptVersion(DraftVersionAdoptRequest request);

    boolean matchesCurrentConfirmation(Integer draftId, Integer userId, Integer baseVersionNo,
                                       Integer versionNo, String confirmationId);
}
