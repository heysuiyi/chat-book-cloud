package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.dto.AdminArticlePageRequestDTO;
import com.putl.articleservice.controller.dto.MultiFilterPageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.controller.vo.MatchedReaderTaskVO;
import com.putl.articleservice.controller.vo.MatchedTopicVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.service.ArticleModerationService;
import com.putl.articleservice.service.ArticleSearchIndex;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.dto.RelatedArticleSignal;
import com.putl.articleservice.model.HomeRecommendationPage;
import com.putl.articleservice.model.HomeRecommendationPage.Source;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.service.AuthorTagService;
import com.putl.articleservice.service.HomeRecommendationDiscovery;
import com.putl.articleservice.service.HomeRecommendationFollowing;
import com.putl.articleservice.utils.PageResult;
import com.putl.articleservice.utils.TagNameUtils;
import com.putl.interactionservice.api.InteractionClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import fun.amireux.chat.book.framework.redis.constant.RedisKeyConstants;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 文章列表功能实现类，提供多种文章分页查询功能。
 * 功能包括但不限于：
 * - 获取最新文章列表
 * - 获取热门文章列表
 * - 根据分类/标签获取文章列表
 * - 搜索结果文章列表
 * - 系统每日推荐文章列表
 * - 个性化推荐文章列表
 * - 用户历史阅读文章列表
 * - 用户收藏文章列表
 * - 管理员审核文章列表
 * - 用户草稿箱文章列表
 *
 * @since 2025-01-13 20:46:01
 */
@Slf4j
@Service
public class ArticlePagePageServiceImpl implements ArticlePageService {

    @Resource
    private ArticleMapper articleMapper;

    @Resource
    private ArticleListAssembler listAssembler;

    @Resource
    @Lazy
    private ArticleModerationService moderation;

    @Autowired(required = false)
    private ArticleSearchIndex searchIndex;

    private static final DateTimeFormatter HOT_DAY_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int HOT_RANK_SCAN_MULTIPLIER = 3;
    private static final int HOME_RECOMMENDATION_CANDIDATE_LIMIT = 150;

    @Resource
    private AuthorTagService authorTagService;

    @Resource
    private RedisTemplate<String, Object> redisTemplate;

    @Resource
    private InteractionClient interactionClient;

    @Resource
    private HomeRecommendationDiscovery homeRecommendationDiscovery;

    @Resource
    private HomeRecommendationFollowing homeRecommendationFollowing;

    @Value("${spring.profiles.active:local}")
    private String env;
    @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}")
    private String internalSecret;

    PageResult<ArticleListVO> toBean(Integer pageNo, Integer pageSize, Wrapper<ArticleDO> wrapper) {
        return toBean(articleMapper.selectCustomizePage(new Page<>(pageNo, pageSize), wrapper));
    }

    private PageResult<ArticleListVO> toBean(PageResult<ArticleDO> page) {
        return new PageResult<>(listAssembler.assemble(page.getList()), page.getTotal());
    }

    /**
     * 获取最新文章列表，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getNewPage(Integer pageNo, Integer pageSize) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    @Override
    public PageResult<ArticleListVO> getHotPage(Integer pageNo, Integer pageSize) {
        return hotPage(pageNo, pageSize, false);
    }

    @Override
    public PageResult<ArticleListVO> getTodayHotPage(Integer pageNo, Integer pageSize) {
        return hotPage(pageNo, pageSize, true);
    }

    private PageResult<ArticleListVO> hotPage(Integer pageNo, Integer pageSize, boolean today) {
        if (pageNo == null || pageNo < 1 || pageSize == null || pageSize < 1) {
            return PageResult.empty();
        }

        long target = (long) pageNo * pageSize;
        var ranked = new LinkedHashMap<Integer, ArticleDO>();
        long total = 0;
        if (today) {
            String dayKey = RedisKeyConstants.interactionHotDay(env, LocalDate.now().format(HOT_DAY_FORMATTER));
            total = appendRank(dayKey, target, ranked, false);
        }
        if (ranked.size() < target) {
            long global = appendRank(RedisKeyConstants.interactionHotAll(env), target, ranked, true);
            total = Math.max(global, total);
        }

        if (ranked.isEmpty()) {
            if (today) return getNewPage(pageNo, pageSize);
            return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                    .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                    .isNull(ArticleDO::getModerationId)
                    .ge(ArticleDO::getCreateTime, LocalDateTime.now().minusDays(30))
                    .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
        }

        long offset = target - pageSize;
        total = Math.max(total, ranked.size());
        if (offset >= ranked.size()) return PageResult.empty(total);
        var page = ranked.values().stream().skip(offset).limit(pageSize).toList();
        return new PageResult<>(listAssembler.assemble(page), total);
    }

    // 日榜和总榜分别降级。仅当总榜为空时触发惰性初始化。
    private long appendRank(String key, long target, Map<Integer, ArticleDO> ranked, boolean global) {
        try {
            var scores = redisTemplate.opsForZSet();
            Long count = scores.zCard(key);
            if (global && (count == null || count == 0)) {
                CommonResult<Long> result = interactionClient.initializeAllHotRankIfAbsent();
                if (result == null || !result.isSuccess()) {
                    log.warn("Lazy initialization of global hot rank failed, response: {}", result);
                }
                count = scores.zCard(key);
            }
            if (count == null || count == 0) return 0;

            int batchSize = target > 200 / HOT_RANK_SCAN_MULTIPLIER ? 200 : (int) target * HOT_RANK_SCAN_MULTIPLIER;
            var seen = new HashMap<Integer, Object>();
            long cursor = 0;
            while (ranked.size() < target && cursor < count) {
                var batch = scores.reverseRange(key, cursor, cursor + batchSize - 1);
                if (batch == null || batch.isEmpty()) break;

                var stale = collectVisible(batch, seen, ranked, target);
                // ZREM 会让后面的成员前移。只扣掉 Redis 确认删除的数量。
                long removed = removeStaleMembers(key, stale);
                cursor += batch.size() - removed;
                count -= removed;
                if (batch.size() < batchSize) break;
            }
            return count;
        } catch (Exception e) {
            log.warn("Failed to load hot rank, key: {}", key, e);
            return 0;
        }
    }

    private List<Object> collectVisible(Set<Object> batch, Map<Integer, Object> seen,
                                        Map<Integer, ArticleDO> ranked, long target) {
        var members = new LinkedHashMap<Integer, Object>();
        var stale = new ArrayList<Object>();
        for (Object raw : batch) {
            try {
                Integer id = Integer.valueOf(String.valueOf(raw));
                Object previous = seen.putIfAbsent(id, raw);
                if (previous == null) members.put(id, raw);
                else if (!previous.equals(raw)) stale.add(raw);
            } catch (NumberFormatException invalid) {
                stale.add(raw);
            }
        }
        if (!members.isEmpty()) {
            var articles = new HashMap<Integer, ArticleDO>();
            for (var article : articleMapper.selectBatchIds(new ArrayList<>(members.keySet()))) {
                if (article != null) articles.put(article.getId(), article);
            }
            members.forEach((id, raw) -> {
                var article = articles.get(id);
                if (article == null || article.getStatus() != ArticleStatus.PUBLISHED) {
                    stale.add(raw);
                } else if (article.isPubliclyVisible() && ranked.size() < target) {
                    ranked.putIfAbsent(id, article);
                }
            });
        }
        return stale;
    }

    private long removeStaleMembers(String key, List<Object> stale) {
        if (stale.isEmpty()) return 0;
        try {
            Long removed = redisTemplate.opsForZSet().remove(key, stale.toArray());
            return removed == null ? 0 : removed;
        } catch (Exception e) {
            log.warn("Failed to evict stale hot rank members, key: {}", key, e);
            return 0;
        }
    }

    /**
     * 根据分类ID获取文章列表，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param category 分类ID
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getCategoryPage(Integer pageNo, Integer pageSize, Integer category) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getCategory, category)
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    /**
     * 根据关键词搜索文章，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param like     搜索关键词
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getLikePage(Integer pageNo, Integer pageSize, String like) {
        if (searchIndex != null && StringUtils.hasText(like)) {
            try {
                return toBean(searchIndex.search(pageNo, pageSize, like, null, null, null, null));
            } catch (IOException unavailable) {
                log.warn("Using database article search: {}", unavailable.getMessage());
            }
        }
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .and(wrapper -> wrapper.like(ArticleDO::getTitle, like).or().like(ArticleDO::getAbstractText, like))
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    @Override
    public HomeRecommendationPage getSystemRecommendPage(Integer pageNo, Integer pageSize) {
        String userId = UserContext.getUserId();
        Integer readerId = userId == null ? null : Integer.valueOf(userId);
        List<ArticleDO> recentArticles = articleMapper.selectHomeRecommendationCandidates(readerId, HOME_RECOMMENDATION_CANDIDATE_LIMIT);
        long offset = (pageNo - 1L) * pageSize;
        LocalDateTime now = LocalDateTime.now();
        var candidates = new LinkedHashMap<Integer, HomeCandidate>();
        if (userId != null && !recentArticles.isEmpty()) {
            addHomeCandidates(candidates, homeRecommendationFollowing.selectFollowedAuthors(userId, now), Source.FOLLOWED_AUTHOR);
            addHomeCandidates(candidates, homeRecommendationFollowing.selectFollowedTopics(userId, now), Source.FOLLOWED_TOPIC);
        }
        addHomeCandidates(candidates, interleaveCategories(recentArticles), Source.PUBLIC);
        long total = Math.min(candidates.size(), HOME_RECOMMENDATION_CANDIDATE_LIMIT);
        if (offset >= total) return new HomeRecommendationPage(List.of(), total, Map.of(), Map.of());

        List<ArticleDO> currentPage = candidates.values().stream()
                .limit(total)
                .skip(offset)
                .limit(pageSize)
                .map(HomeCandidate::article)
                .toList();
        List<ArticleDO> rankedPage = homeRecommendationDiscovery.prioritizeUnderexposed(currentPage, now);
        Map<Integer, Source> sources = rankedPage.stream().collect(Collectors.toMap(
                ArticleDO::getId, article -> candidates.get(article.getId()).source()));
        List<Integer> topicArticleIds = rankedPage.stream().map(ArticleDO::getId)
                .filter(id -> sources.get(id) == Source.FOLLOWED_TOPIC).toList();
        Map<Integer, List<MatchedTopicVO>> followedTopics = topicArticleIds.isEmpty()
                ? Map.of()
                : homeRecommendationFollowing.findMatchedTopics(userId, topicArticleIds);
        return new HomeRecommendationPage(listAssembler.assemble(rankedPage), total, sources, followedTopics);
    }

    private void addHomeCandidates(Map<Integer, HomeCandidate> candidates, List<ArticleDO> articles, Source source) {
        articles.forEach(article -> candidates.putIfAbsent(article.getId(), new HomeCandidate(article, source)));
    }

    private record HomeCandidate(ArticleDO article, Source source) {}

    private List<ArticleDO> interleaveCategories(List<ArticleDO> recentArticles) {
        Map<Integer, Integer> categoryPositions = new HashMap<>();
        List<ArticleCategoryPosition> positions = new ArrayList<>(recentArticles.size());
        for (ArticleDO article : recentArticles) {
            int position = categoryPositions.merge(article.getCategory(), 1, Integer::sum);
            positions.add(new ArticleCategoryPosition(article, position));
        }
        positions.sort(Comparator.comparingInt(ArticleCategoryPosition::position));
        return positions.stream().map(ArticleCategoryPosition::article).toList();
    }

    private record ArticleCategoryPosition(ArticleDO article, int position) {}

    /**
     * 获取个性化推荐文章列表。
     * 基于用户兴趣推荐相关文章，当前返回最新发布的文章。
     * <p>
     * 注意：当前实现为降级策略，返回最新文章。
     * 完整的个性化推荐算法应基于：
     * 1. 用户历史阅读行为分析
     * 2. 用户兴趣标签匹配
     * 3. 协同过滤算法
     * 建议后续引入机器学习模型 + 用户画像系统。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getPersonalRecommendPage(Integer pageNo, Integer pageSize) {
        // 降级策略：返回最近7天内的已发布文章
        LocalDateTime sevenDaysAgo = LocalDateTime.now().minusDays(7);
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .ge(ArticleDO::getCreateTime, sevenDaysAgo)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId)
        );
    }

    /**
     * 获取用户历史阅读文章列表，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param userId   用户ID
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getUserHistoryPage(Integer pageNo, Integer pageSize, Integer userId) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery().eq(ArticleDO::getUserId, userId).orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    /**
     * 获取用户收藏文章列表，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param userId   用户ID
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getUserCollectPage(Integer pageNo, Integer pageSize, Integer userId) {
        String internalToken = InternalTokenUtil.generateSignature(userId + "::null", internalSecret);
        CommonResult<List<Integer>> result = interactionClient.getCollectedArticleIds(userId.toString(), internalToken);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            throw new BusinessException(503, "收藏记录暂时无法加载");
        }
        List<Integer> articleIdList = result.getData();
        if (articleIdList.isEmpty()) {
            return PageResult.empty();
        }
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .in(ArticleDO::getId, articleIdList)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    /**
     * 获取用户发布的文章列表，状态为已发布，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param userId   用户ID
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getUserArticlePage(Integer pageNo, Integer pageSize, Integer userId) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getUserId, userId)
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId)
        );
    }

    @Override
    public PageResult<ArticleListVO> getManagedArticlePage(Integer pageNo, Integer pageSize, Integer userId, Integer status) {
        var allowed = List.of(ArticleStatus.PUBLISHED, ArticleStatus.UNPUBLISHED, ArticleStatus.PENDING_REVIEW);
        var query = Wrappers.<ArticleDO>lambdaQuery().eq(ArticleDO::getUserId, userId);
        if (status == null) {
            query.in(ArticleDO::getStatus, allowed);
        } else {
            ArticleStatus filter = resolveArticleStatus(status);
            if (filter == null || !allowed.contains(filter)) {
                throw new BusinessException(400, "无效的文章管理状态");
            }
            query.eq(ArticleDO::getStatus, filter)
                    .isNull(filter == ArticleStatus.PUBLISHED, ArticleDO::getModerationId);
        }
        var page = toBean(pageNo, pageSize, query.orderByDesc(ArticleDO::getUpdateTime, ArticleDO::getId));
        moderation.addReasons(page.getList());
        return page;
    }

    /**
     * 获取用户草稿箱文章列表，状态为草稿，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @param userId   用户ID
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getUserDraftArticlePage(Integer pageNo, Integer pageSize, Integer userId) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getUserId, userId)
                .eq(ArticleDO::getStatus, ArticleStatus.DRAFT)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId)
        );
    }

    /**
     * 获取管理员审核文章列表，按照创建时间倒序排列。
     *
     * @param pageNo   分页页码
     * @param pageSize 每页大小
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getAdminArticlePage(Integer pageNo, Integer pageSize) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getStatus, ArticleStatus.PENDING_REVIEW)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    /**
     * 管理员全站文章分页查询，支持多条件筛选。
     *
     * @param request 查询条件
     * @return 包含文章数据的分页结果
     */
    @Override
    public PageResult<ArticleListVO> getAdminFullPage(AdminArticlePageRequestDTO request) {
        LambdaQueryWrapper<ArticleDO> wrapper = new LambdaQueryWrapper<>();
        // status: null=不限（排除已删除），有值=精确匹配
        if (request.getStatus() != null) {
            ArticleStatus targetStatus = resolveArticleStatus(request.getStatus());
            if (targetStatus != null) {
                wrapper.eq(ArticleDO::getStatus, targetStatus);
            }
        } else if (!Boolean.TRUE.equals(request.getReviewPending()) && !Boolean.TRUE.equals(request.getRevisionPending())) {
            wrapper.ne(ArticleDO::getStatus, ArticleStatus.DELETED);
        }
        wrapper.isNotNull(Boolean.TRUE.equals(request.getModerated()), ArticleDO::getModerationId);
        wrapper.isNull(Boolean.FALSE.equals(request.getModerated()), ArticleDO::getModerationId);
        wrapper.inSql(Boolean.TRUE.equals(request.getReviewPending()), ArticleDO::getModerationId,
                "SELECT id FROM article_moderation WHERE review_requested_at IS NOT NULL AND reviewed_at IS NULL");
        wrapper.inSql(Boolean.TRUE.equals(request.getRevisionPending()), ArticleDO::getModerationId,
                "SELECT moderation_id FROM article_moderation_revision WHERE reviewed_at IS NULL");
        wrapper.eq(request.getCategory() != null, ArticleDO::getCategory, request.getCategory());
        wrapper.eq(request.getContentType() != null, ArticleDO::getContentType, request.getContentType());
        wrapper.eq(request.getUserId() != null, ArticleDO::getUserId, request.getUserId());
        wrapper.eq(request.getArticleId() != null, ArticleDO::getId, request.getArticleId());
        if (StringUtils.hasText(request.getKeyword())) {
            wrapper.and(w -> w.like(ArticleDO::getTitle, request.getKeyword())
                    .or().like(ArticleDO::getAbstractText, request.getKeyword()));
        }
        if ("asc".equalsIgnoreCase(request.getOrderDirection())) {
            wrapper.orderByAsc(ArticleDO::getCreateTime, ArticleDO::getId);
        } else {
            wrapper.orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId);
        }
        var page = toBean(request.getPageNo(), request.getPageSize(), wrapper);
        moderation.addReasons(page.getList());
        return page;
    }

    private ArticleStatus resolveArticleStatus(Integer code) {
        for (ArticleStatus s : ArticleStatus.values()) {
            if (s.getStatus() == code) {
                return s;
            }
        }
        return null;
    }

    /**
     * 根据ID列表查询文章列表
     *
     * @param ids 文章ID列表
     * @return 文章列表
     */
    @Override
    public List<ArticleListVO> selectIds(List<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<ArticleDO> articleDOS = articleMapper.selectList(Wrappers.<ArticleDO>lambdaQuery()
                .in(ArticleDO::getId, ids)
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId));
        return listAssembler.assemble(articleDOS);
    }

    @Override
    public PageResult<ArticleListVO> getContentTypePage(Integer pageNo, Integer pageSize, Integer contentType) {
        return toBean(pageNo, pageSize, Wrappers.<ArticleDO>lambdaQuery()
                .eq(ArticleDO::getContentType, contentType)
                .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                .isNull(ArticleDO::getModerationId)
                .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
    }

    @Override
    public PageResult<ArticleListVO> getTagPage(Integer pageNo, Integer pageSize, String authorTagName) {
        String tagName = TagNameUtils.cleanAuthorTagName(authorTagName);
        if (tagName.isEmpty()) {
            return PageResult.empty();
        }
        Page<ArticleDO> page = articleMapper.selectPublicFilterPage(new Page<>(pageNo, pageSize),
                null, null, null, null, tagName);
        return toBean(new PageResult<>(page.getRecords(), page.getTotal()));
    }

    @Override
    public PageResult<ArticleListVO> getMultiFilterPage(MultiFilterPageRequestDTO request) {
        String tagName = TagNameUtils.cleanAuthorTagName(request.getAuthorTagName());
        if (tagName.isEmpty() && StringUtils.hasText(request.getAuthorTagName())) {
            return PageResult.empty();
        }
        String keyword = StringUtils.hasText(request.getKeyword()) ? request.getKeyword() : null;
        if (searchIndex != null && keyword != null) {
            try {
                return toBean(searchIndex.search(request.getPageNo(), request.getPageSize(), keyword,
                        request.getContentType(), request.getCategory(), request.getCategories(),
                        tagName.isEmpty() ? null : tagName));
            } catch (IOException unavailable) {
                log.warn("Using database article search: {}", unavailable.getMessage());
            }
        }
        Page<ArticleDO> page = articleMapper.selectPublicFilterPage(new Page<>(request.getPageNo(), request.getPageSize()),
                request.getContentType(), request.getCategory(), request.getCategories(),
                keyword, tagName.isEmpty() ? null : tagName);
        return toBean(new PageResult<>(page.getRecords(), page.getTotal()));
    }

    @Override
    public PageResult<ArticleListVO> relatedPage(Integer articleId, Integer pageNo, Integer pageSize) {
        if (articleId == null) {
            return PageResult.empty();
        }
        ArticleDO currentArticle = articleMapper.selectById(articleId);
        if (currentArticle == null || !currentArticle.isPubliclyVisible()) {
            return PageResult.empty();
        }

        int currentPage = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 10 : pageSize;
        List<String> authorTags = authorTagService.getArticleAuthorTags(articleId);
        boolean hasSystemTags = articleMapper.hasRelatedSystemTags(articleId);
        if (authorTags.isEmpty() && !hasSystemTags) {
            return toBean(currentPage, size, Wrappers.<ArticleDO>lambdaQuery()
                    .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                    .isNull(ArticleDO::getModerationId)
                    .ne(ArticleDO::getId, articleId)
                    .eq(currentArticle.getContentType() != null, ArticleDO::getContentType, currentArticle.getContentType())
                    .eq(currentArticle.getCategory() != null, ArticleDO::getCategory, currentArticle.getCategory())
                    .orderByDesc(ArticleDO::getCreateTime, ArticleDO::getId));
        }

        List<String> authorTagNames = authorTags.stream().map(TagNameUtils::cleanAuthorTagName)
                .filter(StringUtils::hasText).distinct().toList();
        Page<ArticleDO> page = new Page<>(currentPage, size);
        page.setCountId("countRelatedArticles");
        articleMapper.selectRelatedPage(page, currentArticle, authorTagNames, authorTags);
        PageResult<ArticleListVO> result = toBean(new PageResult<>(page.getRecords(), page.getTotal()));
        if (hasSystemTags && !result.getList().isEmpty()) {
            attachRelatedSignals(articleId, result.getList());
        }
        return result;
    }

    private void attachRelatedSignals(Integer sourceId, List<ArticleListVO> candidates) {
        List<Integer> candidateIds = candidates.stream().map(ArticleListVO::getId).toList();
        Map<Integer, List<RelatedArticleSignal>> signalsByArticle = articleMapper.selectRelatedSignals(sourceId, candidateIds)
                .stream().collect(Collectors.groupingBy(RelatedArticleSignal::articleId));
        for (ArticleListVO candidate : candidates) {
            List<RelatedArticleSignal> signals = signalsByArticle.getOrDefault(candidate.getId(), List.of());
            List<MatchedTopicVO> topics = signals.stream().filter(signal -> "topic".equals(signal.dimension()))
                    .map(signal -> new MatchedTopicVO(signal.tagId(), signal.code(), signal.name())).toList();
            if (!topics.isEmpty()) {
                candidate.setMatchedTopics(topics);
                candidate.setMatchedReaderTasks(signals.stream().filter(signal -> "reader_task".equals(signal.dimension()))
                        .map(signal -> new MatchedReaderTaskVO(signal.tagId(), signal.code(), signal.name())).toList());
            }
        }
    }
}
