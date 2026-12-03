package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftVersionDO;
import com.putl.articleservice.service.DraftService;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class DraftServiceImpl implements DraftService {

    private final ArticleDraftMapper articleDraftMapper;
    private final ArticleDraftVersionMapper articleDraftVersionMapper;

    public DraftServiceImpl(ArticleDraftMapper articleDraftMapper,
                            ArticleDraftVersionMapper articleDraftVersionMapper) {
        this.articleDraftMapper = articleDraftMapper;
        this.articleDraftVersionMapper = articleDraftVersionMapper;
    }

    @Override
    @Transactional
    public CreateDraftResponse createDraft(CreateDraftRequest request) {
        ArticleDraftDO existing = findPlanDraft(request, false);
        if (existing != null) {
            return reusedDraft(existing);
        }
        ArticleDraftDO draft = ArticleDraftDO.builder()
                .userId(request.getUserId())
                .sourceSessionId(request.getSourceSessionId())
                .sourcePlanVersion(request.getSourcePlanVersion())
                .title(request.getTitle())
                .summary(request.getSummary())
                .content(request.getContent())
                .currentVersionNo(1)
                .status("DRAFT")
                .build();
        try {
            articleDraftMapper.insert(draft);
        } catch (DuplicateKeyException ex) {
            ArticleDraftDO concurrent = findPlanDraft(request, true);
            if (concurrent == null) {
                throw ex;
            }
            return reusedDraft(concurrent);
        }

        articleDraftVersionMapper.insert(ArticleDraftVersionDO.builder()
                .draftId(draft.getId())
                .versionNo(1)
                .sourceType(request.getSourceType())
                .instruction(request.getInstruction())
                .title(request.getTitle())
                .summary(request.getSummary())
                .content(request.getContent())
                .adopted(1)
                .build());

        return CreateDraftResponse.builder()
                .draftId(draft.getId())
                .versionNo(1)
                .build();
    }

    /**
     * 已确认计划的首稿可以安全重试。普通草稿的来源计划版本为空，
     * 继续按每次请求独立创建。写入冲突后使用锁定读取看到已提交的结果。
     */
    private ArticleDraftDO findPlanDraft(CreateDraftRequest request, boolean lock) {
        if (request.getSourceSessionId() == null || request.getSourcePlanVersion() == null) {
            return null;
        }
        var query = Wrappers.<ArticleDraftDO>lambdaQuery()
                .eq(ArticleDraftDO::getUserId, request.getUserId())
                .eq(ArticleDraftDO::getSourceSessionId, request.getSourceSessionId())
                .eq(ArticleDraftDO::getSourcePlanVersion, request.getSourcePlanVersion());
        if (lock) {
            query.last("FOR UPDATE");
        }
        return articleDraftMapper.selectOne(query);
    }

    private CreateDraftResponse reusedDraft(ArticleDraftDO draft) {
        return CreateDraftResponse.builder()
                .draftId(draft.getId())
                .versionNo(draft.getCurrentVersionNo())
                .reused(true)
                .build();
    }

    @Override
    @Transactional
    public CreateDraftResponse createDraftVersion(CreateDraftVersionRequest request) {
        ArticleDraftDO draft = lockDraft(request.getDraftId());
        requireBaseVersion(draft, request.getBaseVersionNo());
        ArticleDraftVersionDO latestVersion = articleDraftVersionMapper.selectOne(
                Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                        .eq(ArticleDraftVersionDO::getDraftId, draft.getId())
                        .orderByDesc(ArticleDraftVersionDO::getVersionNo)
                        .last("LIMIT 1 FOR UPDATE"));
        int nextVersionNo = (latestVersion == null ? draft.getCurrentVersionNo() : latestVersion.getVersionNo()) + 1;

        articleDraftVersionMapper.insert(ArticleDraftVersionDO.builder()
                .draftId(request.getDraftId())
                .versionNo(nextVersionNo)
                .baseVersionNo(request.getBaseVersionNo())
                .sourceType(request.getSourceType())
                .instruction(request.getInstruction())
                .title(request.getTitle())
                .summary(request.getSummary())
                .content(request.getContent())
                .adopted(0)
                .build());

        return CreateDraftResponse.builder()
                .draftId(request.getDraftId())
                .versionNo(nextVersionNo)
                .build();
    }

    @Override
    public DraftDetailDTO getDraftDetail(Integer draftId) {
        ArticleDraftDO draft = articleDraftMapper.selectById(draftId);
        return DraftDetailDTO.builder()
                .draftId(draft.getId())
                .userId(draft.getUserId())
                .sourceSessionId(draft.getSourceSessionId())
                .title(draft.getTitle())
                .summary(draft.getSummary())
                .content(draft.getContent())
                .currentVersionNo(draft.getCurrentVersionNo())
                .status(draft.getStatus())
                .build();
    }

    @Override
    @Transactional
    public void adoptVersion(DraftVersionAdoptRequest request) {
        ArticleDraftDO draft = lockDraft(request.getDraftId());
        ArticleDraftVersionDO version = articleDraftVersionMapper.selectOne(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                .eq(ArticleDraftVersionDO::getDraftId, draft.getId())
                .eq(ArticleDraftVersionDO::getVersionNo, request.getVersionNo()));
        if (version == null || version.getBaseVersionNo() == null
                || !Objects.equals(version.getBaseVersionNo(), request.getBaseVersionNo())) {
            throw new IllegalArgumentException("候选不存在或基准版本不匹配");
        }
        if (Objects.equals(draft.getCurrentVersionNo(), version.getVersionNo())) {
            return;
        }
        requireBaseVersion(draft, version.getBaseVersionNo());

        articleDraftVersionMapper.update(ArticleDraftVersionDO.builder().adopted(0).build(),
                Wrappers.<ArticleDraftVersionDO>lambdaUpdate()
                        .eq(ArticleDraftVersionDO::getDraftId, draft.getId())
                        .eq(ArticleDraftVersionDO::getAdopted, 1));
        articleDraftVersionMapper.updateById(ArticleDraftVersionDO.builder()
                .id(version.getId())
                .adopted(1)
                .build());

        articleDraftMapper.updateById(ArticleDraftDO.builder()
                .id(request.getDraftId())
                .title(version.getTitle())
                .summary(version.getSummary())
                .content(version.getContent())
                .currentVersionNo(version.getVersionNo())
                .build());
    }

    private ArticleDraftDO lockDraft(Integer draftId) {
        ArticleDraftDO draft = articleDraftMapper.selectOne(Wrappers.<ArticleDraftDO>lambdaQuery()
                .eq(ArticleDraftDO::getId, draftId).last("FOR UPDATE"));
        if (draft == null) {
            throw new IllegalArgumentException("草稿不存在");
        }
        return draft;
    }

    private void requireBaseVersion(ArticleDraftDO draft, Integer baseVersionNo) {
        if (baseVersionNo == null || !Objects.equals(draft.getCurrentVersionNo(), baseVersionNo)) {
            throw new IllegalArgumentException("草稿基准版本已变化，请刷新后重新修改");
        }
    }
}
