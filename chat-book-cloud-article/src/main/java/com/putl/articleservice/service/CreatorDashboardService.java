package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.CreatorDashboardVO;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.DailyArticles;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.RankedArticle;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.Totals;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.interactionservice.api.dto.UserFootListVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;

@Service
@RequiredArgsConstructor
public class CreatorDashboardService {

    private static final int BATCH_SIZE = 500;
    private static final int TOP_LIMIT = 5;
    private static final int ACTIVITY_DAYS = 365;
    private static final ZoneId STATISTICS_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Comparator<RankedArticle> RANK_ORDER = Comparator
            .comparingLong(RankedArticle::viewCount).reversed()
            .thenComparing(Comparator.comparingInt(RankedArticle::articleId).reversed());

    private final ArticleMapper articleMapper;
    private final InteractionClient interactionClient;

    public Optional<CreatorDashboardVO> getDashboard(int userId) {
        LocalDate firstDay = LocalDate.now(STATISTICS_ZONE).minusDays(ACTIVITY_DAYS - 1);
        long[] countsByDay = new long[ACTIVITY_DAYS];
        // The heap retains only the five best results across all batches.
        PriorityQueue<RankedArticle> topArticles = new PriorityQueue<>(TOP_LIMIT + 1, RANK_ORDER.reversed());
        long articleCount = 0;
        long views = 0;
        long comments = 0;
        long praises = 0;
        long collects = 0;
        int lastId = 0;
        List<ArticleDO> articles;

        do {
            articles = articleMapper.selectPage(new Page<>(1, BATCH_SIZE, false),
                    Wrappers.<ArticleDO>lambdaQuery()
                            .select(ArticleDO::getId, ArticleDO::getTitle, ArticleDO::getCreateTime)
                            .eq(ArticleDO::getUserId, userId)
                            .eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                            .isNull(ArticleDO::getModerationId)
                            .gt(ArticleDO::getId, lastId)
                            .orderByAsc(ArticleDO::getId)).getRecords();
            if (articles.isEmpty()) {
                break;
            }

            List<Integer> ids = articles.stream().map(ArticleDO::getId).toList();
            CommonResult<List<UserFootListVO>> result = interactionClient.getUserFootListByArticleIds(ids);
            if (result == null || !result.isSuccess() || result.getData() == null) {
                return Optional.empty();
            }
            Map<Integer, UserFootListVO> statsById = new HashMap<>();
            for (UserFootListVO stats : result.getData()) {
                statsById.put(stats.getArticleId(), stats);
            }

            for (ArticleDO article : articles) {
                UserFootListVO stats = statsById.get(article.getId());
                if (stats == null) {
                    return Optional.empty();
                }
                articleCount++;
                long articleViews = stats.getViewCount();
                views += articleViews;
                comments += stats.getCommentCount();
                praises += stats.getPraiseCount();
                collects += stats.getCollectCount();

                long day = ChronoUnit.DAYS.between(firstDay, article.getCreateTime().toLocalDate());
                if (day >= 0 && day < ACTIVITY_DAYS) {
                    countsByDay[(int) day]++;
                }
                if (articleViews > 0) {
                    topArticles.add(new RankedArticle(article.getId(), article.getTitle(), articleViews));
                    if (topArticles.size() > TOP_LIMIT) {
                        topArticles.remove();
                    }
                }
            }
            lastId = articles.get(articles.size() - 1).getId();
        } while (articles.size() == BATCH_SIZE);

        List<DailyArticles> dailyArticles = new ArrayList<>(ACTIVITY_DAYS);
        for (int day = 0; day < ACTIVITY_DAYS; day++) {
            dailyArticles.add(new DailyArticles(firstDay.plusDays(day), countsByDay[day]));
        }
        return Optional.of(new CreatorDashboardVO(
                new Totals(articleCount, views, comments, praises, collects),
                dailyArticles,
                topArticles.stream().sorted(RANK_ORDER).toList()
        ));
    }
}
