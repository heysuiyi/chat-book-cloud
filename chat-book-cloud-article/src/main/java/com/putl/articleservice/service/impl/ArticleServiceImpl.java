package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.ArticleCommandResult;
import com.putl.articleservice.controller.vo.ArticleReviewContentVO;
import com.putl.articleservice.controller.vo.ArticleReviewResultVO;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleItem;
import com.putl.articleservice.api.dto.WorkspaceArticlePage;
import com.putl.articleservice.enums.ArticleReviewAction;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import com.putl.articleservice.mapper.entity.ArticleReviewLogDO;
import com.putl.articleservice.service.ArticleTagService;
import com.putl.articleservice.service.ArticleService;
import com.putl.articleservice.service.DraftService;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.SystemTagService;
import com.putl.articleservice.utils.PageResult;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.interactionservice.api.dto.UserFootListVO;
import com.putl.interactionservice.api.dto.UserFootVO;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.BeanUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleServiceImpl extends BaseAbstractArticle implements ArticleService {
    private static final boolean REVIEW_REQUIRED = true;
    private static final List<ArticleStatus> WORKSPACE_STATUSES = List.of(ArticleStatus.DRAFT,
            ArticleStatus.PENDING_REVIEW, ArticleStatus.PUBLISHED, ArticleStatus.UNPUBLISHED);
    private static final Set<String> VALID_ARTICLE_TYPES = Set.of("ORIGINAL", "REPRINT", "TRANSLATION");
    private static final Set<String> VALID_CREATION_STATEMENTS = Set.of("PERSONAL_VIEW", "NETWORK_SOURCE", "AI_ASSISTED");

    private final ArticleMapper articleMapper;
    private final ArticleInfoMapper articleInfoMapper;
    private final ArticleReviewLogMapper articleReviewLogMapper;
    private final InteractionClient interactionClient;
    private final UserClient userClient;
    private final ArticleTagService articleTagService;
    private final AuthorTagService authorTagService;
    private final SystemTagService systemTagService;
    private final DraftService workspaceDrafts;

    @Override
    @Transactional
    public String changeWorkspaceArticle(WorkspaceArticleCommand command) {
        workspaceDrafts.lockWorkspaceVersion(command.draftId(), command.userId(), command.version());
        var article = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, command.articleId()).last("FOR UPDATE"));
        if (article == null || !Objects.equals(article.getWorkspaceDraftId(), command.draftId())
                || !Objects.equals(article.getUserId(), command.userId()) || command.action() == null) {
            throw new IllegalArgumentException("文章与当前授权不匹配");
        }
        String approvalId = command.approvalId() != null
                ? UUID.fromString(command.approvalId()).toString() : null;
        if (approvalId != null) {
            var recorded = articleMapper.findPublicationReceipt(command.articleId(), command.draftId(),
                    command.userId(), command.version(), approvalId);
            if (recorded != null) {
                if (!matchesPublicationAction(recorded, command.action())) {
                    throw new IllegalArgumentException("该审批已用于其他文章状态操作");
                }
                return recorded;
            }
        }
        var expected = command.action() == WorkspaceArticleCommand.Action.UNPUBLISH ? ArticleStatus.PUBLISHED : ArticleStatus.DRAFT;
        if (article.getStatus() != expected && !(command.action() == WorkspaceArticleCommand.Action.PUBLISH
                && article.getStatus() == ArticleStatus.UNPUBLISHED)) {
            throw new IllegalArgumentException("文章状态已变化，请重新发起操作");
        }
        if (command.action() == WorkspaceArticleCommand.Action.PUBLISH) {
            requireNoActiveModeration(article);
        }
        var target = switch (command.action()) {
            case PUBLISH -> validateStoredPublication(article);
            case UNPUBLISH -> ArticleStatus.UNPUBLISHED;
            case DELETE_DRAFT -> ArticleStatus.DELETED;
        };
        LocalDateTime changedAt = LocalDateTime.now();
        int changed = articleMapper.updateById(ArticleDO.builder()
                .id(article.getId()).status(target).updateTime(changedAt)
                .firstPublishedAt(firstPublicationTimeToWrite(article, target, changedAt))
                .build());
        if (changed != 1) throw new IllegalStateException("文章状态保存失败");
        if (approvalId != null) {
            // 状态变更与审批回执一起提交，供同一审批核对。
            articleMapper.recordPublication(command.articleId(), command.draftId(), command.userId(),
                    command.version(), approvalId, target.name());
        }
        return target.name();
    }

    @Override
    public String findPublicationReceipt(Integer articleId, Integer draftId, Integer userId, Integer version,
                                         String approvalId, WorkspaceArticleCommand.Action action) {
        String recorded = articleMapper.findPublicationReceipt(
                articleId, draftId, userId, version, UUID.fromString(approvalId).toString());
        return matchesPublicationAction(recorded, action) ? recorded : null;
    }

    private boolean matchesPublicationAction(String status, WorkspaceArticleCommand.Action action) {
        // 各动作的成功状态互不重叠，旧回执沿用相同的匹配规则。
        return switch (action) {
            case PUBLISH -> ArticleStatus.PENDING_REVIEW.name().equals(status) || ArticleStatus.PUBLISHED.name().equals(status);
            case UNPUBLISH -> ArticleStatus.UNPUBLISHED.name().equals(status);
            case DELETE_DRAFT -> ArticleStatus.DELETED.name().equals(status);
        };
    }

    private static WorkspaceArticleItem workspaceItem(ArticleDO article) {
        return new WorkspaceArticleItem(article.getId(), article.getTitle(), article.getStatus().name());
    }

    @Override
    @Transactional(readOnly = true)
    public WorkspaceArticlePage pageWorkspaceArticles(Integer userId, Integer pageNo, Integer pageSize, String keyword,
                                                     List<Integer> matchingArticleIds) {
        requireWorkspaceUser(userId);
        int number = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 12 : Math.min(pageSize, 50);
        var page = articleMapper.selectPage(new Page<>(number, size), Wrappers.<ArticleDO>lambdaQuery()
                .select(ArticleDO::getId, ArticleDO::getTitle, ArticleDO::getStatus)
                .eq(ArticleDO::getUserId, userId)
                .isNull(ArticleDO::getModerationId)
                .in(ArticleDO::getStatus, WORKSPACE_STATUSES)
                .and(StringUtils.hasText(keyword), search -> {
                    search.like(ArticleDO::getTitle, keyword.trim());
                    if (matchingArticleIds != null && !matchingArticleIds.isEmpty()) {
                        search.or().in(ArticleDO::getId, matchingArticleIds);
                    }
                })
                .orderByDesc(ArticleDO::getUpdateTime, ArticleDO::getId));
        var items = page.getRecords().stream().map(ArticleServiceImpl::workspaceItem).toList();
        return new WorkspaceArticlePage(items, page.getTotal());
    }

    @Override
    @Transactional(readOnly = true)
    public DraftDetailDTO getWorkspaceArticle(Integer userId, Integer articleId) {
        requireWorkspaceUser(userId);
        var article = articleId == null || articleId < 1 ? null : articleMapper.selectById(articleId);
        if (article == null || !articleId.equals(article.getId()) || !userId.equals(article.getUserId()) || article.getModerationId() != null
                || article.getStatus() == null || !WORKSPACE_STATUSES.contains(article.getStatus())) {
            throw new ArticleNotFoundException("文章不存在或无权访问该工作区");
        }
        Integer draftId = article.getWorkspaceDraftId();
        if (draftId == null) {
            // 旧文首次保存时才建立版本历史，浏览工作区不创建草稿或会话。
            var info = findArticleInfo(articleId);
            if (info == null || info.getContent() == null || !articleId.equals(info.getArticleId()) || !userId.equals(info.getUserId())) {
                throw new BusinessException(409, "文章正文暂不可用，请刷新后重试");
            }
            return DraftDetailDTO.builder()
                    .articleId(articleId).userId(userId).status(article.getStatus().name())
                    .title(article.getTitle()).summary(article.getAbstractText()).content(info.getContent()).build();
        }

        DraftDetailDTO draft;
        try {
            draft = workspaceDrafts.getDraftDetail(draftId);
        } catch (IllegalArgumentException unavailable) {
            throw new BusinessException(409, "文章关联的工作稿暂不可用，请刷新后重试");
        }
        if (draft == null || draftId < 1 || !draftId.equals(draft.getDraftId()) || !articleId.equals(draft.getArticleId())
                || !userId.equals(draft.getUserId()) || !article.getStatus().name().equals(draft.getStatus())
                || draft.getCurrentVersionNo() == null || draft.getCurrentVersionNo() < 1) {
            throw new BusinessException(409, "文章与工作稿信息不一致，请刷新后重试");
        }
        return draft;
    }

    private static void requireWorkspaceUser(Integer userId) {
        String caller = UserContext.getUserId();
        if (userId == null || userId < 1 || !userId.toString().equals(caller)) {
            throw new BusinessException(403, "无权访问文章工作区");
        }
    }

    @Override
    @Transactional
    public void transitionOwnedArticle(Integer articleId, boolean deleteDraft) {
        var article = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, articleId).last("FOR UPDATE"));
        var expected = deleteDraft ? ArticleStatus.DRAFT : ArticleStatus.PUBLISHED;
        if (article == null || article.getStatus() != expected) {
            throw new BusinessException(409, "文章状态已变化，请刷新后重试");
        }
        validateOwnership(article);
        var target = deleteDraft ? ArticleStatus.DELETED : ArticleStatus.UNPUBLISHED;
        articleMapper.updateById(ArticleDO.builder().id(articleId).status(target).updateTime(LocalDateTime.now()).build());
    }

    @Override
    @Transactional
    public void republishOwnedArticle(Integer articleId) {
        var article = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, articleId).last("FOR UPDATE"));
        if (article == null || article.getStatus() != ArticleStatus.UNPUBLISHED) {
            throw new BusinessException(409, "文章状态已变化，请刷新后重试");
        }
        validateOwnership(article);
        requireNoActiveModeration(article);
        var target = validateStoredPublication(article);
        LocalDateTime changedAt = LocalDateTime.now();
        articleMapper.updateById(ArticleDO.builder().id(articleId).status(target).updateTime(changedAt)
                .firstPublishedAt(firstPublicationTimeToWrite(article, target, changedAt)).build());
    }

    private ArticleStatus validateStoredPublication(ArticleDO article) {
        var metadata = ArticleVO.builder().articleType(article.getArticleType())
                .creationStatements(parseCreationStatements(article.getCreationStatement()))
                .authorTags(authorTagService.getArticleAuthorTags(article.getId())).build();
        validateArticleCommand(metadata, ArticleStatus.PENDING_REVIEW);
        return REVIEW_REQUIRED ? ArticleStatus.PENDING_REVIEW : ArticleStatus.PUBLISHED;
    }

    @Override
    @Transactional(readOnly = true)
    public ArticleVO getArticleInfo(Integer articleId) {
        ArticleDO articleDO = articleMapper.selectById(articleId);
        if (articleDO == null || articleDO.getStatus() == ArticleStatus.DELETED) {
            return null;
        }
        if (!canAccess(articleDO)) {
            throw new BusinessException(403, "文章暂不可见");
        }

        ArticleVO articleVO = BeanUtil.toBean(articleDO, ArticleVO.class);
        if (isOwner(articleDO)) {
            articleVO.setUpdatedAt(articleDO.getUpdateTime());
            if (articleDO.getWorkspaceDraftId() != null) {
                articleVO.setCurrentVersionNo(workspaceDrafts.currentVersion(articleDO.getWorkspaceDraftId()));
            }
        }
        articleVO.setCreationStatements(parseCreationStatements(articleDO.getCreationStatement()));

        ArticleInfoDO articleInfoDO = findArticleInfo(articleId);
        if (articleInfoDO != null) {
            articleVO.setContent(articleInfoDO.getContent());
            articleVO.setContentFormat(articleInfoDO.getContentFormat());
            if ((articleVO.getUserName() == null || articleVO.getUserName().isBlank()) && articleInfoDO.getUserName() != null) {
                articleVO.setUserName(articleInfoDO.getUserName());
            }
        }

        UserResult author = queryUser(articleDO.getUserId(), "查询作者实时信息失败，回退快照");
        if (author != null) {
            if (author.getUsername() != null && !author.getUsername().isBlank()) {
                articleVO.setUserName(author.getUsername());
            }
            articleVO.setAuthorAvatar(author.getPhoto());
        }

        articleVO.setAuthorTags(authorTagService.getArticleAuthorTags(articleId));
        articleVO.setSystemTags(systemTagService.getArticleSystemTags(articleId));
        fillInteractionState(articleId, articleVO);
        return articleVO;
    }

    @Override
    @Transactional(readOnly = true)
    public ArticleVO getArticleDetail(Integer articleId) {
        return getArticleInfo(articleId);
    }

    @Override
    @Transactional(readOnly = true)
    public ArticleReviewContentVO getReviewContent(Integer articleId) {
        requirePendingReviewArticle(articleId, articleMapper.selectById(articleId), "文章当前不在待审核状态，请刷新审核队列");
        ArticleInfoDO info = findArticleInfo(articleId);
        return info == null
                ? new ArticleReviewContentVO(null, null)
                : new ArticleReviewContentVO(info.getContent(), info.getContentFormat());
    }

    private ArticleInfoDO findArticleInfo(Integer articleId) {
        return articleInfoMapper.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleId));
    }

    @Override
    @Transactional
    public ArticleCommandResult saveDraft(ArticleVO articleVO) {
        return upsertArticle(articleVO, ArticleStatus.DRAFT);
    }

    @Override
    @Transactional
    public ArticleCommandResult renameArticle(Integer articleId, String title, String originalTitle, Integer currentVersionNo) {
        if (articleId == null || articleId <= 0) throw new BusinessException(400, "请选择文章");
        String name = Objects.toString(title, "").strip();
        if (name.isEmpty() || name.length() > 48) throw new BusinessException(400, "请输入 1 至 48 个字符的文章标题");
        ArticleDO existing = editableArticle(articleId);
        if (!Objects.toString(existing.getTitle(), "").equals(Objects.toString(originalTitle, ""))) {
            throw new BusinessException(409, "文章标题已更改，请刷新后重试");
        }
        Integer draftId = existing.getWorkspaceDraftId();
        if (name.equals(existing.getTitle())) {
            var current = commandResult(existing);
            Integer version = draftId == null ? Integer.valueOf(0) : current.getCurrentVersionNo();
            if (currentVersionNo != null && !currentVersionNo.equals(version)) {
                throw new BusinessException(409, "工作稿已变化，请刷新后重试");
            }
            return current;
        }
        if (draftId != null) {
            // 与画布保存、候选采用保持同一锁顺序，先锁工作稿，再锁文章。
            try {
                workspaceDrafts.renameEditorVersion(draftId, existing.getUserId(), currentVersionNo, name);
            } catch (IllegalArgumentException conflict) {
                throw new BusinessException(409, "工作稿已变化，请刷新后重试");
            }
        } else if (currentVersionNo != null && currentVersionNo != 0) {
            throw new BusinessException(409, "工作稿已变化，请刷新后重试");
        }
        ArticleDO locked = lockEditableArticle(existing);
        if (!Objects.equals(existing.getTitle(), locked.getTitle())) {
            throw new BusinessException(409, "文章标题已更改，请刷新后重试");
        }
        ArticleInfoDO info = lockArticleInfo(articleId);
        if (info == null || !locked.getUserId().equals(info.getUserId()) || info.getContent() == null) {
            throw new BusinessException(409, "文章正文暂不可用，请刷新后重试");
        }
        if (draftId == null) {
            draftId = workspaceDrafts.createEditorHistory(locked.getUserId(), locked.getTitle(), locked.getAbstractText(), info.getContent());
            workspaceDrafts.renameEditorVersion(draftId, locked.getUserId(), 1, name);
        }
        var changedAt = LocalDateTime.now();
        articleMapper.updateById(ArticleDO.builder().id(articleId).workspaceDraftId(draftId).title(name).updateTime(changedAt).build());
        articleInfoMapper.updateById(ArticleInfoDO.builder().id(info.getId()).title(name).updateTime(changedAt).build());
        return commandResult(articleMapper.selectById(articleId));
    }

    @Override
    @Transactional
    public ArticleCommandResult publish(ArticleVO articleVO) {
        return upsertArticle(articleVO, REVIEW_REQUIRED ? ArticleStatus.PENDING_REVIEW : ArticleStatus.PUBLISHED);
    }

    @Override
    public PageResult<ArticleVO> queryPage(Integer pageNum, Integer pageSize) {
        Page<ArticleDO> page = new Page<>(pageNum, pageSize);
        Page<ArticleDO> articleDOPage = articleMapper.selectPage(page, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
        List<ArticleVO> articleVOS = BeanUtil.toBean(articleDOPage.getRecords(), ArticleVO.class);
        Map<Integer, List<String>> authorTagMap = authorTagService.getArticleAuthorTagMap(
                articleDOPage.getRecords().stream().map(ArticleDO::getId).toList()
        );
        Map<Integer, List<String>> systemTagMap = systemTagService.getArticleSystemTagMap(
                articleDOPage.getRecords().stream().map(ArticleDO::getId).toList()
        );
        for (int i = 0; i < articleVOS.size(); i++) {
            Integer articleId = articleDOPage.getRecords().get(i).getId();
            articleVOS.get(i).setCreationStatements(parseCreationStatements(articleDOPage.getRecords().get(i).getCreationStatement()));
            articleVOS.get(i).setAuthorTags(authorTagMap.get(articleId));
            articleVOS.get(i).setSystemTags(systemTagMap.get(articleId));
        }
        return new PageResult<>(articleVOS, articleDOPage.getTotal());
    }

    @Override
    @Transactional
    public void addArticle(ArticleVO articleVO) {
        saveDraft(articleVO);
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", key = "#articleVO.id")
    public void updateArticle(ArticleVO articleVO) {
        saveDraft(articleVO);
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", key = "#articleId")
    public void deleteArticle(Integer articleId) {
        updateArticleStatus(articleId, ArticleStatus.DELETED);
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", allEntries = true)
    public void deleteArticleBatch(Integer[] articleIds) {
        for (Integer articleId : articleIds) {
            updateArticleStatus(articleId, ArticleStatus.DELETED);
        }
    }

    @Override
    @Transactional
    public void updateArticleStatus(Integer articleId, ArticleStatus status) {
        ArticleDO articleDO = articleMapper.selectById(articleId);
        if (articleDO == null) {
            throw new ArticleNotFoundException(articleId);
        }
        validateOwnership(articleDO);
        articleMapper.updateById(ArticleDO.builder()
                .id(articleId)
                .status(status)
                .build());
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", key = "#articleId")
    public ArticleReviewResultVO approveArticle(Integer articleId) {
        return reviewArticleInternal(articleId, ArticleReviewAction.APPROVE, null, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", key = "#articleId")
    public ArticleReviewResultVO rejectArticle(Integer articleId, String reason) {
        return reviewArticleInternal(articleId, ArticleReviewAction.REJECT, reason, null);
    }

    @Override
    @Transactional
    @CacheEvict(value = "articleCache", allEntries = true)
    public List<ArticleReviewResultVO> batchReviewArticles(List<Integer> articleIds, ArticleReviewAction action, String reason) {
        if (articleIds == null || articleIds.isEmpty()) {
            throw new BusinessException(400, "待审核文章列表不能为空");
        }
        if (action == null) {
            throw new BusinessException(400, "审核动作不能为空");
        }

        Set<Integer> deduplicatedIds = new LinkedHashSet<>(articleIds);
        String batchId = deduplicatedIds.size() > 1 ? UUID.randomUUID().toString() : null;
        List<ArticleReviewResultVO> results = new ArrayList<>(deduplicatedIds.size());

        for (Integer articleId : deduplicatedIds) {
            results.add(reviewArticleInternal(articleId, action, reason, batchId));
        }

        return results;
    }

    private ArticleCommandResult upsertArticle(ArticleVO command, ArticleStatus targetStatus) {
        Integer currentUserId = currentUserId();
        UserResult currentUser = queryCurrentUser(currentUserId);
        String usernameSnapshot = currentUser != null ? currentUser.getUsername() : command.getUserName();
        validateArticleCommand(command, targetStatus);

        ArticleDO savedArticle;
        if (command.getId() == null) {
            savedArticle = createArticle(command, currentUserId, usernameSnapshot, targetStatus);
        } else {
            savedArticle = updateExistingArticle(command, currentUserId, usernameSnapshot, targetStatus);
        }

        return commandResult(savedArticle);
    }

    private ArticleCommandResult commandResult(ArticleDO savedArticle) {
        return ArticleCommandResult.builder()
                .articleId(savedArticle.getId())
                .currentVersionNo(savedArticle.getWorkspaceDraftId() == null ? null :
                        workspaceDrafts.currentVersion(savedArticle.getWorkspaceDraftId()))
                .status(savedArticle.getStatus())
                .updatedAt(savedArticle.getUpdateTime())
                .build();
    }

    private ArticleDO createArticle(ArticleVO command, Integer currentUserId, String usernameSnapshot, ArticleStatus targetStatus) {
        Integer draftId = workspaceDrafts.createEditorHistory(currentUserId, command.getTitle(), command.getAbstractText(), command.getContent());
        ArticleDO articleDO = ArticleDO.builder()
                .workspaceDraftId(draftId)
                .userId(currentUserId)
                .userName(usernameSnapshot)
                .title(command.getTitle())
                .cover(command.getCover())
                .category(normalizeCategory(command.getCategory()))
                .contentType(command.getContentType())
                .abstractText(command.getAbstractText())
                .articleType(normalizeArticleType(command.getArticleType()))
                .creationStatement(joinCreationStatements(command.getCreationStatements()))
                .status(targetStatus)
                .firstPublishedAt(firstPublicationTimeToWrite(null, targetStatus, LocalDateTime.now()))
                .build();
        articleMapper.insert(articleDO);
        upsertArticleInfo(articleDO, command.getContent(), usernameSnapshot, command.getContentFormat());
        articleTagService.replaceArticleTags(articleDO.getId(), currentUserId, command.getAuthorTags());
        return articleMapper.selectById(articleDO.getId());
    }

    private ArticleDO editableArticle(Integer articleId) {
        ArticleDO existing = articleMapper.selectById(articleId);
        if (existing == null || existing.getStatus() == ArticleStatus.DELETED) {
            throw new ArticleNotFoundException(articleId);
        }
        validateOwnership(existing);
        requireEditableArticle(existing);
        return existing;
    }

    private ArticleDO lockEditableArticle(ArticleDO existing) {
        ArticleDO locked = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, existing.getId()).last("FOR UPDATE"));
        if (locked == null || !Objects.equals(locked.getWorkspaceDraftId(), existing.getWorkspaceDraftId())
                || locked.getStatus() != existing.getStatus()) {
            throw new BusinessException(409, "文章状态已变化，请刷新后重试");
        }
        validateOwnership(locked);
        requireEditableArticle(locked);
        return locked;
    }

    private ArticleInfoDO lockArticleInfo(Integer articleId) {
        return articleInfoMapper.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleId).last("FOR UPDATE"));
    }

    private ArticleDO updateExistingArticle(ArticleVO command, Integer currentUserId, String usernameSnapshot, ArticleStatus targetStatus) {
        ArticleDO existing = editableArticle(command.getId());
        validateOptimisticLock(existing, command);
        Integer workspaceDraftId = existing.getWorkspaceDraftId();
        if (workspaceDraftId != null) {
            // 与候选采用流程保持相同的锁顺序，先锁工作稿，再锁文章。
            workspaceDrafts.saveEditorVersion(workspaceDraftId, currentUserId, command.getCurrentVersionNo(),
                    command.getTitle(), command.getAbstractText(), command.getContent());
        }
        ArticleDO locked = lockEditableArticle(existing);
        validateOptimisticLock(locked, command);
        if (workspaceDraftId == null) {
            var previous = lockArticleInfo(locked.getId());
            workspaceDraftId = workspaceDrafts.createEditorHistory(currentUserId, locked.getTitle(), locked.getAbstractText(),
                    previous == null ? "" : previous.getContent());
            workspaceDrafts.saveEditorVersion(workspaceDraftId, currentUserId, 1,
                    command.getTitle(), command.getAbstractText(), command.getContent());
        }

        LocalDateTime changedAt = LocalDateTime.now();
        ArticleDO articleDO = ArticleDO.builder()
                .id(existing.getId())
                .workspaceDraftId(workspaceDraftId)
                .userId(currentUserId)
                .userName(usernameSnapshot != null ? usernameSnapshot : existing.getUserName())
                .title(command.getTitle())
                .cover(command.getCover())
                .category(normalizeCategory(command.getCategory()))
                .contentType(command.getContentType())
                .abstractText(command.getAbstractText())
                .articleType(normalizeArticleType(command.getArticleType()))
                .creationStatement(joinCreationStatements(command.getCreationStatements()))
                .status(targetStatus == ArticleStatus.DRAFT && existing.getStatus() == ArticleStatus.UNPUBLISHED
                        ? ArticleStatus.UNPUBLISHED : targetStatus)
                .updateTime(changedAt)
                .firstPublishedAt(firstPublicationTimeToWrite(locked, targetStatus, changedAt))
                .build();
        articleMapper.updateById(articleDO);
        upsertArticleInfo(articleMapper.selectById(existing.getId()), command.getContent(), articleDO.getUserName(), command.getContentFormat());
        articleTagService.replaceArticleTags(existing.getId(), currentUserId, command.getAuthorTags());
        return articleMapper.selectById(existing.getId());
    }

    private void upsertArticleInfo(ArticleDO articleDO, String content, String usernameSnapshot, String contentFormat) {
        String format = "MARKDOWN".equals(contentFormat) ? "MARKDOWN" : "HTML";
        String authorName = usernameSnapshot == null ? articleDO.getUserName() : usernameSnapshot;
        ArticleInfoDO articleInfoDO = articleInfoMapper.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                .eq(ArticleInfoDO::getArticleId, articleDO.getId()));
        if (articleInfoDO == null) {
            articleInfoMapper.insert(ArticleInfoDO.builder()
                    .articleId(articleDO.getId())
                    .userId(articleDO.getUserId())
                    .userName(authorName)
                    .title(articleDO.getTitle())
                    .content(content == null ? "" : content)
                    .contentFormat(format)
                    .build());
            return;
        }

        articleInfoDO.setUserId(articleDO.getUserId());
        articleInfoDO.setUserName(authorName);
        articleInfoDO.setTitle(articleDO.getTitle());
        if (content != null) {
            articleInfoDO.setContent(content);
            articleInfoDO.setContentFormat(format);
        }
        articleInfoMapper.updateById(articleInfoDO);
    }

    private void fillInteractionState(Integer articleId, ArticleVO articleVO) {
        try {
            String currentUserIdStr = UserContext.getUserId();
            Integer currentUserId = currentUserIdStr != null ? Integer.valueOf(currentUserIdStr) : null;

            UserFootListVO stat = interactionClient.getUserFootList(articleId);
            if (stat != null) {
                articleVO.setViewCount(stat.getViewCount());
            } else {
                articleVO.setViewCount(0L);
            }

            if (currentUserId != null && currentUserId > 0) {
                UserFootVO userFoot = interactionClient.getUserFoot(articleId, currentUserId);
                if (userFoot != null) {
                    articleVO.setPraiseStat(userFoot.getPraiseStat() != null ? userFoot.getPraiseStat() : 0);
                    articleVO.setCollectStat(userFoot.getCollectStat() != null ? userFoot.getCollectStat() : 0);
                }
            } else {
                articleVO.setPraiseStat(0);
                articleVO.setCollectStat(0);
            }
        } catch (Exception e) {
            articleVO.setViewCount(0L);
            articleVO.setPraiseStat(0);
            articleVO.setCollectStat(0);
            log.error("获取互动信息失败: articleId={}", articleId, e);
        }
    }

    private void validateArticleCommand(ArticleVO command, ArticleStatus targetStatus) {
        if (targetStatus == ArticleStatus.DRAFT) {
            return;
        }
        if (command == null) {
            throw new BusinessException(400, "文章内容不能为空");
        }
        if (command.getAuthorTags() == null || command.getAuthorTags().isEmpty()) {
            throw new BusinessException(400, "作者标签不能为空");
        }

        String articleType = normalizeArticleType(command.getArticleType());
        if (!StringUtils.hasText(articleType)) {
            throw new BusinessException(400, "文章类型不能为空");
        }
        if (!VALID_ARTICLE_TYPES.contains(articleType)) {
            throw new BusinessException(400, "文章类型不合法");
        }

        List<String> creationStatements = parseCreationStatements(joinCreationStatements(command.getCreationStatements()));
        if (creationStatements.contains("NETWORK_SOURCE")
                && "ORIGINAL".equals(articleType)
                && creationStatements.size() == 1) {
            throw new BusinessException(400, "原创文章不能仅声明网络来源");
        }
        if (!"ORIGINAL".equals(articleType) && !creationStatements.contains("NETWORK_SOURCE")) {
            throw new BusinessException(400, "转载或翻译文章必须声明网络来源");
        }
    }

    private Integer normalizeCategory(Integer category) {
        return category == null ? 4 : category;
    }

    private String normalizeArticleType(String articleType) {
        return articleType == null ? "" : articleType.trim().toUpperCase();
    }

    private String joinCreationStatements(List<String> creationStatements) {
        if (creationStatements == null || creationStatements.isEmpty()) {
            return "";
        }
        return creationStatements.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .map(String::toUpperCase)
                .filter(VALID_CREATION_STATEMENTS::contains)
                .distinct()
                .collect(Collectors.joining(","));
    }

    private List<String> parseCreationStatements(String creationStatement) {
        if (!StringUtils.hasText(creationStatement)) {
            return new ArrayList<>();
        }
        return Arrays.stream(creationStatement.split(","))
                .filter(StringUtils::hasText)
                .map(String::trim)
                .map(String::toUpperCase)
                .filter(VALID_CREATION_STATEMENTS::contains)
                .distinct()
                .toList();
    }

    private UserResult queryUser(Integer userId, String failLogMessage) {
        if (userId == null) {
            return null;
        }
        try {
            CommonResult<UserResult> response = userClient.getUserById(userId);
            if (response != null) {
                return response.getData();
            }
        } catch (Exception e) {
            log.warn("{}: userId={}", failLogMessage, userId, e);
        }
        return null;
    }

    private UserResult queryCurrentUser(Integer currentUserId) {
        return queryUser(currentUserId, "查询当前用户失败，继续使用快照字段");
    }

    private void validateOwnership(ArticleDO articleDO) {
        Integer currentUserId = currentUserId();
        if (!currentUserId.equals(articleDO.getUserId())) {
            throw new BusinessException(403, "无权修改他人文章");
        }
    }

    private boolean canAccess(ArticleDO articleDO) {
        return articleDO.isPubliclyVisible() || isOwner(articleDO);
    }

    private static void requireNoActiveModeration(ArticleDO article) {
        if (article.getModerationId() != null) {
            throw new BusinessException(409, "文章处于治理下架状态，请查看处置通知");
        }
    }

    private static void requireEditableArticle(ArticleDO article) {
        requireNoActiveModeration(article);
        if (article.getStatus() != ArticleStatus.DRAFT && article.getStatus() != ArticleStatus.UNPUBLISHED) {
            throw new BusinessException(409, "请先撤回文章或等待审核完成");
        }
    }

    private boolean isOwner(ArticleDO articleDO) {
        String currentUserId = UserContext.getUserId();
        return currentUserId != null && Integer.valueOf(currentUserId).equals(articleDO.getUserId());
    }

    private void validateOptimisticLock(ArticleDO existing, ArticleVO command) {
        if (command.getUpdatedAt() == null || existing.getUpdateTime() == null) {
            return;
        }
        if (!existing.getUpdateTime().equals(command.getUpdatedAt())) {
            throw new BusinessException(409, "内容已被更新，请刷新后重试");
        }
    }

    private Integer currentUserId() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            throw new IllegalStateException("用户信息未找到，请重新登录");
        }
        return Integer.valueOf(userId);
    }

    private void requirePendingReviewArticle(Integer articleId, ArticleDO articleDO, String statusError) {
        if (articleDO == null || articleDO.getStatus() == ArticleStatus.DELETED) {
            throw new ArticleNotFoundException(articleId);
        }
        if (articleDO.getStatus() != ArticleStatus.PENDING_REVIEW) {
            throw new BusinessException(409, statusError);
        }
    }

    private LocalDateTime firstPublicationTimeToWrite(ArticleDO article, ArticleStatus target, LocalDateTime changedAt) {
        if (target == ArticleStatus.PUBLISHED
                && (article == null || (article.getFirstPublishedAt() == null && article.getModerationId() == null))) {
            return changedAt;
        }
        return null;
    }

    private ArticleReviewResultVO reviewArticleInternal(Integer articleId, ArticleReviewAction action, String reason, String batchId) {
        ArticleDO articleDO = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getId, articleId).last("FOR UPDATE"));
        requirePendingReviewArticle(articleId, articleDO, "文章当前不在待审核状态，无法重复审核");
        String normalizedReason = normalizeReviewReason(action, reason);
        Integer reviewerId = currentUserId();
        String reviewerName = UserContext.getUsername() != null && !UserContext.getUsername().isBlank()
                ? UserContext.getUsername()
                : "admin-" + reviewerId;
        LocalDateTime reviewedAt = LocalDateTime.now();
        ArticleStatus targetStatus = action == ArticleReviewAction.APPROVE ? ArticleStatus.PUBLISHED : ArticleStatus.DRAFT;

        articleMapper.updateById(ArticleDO.builder()
                .id(articleId)
                .status(targetStatus)
                .updateTime(reviewedAt)
                .firstPublishedAt(firstPublicationTimeToWrite(articleDO, targetStatus, reviewedAt))
                .build());

        articleReviewLogMapper.insert(ArticleReviewLogDO.builder()
                .articleId(articleId)
                .reviewerId(reviewerId)
                .reviewerName(reviewerName)
                .reviewAction(action.name())
                .reviewReason(normalizedReason)
                .batchId(batchId)
                .createTime(reviewedAt)
                .build());

        log.info("管理员完成文章审核: articleId={}, action={}, reviewerId={}, batchId={}",
                articleId, action.name(), reviewerId, batchId);

        return ArticleReviewResultVO.builder()
                .articleId(articleId)
                .status(targetStatus)
                .reviewAction(action)
                .reviewReason(normalizedReason)
                .reviewerId(reviewerId)
                .reviewerName(reviewerName)
                .reviewedAt(reviewedAt)
                .batchId(batchId)
                .build();
    }

    private String normalizeReviewReason(ArticleReviewAction action, String reason) {
        String normalized = reason == null ? "" : reason.trim();
        if (action == ArticleReviewAction.REJECT && normalized.isEmpty()) {
            throw new BusinessException(400, "驳回时必须填写原因");
        }
        return normalized;
    }

    @Override
    public Long count() {
        return articleMapper.selectCount(null);
    }

    @Override
    public Long countPendingReview() {
        return articleMapper.selectCount(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PENDING_REVIEW));
    }
}
