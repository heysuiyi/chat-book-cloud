package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.ArticleCommandResult;
import com.putl.articleservice.controller.vo.ArticleReviewContentVO;
import com.putl.articleservice.controller.vo.ArticleReviewResultVO;
import com.putl.articleservice.controller.vo.ArticleVO;
import com.putl.articleservice.api.dto.WorkspaceArticleCommand;
import com.putl.articleservice.api.dto.WorkspaceArticleItem;
import com.putl.articleservice.enums.ArticleReviewAction;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.AdminOperationLogMapper;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.ArticleReviewLogMapper;
import com.putl.articleservice.mapper.entity.AdminOperationLogDO;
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
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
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
    private static final Set<String> VALID_ARTICLE_TYPES = Set.of("ORIGINAL", "REPRINT", "TRANSLATION");
    private static final Set<String> VALID_CREATION_STATEMENTS = Set.of("PERSONAL_VIEW", "NETWORK_SOURCE", "AI_ASSISTED");

    private final ArticleMapper articleMapper;
    private final ArticleInfoMapper articleInfoMapper;
    private final ArticleReviewLogMapper articleReviewLogMapper;
    private final AdminOperationLogMapper adminOperationLogMapper;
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
        String approvalId = command.action() != WorkspaceArticleCommand.Action.DELETE_DRAFT && command.approvalId() != null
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
        var target = switch (command.action()) {
            case PUBLISH -> validateStoredPublication(article);
            case UNPUBLISH -> ArticleStatus.UNPUBLISHED;
            case DELETE_DRAFT -> ArticleStatus.DELETED;
        };
        int changed = articleMapper.updateById(
                ArticleDO.builder().id(article.getId()).status(target).updateTime(LocalDateTime.now()).build());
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
        // 回执表只存送审与下架，两种动作的成功状态互不重叠。
        return switch (action) {
            case PUBLISH -> ArticleStatus.PENDING_REVIEW.name().equals(status) || ArticleStatus.PUBLISHED.name().equals(status);
            case UNPUBLISH -> ArticleStatus.UNPUBLISHED.name().equals(status);
            case DELETE_DRAFT -> false;
        };
    }

    @Override
    public List<WorkspaceArticleItem> listWorkspaceArticles(Integer userId, boolean published) {
        return articleMapper.selectList(Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getUserId, userId)
                .in(ArticleDO::getStatus, published ? List.of(ArticleStatus.PUBLISHED, ArticleStatus.UNPUBLISHED)
                        : List.of(ArticleStatus.DRAFT))
                .orderByDesc(ArticleDO::getUpdateTime, ArticleDO::getId).last("LIMIT 20"))
                .stream().map(article -> new WorkspaceArticleItem(article.getId(), article.getTitle(), article.getStatus().name())).toList();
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
        var target = validateStoredPublication(article);
        articleMapper.updateById(ArticleDO.builder().id(articleId).status(target).updateTime(LocalDateTime.now()).build());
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
        articleVO.setUpdatedAt(articleDO.getUpdateTime());
        if (articleDO.getWorkspaceDraftId() != null) {
            articleVO.setCurrentVersionNo(workspaceDrafts.currentVersion(articleDO.getWorkspaceDraftId()));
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
        requirePendingReviewArticle(articleId, "文章当前不在待审核状态，请刷新审核队列");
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
    public ArticleCommandResult publish(ArticleVO articleVO) {
        return upsertArticle(articleVO, REVIEW_REQUIRED ? ArticleStatus.PENDING_REVIEW : ArticleStatus.PUBLISHED);
    }

    @Override
    public PageResult<ArticleVO> queryPage(Integer pageNum, Integer pageSize) {
        Page<ArticleDO> page = new Page<>(pageNum, pageSize);
        Page<ArticleDO> articleDOPage = articleMapper.selectPage(page, Wrappers.<ArticleDO>lambdaQuery()
                .ne(ArticleDO::getStatus, ArticleStatus.DELETED));
        List<ArticleVO> articleVOS = BeanUtil.toBean(articleDOPage.getRecords(), ArticleVO.class);
        Map<Integer, List<String>> authorTagMap = authorTagService.getArticleAuthorTagMap(
                articleDOPage.getRecords().stream().map(ArticleDO::getId).toList()
        );
        Map<Integer, List<String>> systemTagMap = systemTagService.getArticleSystemTagMap(
                articleDOPage.getRecords().stream().map(ArticleDO::getId).toList()
        );
        for (int i = 0; i < articleVOS.size(); i++) {
            Integer articleId = articleDOPage.getRecords().get(i).getId();
            articleVOS.get(i).setUpdatedAt(articleDOPage.getRecords().get(i).getUpdateTime());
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
                .build();
        articleMapper.insert(articleDO);
        upsertArticleInfo(articleDO, command.getContent(), usernameSnapshot, command.getContentFormat());
        articleTagService.replaceArticleTags(articleDO.getId(), currentUserId, command.getAuthorTags());
        return articleMapper.selectById(articleDO.getId());
    }

    private ArticleDO updateExistingArticle(ArticleVO command, Integer currentUserId, String usernameSnapshot, ArticleStatus targetStatus) {
        ArticleDO existing = articleMapper.selectById(command.getId());
        if (existing == null || existing.getStatus() == ArticleStatus.DELETED) {
            throw new ArticleNotFoundException(command.getId());
        }
        validateOwnership(existing);
        validateOptimisticLock(existing, command);
        Integer workspaceDraftId = existing.getWorkspaceDraftId();
        if (existing.getWorkspaceDraftId() != null) {
            workspaceDrafts.saveEditorVersion(existing.getWorkspaceDraftId(), currentUserId, command.getCurrentVersionNo(),
                    command.getTitle(), command.getAbstractText(), command.getContent());
            var locked = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                    .eq(ArticleDO::getId, existing.getId()).last("FOR UPDATE"));
            if (locked == null || locked.getStatus() != existing.getStatus()
                    || (locked.getStatus() != ArticleStatus.DRAFT && locked.getStatus() != ArticleStatus.UNPUBLISHED)) {
                throw new BusinessException(409, "文章状态已变化，请先下架或等待审核完成");
            }
        } else {
            var locked = articleMapper.selectOne(Wrappers.<ArticleDO>lambdaQuery()
                    .eq(ArticleDO::getId, existing.getId()).last("FOR UPDATE"));
            if (locked == null || locked.getStatus() == ArticleStatus.DELETED || locked.getWorkspaceDraftId() != null) {
                throw new BusinessException(409, "文章已更新，请刷新后重试");
            }
            validateOptimisticLock(locked, command);
            var previous = articleInfoMapper.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery()
                    .eq(ArticleInfoDO::getArticleId, locked.getId()).last("FOR UPDATE"));
            workspaceDraftId = workspaceDrafts.createEditorHistory(currentUserId, locked.getTitle(), locked.getAbstractText(),
                    previous == null ? "" : previous.getContent());
            workspaceDrafts.saveEditorVersion(workspaceDraftId, currentUserId, 1,
                    command.getTitle(), command.getAbstractText(), command.getContent());
        }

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
                .updateTime(LocalDateTime.now())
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
        if (articleDO.getStatus() == ArticleStatus.PUBLISHED) {
            return true;
        }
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

    private ArticleDO requirePendingReviewArticle(Integer articleId, String statusError) {
        ArticleDO articleDO = articleMapper.selectById(articleId);
        if (articleDO == null || articleDO.getStatus() == ArticleStatus.DELETED) {
            throw new ArticleNotFoundException(articleId);
        }
        if (articleDO.getStatus() != ArticleStatus.PENDING_REVIEW) {
            throw new BusinessException(409, statusError);
        }
        return articleDO;
    }

    private ArticleReviewResultVO reviewArticleInternal(Integer articleId, ArticleReviewAction action, String reason, String batchId) {
        ArticleDO articleDO = requirePendingReviewArticle(articleId, "文章当前不在待审核状态，无法重复审核");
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

    // ==================== 后台内容治理动作 ====================

    @Override
    @Transactional
    public void publishArticle(Integer articleId) {
        ArticleDO article = articleMapper.selectById(articleId);
        if (article == null) {
            throw new ArticleNotFoundException(articleId);
        }
        article.setStatus(ArticleStatus.PUBLISHED);
        article.setUpdateTime(LocalDateTime.now());
        articleMapper.updateById(article);
        insertOpLog("ARTICLE_PUBLISH", "ARTICLE", articleId, null);
    }

    @Override
    @Transactional
    public void unpublishArticle(Integer articleId) {
        ArticleDO article = articleMapper.selectById(articleId);
        if (article == null) {
            throw new ArticleNotFoundException(articleId);
        }
        article.setStatus(ArticleStatus.DRAFT);
        article.setUpdateTime(LocalDateTime.now());
        articleMapper.updateById(article);
        insertOpLog("ARTICLE_UNPUBLISH", "ARTICLE", articleId, null);
    }

    @Override
    @Transactional
    public void adminDeleteArticle(Integer articleId) {
        ArticleDO article = articleMapper.selectById(articleId);
        if (article == null) {
            throw new ArticleNotFoundException(articleId);
        }
        article.setStatus(ArticleStatus.DELETED);
        article.setUpdateTime(LocalDateTime.now());
        articleMapper.updateById(article);
        insertOpLog("ARTICLE_DELETE", "ARTICLE", articleId, null);
    }

    @Override
    @Transactional
    public void restoreArticle(Integer articleId) {
        ArticleDO article = articleMapper.selectById(articleId);
        if (article == null) {
            throw new ArticleNotFoundException(articleId);
        }
        article.setStatus(ArticleStatus.DRAFT);
        article.setUpdateTime(LocalDateTime.now());
        articleMapper.updateById(article);
        insertOpLog("ARTICLE_RESTORE", "ARTICLE", articleId, null);
    }

    @Override
    public void batchPublish(List<Integer> articleIds) {
        articleIds.forEach(this::publishArticle);
    }

    @Override
    public void batchUnpublish(List<Integer> articleIds) {
        articleIds.forEach(this::unpublishArticle);
    }

    @Override
    public void batchDelete(List<Integer> articleIds) {
        articleIds.forEach(this::adminDeleteArticle);
    }

    private void insertOpLog(String action, String targetType, Integer targetId, Map<String, Object> detail) {
        Integer operatorId = null;
        try {
            operatorId = currentUserId();
        } catch (Exception e) {
            log.warn("insertOpLog: 无法获取操作人ID", e);
        }
        String operatorName = UserContext.getUsername();
        AdminOperationLogDO logDO = AdminOperationLogDO.builder()
                .operatorId(operatorId)
                .operatorName(operatorName)
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .detail(detail != null ? JsonUtil.toJsonString(detail) : null)
                .ip(UserContext.getClientIp())
                .createTime(LocalDateTime.now())
                .build();
        try {
            adminOperationLogMapper.insert(logDO);
        } catch (Exception e) {
            log.error("记录管理员操作日志失败: action={}, targetId={}", action, targetId, e);
        }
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
