package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.DraftRepairRunResult;
import com.putl.articleservice.api.dto.DraftVersionAdoptRequest;
import com.putl.articleservice.api.dto.FinishDraftRepairRequest;
import com.putl.articleservice.api.dto.StartDraftRepairRequest;
import com.putl.articleservice.api.dto.ResumeDraftRepairRequest;
import com.putl.articleservice.mapper.ArticleDraftMapper;
import com.putl.articleservice.mapper.ArticleDraftRepairRunMapper;
import com.putl.articleservice.mapper.ArticleDraftVersionMapper;
import com.putl.articleservice.mapper.entity.ArticleDraftDO;
import com.putl.articleservice.mapper.entity.ArticleDraftRepairRunDO;
import com.putl.articleservice.mapper.entity.ArticleDraftVersionDO;
import com.putl.articleservice.service.DraftService;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Objects;

@Service
public class DraftServiceImpl implements DraftService {

    private final ArticleDraftMapper articleDraftMapper;
    private final ArticleDraftVersionMapper articleDraftVersionMapper;
    private final ArticleDraftRepairRunMapper repairRuns;
    private final WorkspaceArticleProjection articleProjection;

    public DraftServiceImpl(ArticleDraftMapper articleDraftMapper,
                            ArticleDraftVersionMapper articleDraftVersionMapper,
                            ArticleDraftRepairRunMapper repairRuns,
                            WorkspaceArticleProjection articleProjection) {
        this.articleDraftMapper = articleDraftMapper;
        this.articleDraftVersionMapper = articleDraftVersionMapper;
        this.repairRuns = repairRuns;
        this.articleProjection = articleProjection;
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

        insertInitialVersion(draft, request.getSourceType(), request.getInstruction());

        return CreateDraftResponse.builder()
                .draftId(draft.getId())
                .articleId(articleProjection.attach(draft))
                .versionNo(1)
                .build();
    }

    @Override
    @Transactional
    public Integer createEditorHistory(Integer userId, String title, String summary, String content) {
        var draft = ArticleDraftDO.builder().userId(userId).title(Objects.toString(title, ""))
                .summary(summary).content(content).currentVersionNo(1).status("DRAFT").build();
        articleDraftMapper.insert(draft);
        insertInitialVersion(draft, "USER_EDIT", null);
        return draft.getId();
    }

    private void insertInitialVersion(ArticleDraftDO draft, String sourceType, String instruction) {
        articleDraftVersionMapper.insert(ArticleDraftVersionDO.builder()
                .draftId(draft.getId())
                .versionNo(1)
                .sourceType(sourceType)
                .instruction(instruction)
                .title(draft.getTitle())
                .summary(draft.getSummary())
                .content(draft.getContent())
                .adopted(1)
                .build());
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
        var article = articleProjection.find(draft.getId());
        return CreateDraftResponse.builder()
                .draftId(draft.getId())
                .articleId(article == null ? null : article.getId())
                .versionNo(draft.getCurrentVersionNo())
                .reused(true)
                .build();
    }

    @Override
    @Transactional
    public CreateDraftResponse createDraftVersion(CreateDraftVersionRequest request) {
        ArticleDraftDO draft = lockDraft(request.getDraftId());
        if (request.getConfirmationId() != null) {
            if (!StringUtils.hasText(request.getConfirmationId()) || !Objects.equals(request.getUserId(), draft.getUserId())) {
                throw new IllegalArgumentException("草稿不可访问或确认 ID 无效");
            }
            var saved = articleDraftVersionMapper.selectOne(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                    .eq(ArticleDraftVersionDO::getDraftId, draft.getId())
                    .eq(ArticleDraftVersionDO::getConfirmationId, request.getConfirmationId()).last("FOR UPDATE"));
            // 重放已确认的写入，即使随后采用了其他版本，也返回当时的候选版号。
            if (saved != null) {
                return confirmedVersion(saved, request);
            }
        }
        requireBaseVersion(draft, request.getBaseVersionNo());
        return insertCandidate(draft, request);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DraftRepairRunResult startDraftRepair(StartDraftRepairRequest request) {
        if (request == null || request.draftId() == null || request.baseVersionNo() == null
                || !StringUtils.hasText(request.operationId()) || !StringUtils.hasText(request.inputJson())) {
            throw new IllegalArgumentException("修复运行缺少草稿、版本、操作 ID 或输入快照");
        }
        ArticleDraftDO draft = lockDraft(request.draftId());
        ArticleDraftRepairRunDO run = lockRepairRun(request.draftId(), request.operationId());
        if (run != null && (!Objects.equals(run.getBaseVersionNo(), request.baseVersionNo())
                || !Objects.equals(run.getInputJson(), request.inputJson()))) {
            throw new IllegalArgumentException("修复操作 ID 已绑定其他输入");
        }
        if (run != null && run.getResultJson() != null) {
            return repairResult(run);
        }
        requireBaseVersion(draft, request.baseVersionNo());
        if (run == null) {
            run = new ArticleDraftRepairRunDO();
            run.setDraftId(request.draftId());
            run.setBaseVersionNo(request.baseVersionNo());
            run.setOperationId(request.operationId());
            run.setInputJson(request.inputJson());
            repairRuns.insert(run);
        }
        return repairResult(run);
    }

    @Override
    @Transactional
    public DraftRepairRunResult finishDraftRepair(FinishDraftRepairRequest request) {
        if (request == null || request.draftId() == null || !StringUtils.hasText(request.operationId())
                || !StringUtils.hasText(request.resultJson())) {
            throw new IllegalArgumentException("修复运行缺少草稿、操作 ID 或复验结果");
        }
        ArticleDraftDO draft = lockDraft(request.draftId());
        ArticleDraftRepairRunDO run = lockRepairRun(request.draftId(), request.operationId());
        if (run == null) {
            throw new IllegalArgumentException("修复运行不存在");
        }
        if (run.getResultJson() != null) {
            return repairResult(run);
        }
        requireBaseVersion(draft, run.getBaseVersionNo());
        CreateDraftVersionRequest candidate = request.candidate();
        if (candidate != null) {
            if (candidate.getConfirmationId() != null
                    || !Objects.equals(candidate.getDraftId(), run.getDraftId())
                    || !Objects.equals(candidate.getBaseVersionNo(), run.getBaseVersionNo())) {
                throw new IllegalArgumentException("候选的草稿基准必须与修复运行一致");
            }
            run.setCandidateVersionNo(insertCandidate(draft, candidate).getVersionNo());
        }
        run.setResultJson(request.resultJson());
        if (repairRuns.updateById(run) != 1) {
            throw new IllegalStateException("无法提交修复运行结果");
        }
        return repairResult(run);
    }

    @Override
    @Transactional
    public DraftRepairRunResult findCompletedDraftRepair(Integer draftId, Integer userId, Integer baseVersionNo,
                                                        String operationId) {
        var draft = lockDraft(draftId);
        var run = completedRepairRun(draft, userId, baseVersionNo, operationId);
        if (run == null) return null;
        // 保存候选与采用是分开的。共用草稿行锁，核对候选仍是当前版本。
        var candidate = run.getCandidateVersionNo();
        return candidate == null || candidate.equals(draft.getCurrentVersionNo()) ? repairResult(run) : null;
    }

    @Override
    @Transactional
    public DraftRepairRunResult resumeDraftRepairAdoption(ResumeDraftRepairRequest request) {
        if (request == null || request.draftId() == null || request.userId() == null || request.baseVersionNo() == null
                || !StringUtils.hasText(request.operationId())) {
            throw new IllegalArgumentException("缺少续做定点修复所需的审批信息");
        }
        var draft = lockDraft(request.draftId());
        var run = completedRepairRun(draft, request.userId(), request.baseVersionNo(), request.operationId());
        if (run == null) return null;
        var candidate = run.getCandidateVersionNo();
        if (candidate != null && !candidate.equals(draft.getCurrentVersionNo())) {
            if (!Objects.equals(draft.getCurrentVersionNo(), run.getBaseVersionNo())) return null;
            // 重试只采用此审批已保存的候选，在原基准的行锁内完成。
            adoptVersion(draft, candidate, run.getBaseVersionNo());
        }
        return repairResult(run);
    }

    private ArticleDraftRepairRunDO completedRepairRun(ArticleDraftDO draft, Integer userId, Integer baseVersionNo,
                                                      String operationId) {
        if (!Objects.equals(draft.getUserId(), userId)) {
            return null;
        }
        var run = lockRepairRun(draft.getId(), operationId);
        return run != null && run.getResultJson() != null && Objects.equals(run.getBaseVersionNo(), baseVersionNo) ? run : null;
    }

    private ArticleDraftRepairRunDO lockRepairRun(Integer draftId, String operationId) {
        return repairRuns.selectOne(Wrappers.<ArticleDraftRepairRunDO>lambdaQuery()
                .eq(ArticleDraftRepairRunDO::getDraftId, draftId)
                .eq(ArticleDraftRepairRunDO::getOperationId, operationId).last("FOR UPDATE"));
    }

    private CreateDraftResponse confirmedVersion(ArticleDraftVersionDO saved, CreateDraftVersionRequest request) {
        if (!Objects.equals(saved.getBaseVersionNo(), request.getBaseVersionNo())
                || !Objects.equals(saved.getTitle(), request.getTitle())
                || !Objects.equals(saved.getSummary(), request.getSummary())
                || !Objects.equals(saved.getContent(), request.getContent())
                || !Objects.equals(saved.getInstruction(), request.getInstruction())
                || !Objects.equals(saved.getSourceType(), request.getSourceType())) {
            throw new IllegalArgumentException("确认 ID 已绑定其他候选");
        }
        return CreateDraftResponse.builder().draftId(saved.getDraftId())
                .versionNo(saved.getVersionNo()).reused(true).build();
    }

    private DraftRepairRunResult repairResult(ArticleDraftRepairRunDO run) {
        return new DraftRepairRunResult(run.getResultJson(), run.getCandidateVersionNo());
    }

    private CreateDraftResponse insertCandidate(ArticleDraftDO draft, CreateDraftVersionRequest request) {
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
                .confirmationId(request.getConfirmationId())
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
        if (draft == null) throw new IllegalArgumentException("草稿不存在");
        var article = articleProjection.find(draftId);
        if (article != null && article.getStatus() == com.putl.articleservice.enums.ArticleStatus.DELETED) {
            throw new IllegalArgumentException("草稿已删除");
        }
        return DraftDetailDTO.builder()
                .draftId(draft.getId())
                .articleId(article == null ? null : article.getId())
                .userId(draft.getUserId())
                .sourceSessionId(draft.getSourceSessionId())
                .sourcePlanVersion(draft.getSourcePlanVersion())
                .title(draft.getTitle())
                .summary(draft.getSummary())
                .content(draft.getContent())
                .currentVersionNo(draft.getCurrentVersionNo())
                .status(article == null ? draft.getStatus() : article.getStatus().name())
                .build();
    }

    @Override
    @Transactional
    public void adoptVersion(DraftVersionAdoptRequest request) {
        ArticleDraftDO draft = lockDraft(request.getDraftId());
        adoptVersion(draft, request.getVersionNo(), request.getBaseVersionNo());
    }

    private void adoptVersion(ArticleDraftDO draft, Integer versionNo, Integer baseVersionNo) {
        ArticleDraftVersionDO version = articleDraftVersionMapper.selectOne(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                .eq(ArticleDraftVersionDO::getDraftId, draft.getId())
                .eq(ArticleDraftVersionDO::getVersionNo, versionNo));
        if (version == null || version.getBaseVersionNo() == null
                || !Objects.equals(version.getBaseVersionNo(), baseVersionNo)) {
            throw new IllegalArgumentException("候选不存在或基准版本不匹配");
        }
        if (Objects.equals(draft.getCurrentVersionNo(), version.getVersionNo())) {
            return;
        }
        requireBaseVersion(draft, version.getBaseVersionNo());

        articleProjection.updateDraft(draft.getId(), version.getTitle(), version.getSummary(), version.getContent());
        promote(draft.getId(), version);
    }

    @Override
    @Transactional
    public boolean matchesCurrentConfirmation(Integer draftId, Integer userId, Integer baseVersionNo,
                                              Integer versionNo, String confirmationId) {
        // 与采用和编辑保存共用草稿行锁，保证当前版号与候选采用状态来自同一次检查。
        var draft = lockDraft(draftId);
        if (!Objects.equals(draft.getUserId(), userId) || !Objects.equals(draft.getCurrentVersionNo(), versionNo)) {
            return false;
        }
        return articleDraftVersionMapper.selectCount(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                .eq(ArticleDraftVersionDO::getDraftId, draftId)
                .eq(ArticleDraftVersionDO::getVersionNo, versionNo)
                .eq(ArticleDraftVersionDO::getBaseVersionNo, baseVersionNo)
                .eq(ArticleDraftVersionDO::getConfirmationId, confirmationId)
                .eq(ArticleDraftVersionDO::getAdopted, 1)) > 0;
    }

    @Override
    public Integer currentVersion(Integer draftId) {
        var draft = articleDraftMapper.selectById(draftId);
        return draft == null ? null : draft.getCurrentVersionNo();
    }

    @Override
    @Transactional
    public void lockWorkspaceVersion(Integer draftId, Integer userId, Integer version) {
        requireBaseVersion(lockOwnedDraft(draftId, userId), version);
    }

    private ArticleDraftDO lockOwnedDraft(Integer draftId, Integer userId) {
        var draft = lockDraft(draftId);
        if (!Objects.equals(draft.getUserId(), userId)) throw new IllegalArgumentException("草稿不可访问");
        return draft;
    }

    @Override
    @Transactional
    public Integer saveEditorVersion(Integer draftId, Integer userId, Integer baseVersion, String title, String summary, String content) {
        var draft = lockOwnedDraft(draftId, userId);
        requireBaseVersion(draft, baseVersion);
        return saveEditorVersion(draft, title, summary, content);
    }

    @Override
    @Transactional
    public void renameEditorVersion(Integer draftId, Integer userId, Integer baseVersion, String title) {
        var draft = lockOwnedDraft(draftId, userId);
        if (baseVersion != null) requireBaseVersion(draft, baseVersion);
        // 文章表的摘要可能被截短，改名必须保留工作稿中的完整摘要和正文。
        saveEditorVersion(draft, title, draft.getSummary(), draft.getContent());
    }

    private Integer saveEditorVersion(ArticleDraftDO draft, String title, String summary, String content) {
        var draftId = draft.getId();
        var baseVersion = draft.getCurrentVersionNo();
        if (Objects.equals(draft.getTitle(), title) && Objects.equals(draft.getSummary(), summary)
                && Objects.equals(draft.getContent(), content)) return baseVersion;
        var request = new CreateDraftVersionRequest();
        request.setDraftId(draftId);
        request.setBaseVersionNo(baseVersion);
        request.setSourceType("USER_EDIT");
        request.setTitle(title);
        request.setSummary(summary);
        request.setContent(content);
        int version = insertCandidate(draft, request).getVersionNo();
        var saved = articleDraftVersionMapper.selectOne(Wrappers.<ArticleDraftVersionDO>lambdaQuery()
                .eq(ArticleDraftVersionDO::getDraftId, draftId).eq(ArticleDraftVersionDO::getVersionNo, version));
        promote(draftId, saved);
        return version;
    }

    private void promote(Integer draftId, ArticleDraftVersionDO version) {
        articleDraftVersionMapper.update(ArticleDraftVersionDO.builder().adopted(0).build(),
                Wrappers.<ArticleDraftVersionDO>lambdaUpdate()
                        .eq(ArticleDraftVersionDO::getDraftId, draftId)
                        .eq(ArticleDraftVersionDO::getAdopted, 1));
        articleDraftVersionMapper.updateById(ArticleDraftVersionDO.builder()
                .id(version.getId())
                .adopted(1)
                .build());

        articleDraftMapper.updateById(ArticleDraftDO.builder()
                .id(draftId)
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
