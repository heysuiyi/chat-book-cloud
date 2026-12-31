package com.putl.interactionservice.service.impl;

import com.putl.interactionservice.api.dto.HistoryIds;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.articleservice.api.dto.ArticleVO;
import com.putl.interactionservice.controller.vo.NotificationVO;
import com.putl.interactionservice.controller.vo.HistoryPageVO;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.controller.vo.UserFootVO;
import com.putl.interactionservice.entity.ArticleStatDO;
import com.putl.interactionservice.entity.UserFootDO;
import com.putl.interactionservice.mapper.ArticleStatMapper;
import com.putl.interactionservice.mapper.UserFootMapper;
import com.putl.interactionservice.service.HotArticleRankService;
import com.putl.interactionservice.service.UserFootService;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserFootServiceImpl extends ServiceImpl<UserFootMapper, UserFootDO> implements UserFootService {
    private static final int ARTICLE_DOCUMENT_TYPE = 1;
    private static final int STAT_BATCH_SIZE = 500;

    private final UserFootMapper userFootMapper;
    private final ArticleClient articleClient;
    private final UserClient userClient;
    private final ArticleStatMapper articleStatMapper;
    private final HotArticleRankService hotArticleRankService;

    @Override
    @Transactional
    public boolean addBrowse(Integer articleId, Integer userId) {
        if (articleId == null) return false;
        recordBrowse(articleId, userId);
        return true;
    }

    @Override
    @Transactional
    public long addBrowseAndGetViewCount(Integer articleId, Integer userId) {
        recordBrowse(articleId, userId);
        return getUserFootList(articleId).getViewCount();
    }

    private void recordBrowse(Integer articleId, Integer userId) {
        boolean shouldCountView = hotArticleRankService.tryAcquireViewToken(articleId, userId);
        List<ArticleStatDO> baseline = shouldCountView ? snapshotMissingStat(articleId) : List.of();
        if (userId != null && userId > 0) {
            ensureUserFoot(articleId, userId);
            userFootMapper.recordArticleRead(articleId, userId);
        }
        if (shouldCountView) {
            insertMissingStats(baseline);
            articleStatMapper.changeCounts(articleId, 1, 0, 0, 0);
            hotArticleRankService.recordView(articleId);
        }
    }

    @Override
    @Transactional
    public int updateCollection(Integer articleId, Integer userId) {
        List<ArticleStatDO> baseline = snapshotMissingStat(articleId);
        ensureUserFoot(articleId, userId);
        userFootMapper.update(articleFootUpdate(articleId, userId)
            .setSql("collection_stat = CASE WHEN collection_stat = 1 THEN 0 ELSE 1 END")
            .set(UserFootDO::getUpdateTime, LocalDateTime.now()));
        int status = userFootMapper.selectOne(articleFootQuery(articleId, userId)
            .select(UserFootDO::getCollectionStat)).getCollectionStat();
        insertMissingStats(baseline);
        articleStatMapper.changeCounts(articleId, 0, 0, 0, status == 1 ? 1 : -1);
        hotArticleRankService.recordCollection(articleId, status == 1);
        return status;
    }

    @Override
    public List<Integer> getCollectedArticleIds(Integer userId) {
        return userFootMapper.selectObjs(Wrappers.<UserFootDO>lambdaQuery()
            .select(UserFootDO::getDocumentId)
            .eq(UserFootDO::getUserId, userId)
            .eq(UserFootDO::getDocumentType, ARTICLE_DOCUMENT_TYPE)
            .eq(UserFootDO::getCollectionStat, 1));
    }

    @Override
    @Transactional
    public int updateComment(Integer articleId, Integer userId) {
        UserFootDO foot = ensureUserFoot(articleId, userId);
        if (foot == null || !Objects.equals(foot.getCommentStat(), 1)) {
            userFootMapper.update(articleFootUpdate(articleId, userId)
                .and(w -> w.isNull(UserFootDO::getCommentStat).or().ne(UserFootDO::getCommentStat, 1))
                .set(UserFootDO::getCommentStat, 1)
                .set(UserFootDO::getUpdateTime, LocalDateTime.now()));
        }
        return 1;
    }

    @Override
    @Transactional
    public void recordComment(Integer articleId, Integer userId) {
        List<ArticleStatDO> baseline = snapshotMissingStat(articleId);
        updateComment(articleId, userId);
        insertMissingStats(baseline);
        articleStatMapper.changeCounts(articleId, 0, 0, 1, 0);
        hotArticleRankService.recordComment(articleId);
    }

    @Override
    @Transactional
    public int updatePraise(Integer articleId, Integer userId) {
        List<ArticleStatDO> baseline = snapshotMissingStat(articleId);
        ensureUserFoot(articleId, userId);
        userFootMapper.update(articleFootUpdate(articleId, userId)
            .setSql("praise_stat = CASE WHEN praise_stat = 1 THEN 0 ELSE 1 END")
            .set(UserFootDO::getUpdateTime, LocalDateTime.now()));
        int status = userFootMapper.selectOne(articleFootQuery(articleId, userId)
            .select(UserFootDO::getPraiseStat)).getPraiseStat();
        insertMissingStats(baseline);
        articleStatMapper.changeCounts(articleId, 0, status == 1 ? 1 : -1, 0, 0);
        hotArticleRankService.recordPraise(articleId, status == 1);
        return status;
    }

    @Override
    public UserFootVO getUserFoot(Integer articleId, Integer userId) {
        return articleStatMapper.selectUserFoot(articleId, userId);
    }

    @Override
    public UserFootListVO getUserFootList(Integer articleId) {
        return toFootList(articleId, getArticleStat(articleId));
    }

    @Override
    public List<UserFootListVO> getUserFootListByArticleIds(List<Integer> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return new ArrayList<>();
        }
        List<Integer> uniqueArticleIds = articleIds.stream()
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        Map<Integer, ArticleStatDO> statMap = new HashMap<>();
        for (int start = 0; start < uniqueArticleIds.size(); start += STAT_BATCH_SIZE) {
            List<Integer> batch = uniqueArticleIds.subList(start, Math.min(start + STAT_BATCH_SIZE, uniqueArticleIds.size()));
            selectArticleStats(batch).forEach(stat -> statMap.put(stat.getArticleId(), stat));
            List<Integer> missing = batch.stream().filter(id -> !statMap.containsKey(id)).toList();
            if (!missing.isEmpty()) {
                insertMissingStats(articleStatMapper.aggregateArticleStats(missing));
                selectArticleStats(missing).forEach(stat -> statMap.put(stat.getArticleId(), stat));
            }
        }

        return articleIds.stream().map(articleId -> toFootList(articleId, statMap.get(articleId))).toList();
    }

    @Override
    public CommonResult<List<ArticleListVO>> getHistory(Integer userId, Integer page, Integer size) {
        var result = loadHistory(userId, new Page<>(page, size, false));
        return result.isSuccess() ? CommonResult.success(result.getData().items()) : CommonResult.error(result);
    }

    @Override
    public CommonResult<HistoryPageVO> getHistoryPage(Integer userId, Integer page, Integer size) {
        return loadHistory(userId, new Page<>(page, size));
    }

    @Override
    public HistoryIds getHistoryIds(Integer userId, Integer page, Integer size) {
        return historyIds(userId, new Page<>(page, size));
    }

    private HistoryIds historyIds(Integer userId, Page<UserFootDO> page) {
        Page<UserFootDO> pages = userFootMapper.selectPage(page, Wrappers.<UserFootDO>lambdaQuery()
            .select(UserFootDO::getDocumentId)
            .eq(UserFootDO::getUserId, userId)
            .eq(UserFootDO::getDocumentType, ARTICLE_DOCUMENT_TYPE)
            .eq(UserFootDO::getReadStat, 1)
            .orderByDesc(UserFootDO::getLastReadTime, UserFootDO::getId));
        List<Integer> ids = pages.getRecords().stream().map(UserFootDO::getDocumentId).toList();
        return new HistoryIds(ids, pages.getTotal(), pages.hasNext());
    }

    private CommonResult<HistoryPageVO> loadHistory(Integer userId, Page<UserFootDO> page) {
        var history = historyIds(userId, page);
        List<Integer> ids = history.ids();
        if (ids.isEmpty()) {
            return CommonResult.success(new HistoryPageVO(List.of(), history.hasMore()));
        }
        CommonResult<List<ArticleListVO>> result = articleClient.selectIds(ids);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            log.warn("Failed to fetch history articles from article service, userId: {}, articleIds: {}", userId, ids);
            return CommonResult.error(503, "浏览历史加载失败");
        }
        var items = history.inReadOrder(result.getData(), ArticleListVO::getId);
        return CommonResult.success(new HistoryPageVO(items, history.hasMore()));
    }

    @Override
    public List<NotificationVO> getNotifications(int userId) {
        List<NotificationVO> notifications = userFootMapper.selectNotifications(userId);
        if (notifications.isEmpty()) {
            return notifications;
        }

        List<Integer> articleIds = notifications.stream().map(NotificationVO::getArticleId).distinct().toList();
        CommonResult<List<ArticleListVO>> result = articleClient.selectIds(articleIds);
        Map<Integer, String> articleTitles = Map.of();
        if (result == null || !result.isSuccess() || result.getData() == null) {
            log.warn("Failed to fetch notification articles from article service, userId: {}, articleIds: {}", userId, articleIds);
        } else {
            articleTitles = result.getData().stream()
                .filter(article -> article.getTitle() != null && !article.getTitle().isBlank())
                .collect(Collectors.toMap(ArticleListVO::getId, ArticleListVO::getTitle, (first, second) -> first));
        }
        Map<Integer, String> senderNames = getNotificationSenderNames(notifications.stream()
            .map(NotificationVO::getSenderId).distinct().toList());

        for (NotificationVO notification : notifications) {
            notification.setArticleTitle(articleTitles.get(notification.getArticleId()));
            notification.setSenderName(senderNames.get(notification.getSenderId()));
        }
        return notifications;
    }

    private Map<Integer, String> getNotificationSenderNames(List<Integer> senderIds) {
        Map<Integer, String> names = new HashMap<>();
        if (senderIds.isEmpty()) {
            return names;
        }
        CommonResult<List<UserResult>> result = userClient.getUsersByIds(senderIds);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            log.warn("Failed to fetch notification senders from user service, senderIds: {}", senderIds);
            return names;
        }
        for (UserResult user : result.getData()) {
            if (user.getUsername() != null && !user.getUsername().isBlank()) {
                names.put(user.getId(), user.getUsername());
            }
        }
        return names;
    }

    private LambdaQueryWrapper<UserFootDO> articleFootQuery(Integer articleId, Integer userId) {
        return Wrappers.<UserFootDO>lambdaQuery()
            .eq(UserFootDO::getUserId, userId)
            .eq(UserFootDO::getDocumentId, articleId)
            .eq(UserFootDO::getDocumentType, ARTICLE_DOCUMENT_TYPE);
    }

    private LambdaUpdateWrapper<UserFootDO> articleFootUpdate(Integer articleId, Integer userId) {
        return Wrappers.<UserFootDO>lambdaUpdate()
            .eq(UserFootDO::getUserId, userId)
            .eq(UserFootDO::getDocumentId, articleId)
            .eq(UserFootDO::getDocumentType, ARTICLE_DOCUMENT_TYPE);
    }

    private UserFootDO ensureUserFoot(Integer articleId, Integer userId) {
        if (articleId == null || userId == null) {
            throw new IllegalArgumentException("articleId/userId is null");
        }
        UserFootDO foot = userFootMapper.selectOne(articleFootQuery(articleId, userId)
            .select(UserFootDO::getId, UserFootDO::getCommentStat));
        if (foot == null) {
            ArticleVO article = getArticleDetail(articleId);
            Integer authorId = article == null ? null : article.getUserId();
            userFootMapper.insertMissingArticleFoot(articleId, userId, authorId);
        }
        return foot;
    }

    private ArticleStatDO getArticleStat(Integer articleId) {
        if (articleId == null) return null;
        return articleStatMapper.selectOne(Wrappers.<ArticleStatDO>lambdaQuery().eq(ArticleStatDO::getArticleId, articleId));
    }

    private ArticleVO getArticleDetail(Integer articleId) {
        CommonResult<ArticleVO> result = articleClient.queryArticle(articleId);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            log.warn("Failed to fetch article detail from article service, articleId: {}", articleId);
            return null;
        }
        return result.getData();
    }

    private List<ArticleStatDO> selectArticleStats(List<Integer> articleIds) {
        return articleStatMapper.selectList(Wrappers.<ArticleStatDO>lambdaQuery()
            .select(ArticleStatDO::getArticleId, ArticleStatDO::getViewCount, ArticleStatDO::getCollectCount,
                ArticleStatDO::getPraiseCount, ArticleStatDO::getCommentCount)
            .in(ArticleStatDO::getArticleId, articleIds));
    }

    // Snapshot the historical counts before changing feet or inserting the new review.
    private List<ArticleStatDO> snapshotMissingStat(Integer articleId) {
        if (articleId == null) {
            throw new IllegalArgumentException("articleId is null");
        }
        ArticleStatDO existing = articleStatMapper.selectOne(Wrappers.<ArticleStatDO>lambdaQuery()
            .select(ArticleStatDO::getArticleId)
            .eq(ArticleStatDO::getArticleId, articleId));
        return existing == null ? articleStatMapper.aggregateArticleStats(List.of(articleId)) : List.of();
    }

    private void insertMissingStats(List<ArticleStatDO> stats) {
        if (!stats.isEmpty()) {
            articleStatMapper.insertMissingStats(stats);
        }
    }

    private UserFootListVO toFootList(Integer articleId, ArticleStatDO stat) {
        return UserFootListVO.builder()
            .articleId(articleId)
            .viewCount(stat == null ? 0L : defaultLong(stat.getViewCount()))
            .collectCount(stat == null ? 0L : defaultLong(stat.getCollectCount()))
            .praiseCount(stat == null ? 0L : defaultLong(stat.getPraiseCount()))
            .commentCount(stat == null ? 0L : defaultLong(stat.getCommentCount()))
            .build();
    }

    private long defaultLong(Long value) {
        return value == null ? 0L : value;
    }
}
