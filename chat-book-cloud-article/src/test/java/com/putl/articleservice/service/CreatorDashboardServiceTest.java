package com.putl.articleservice.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.DailyArticles;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.RankedArticle;
import com.putl.articleservice.controller.vo.CreatorDashboardVO.Totals;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.interactionservice.api.InteractionClient;
import com.putl.interactionservice.api.dto.UserFootListVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CreatorDashboardServiceTest {

    @Mock
    private ArticleMapper articleMapper;

    @Mock
    private InteractionClient interactionClient;

    @InjectMocks
    private CreatorDashboardService service;

    @BeforeAll
    static void initializeMapperMetadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ArticleDO.class);
    }

    @Test
    void aggregatesBeyondFirstBatchAndKeepsOnlyTopReadArticles() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        List<ArticleDO> firstBatch = IntStream.rangeClosed(1, 500)
                .mapToObj(id -> article(id, today.minusDays(45))).toList();
        Page<ArticleDO> firstPage = new Page<ArticleDO>().setRecords(firstBatch);
        Page<ArticleDO> secondPage = new Page<ArticleDO>().setRecords(List.of(
                article(501, today.minusDays(29)), article(502, today)));
        when(articleMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            Page<ArticleDO> page = invocation.getArgument(0);
            LambdaQueryWrapper<ArticleDO> query = invocation.getArgument(1);
            assertThat(page.getSize()).isEqualTo(500);
            assertThat(page.searchCount()).isFalse();
            assertThat(query.getSqlSegment()).contains("user_id =", "status =", "id >", "ORDER BY id ASC");
            var params = query.getParamNameValuePairs();
            assertThat(params).containsValue(12);
            return params.containsValue(500) ? secondPage : firstPage;
        });
        when(interactionClient.getUserFootListByArticleIds(anyList())).thenAnswer(invocation -> {
            List<Integer> ids = invocation.getArgument(0);
            return CommonResult.success(ids.stream().map(id -> UserFootListVO.builder()
                    .articleId(id)
                    .viewCount(id > 496 ? 2L : 0L)
                    .commentCount(1L)
                    .praiseCount(2L)
                    .collectCount(3L)
                    .build()).toList());
        });

        var dashboard = service.getDashboard(12).orElseThrow();

        assertThat(dashboard.totals()).isEqualTo(new Totals(502, 12, 502, 1004, 1506));
        assertThat(dashboard.dailyArticles()).hasSize(30)
                .first().isEqualTo(new DailyArticles(today.minusDays(29), 1));
        assertThat(dashboard.dailyArticles().get(1).articleCount()).isZero();
        assertThat(dashboard.dailyArticles().get(29)).isEqualTo(new DailyArticles(today, 1));
        assertThat(dashboard.topArticles()).extracting(RankedArticle::articleId)
                .containsExactly(502, 501, 500, 499, 498);
    }

    @Test
    void emptyAuthorReturnsZeroTotalsWithoutCallingInteraction() {
        when(articleMapper.selectPage(any(), any())).thenReturn(new Page<ArticleDO>());

        var dashboard = service.getDashboard(12).orElseThrow();

        assertThat(dashboard.totals()).isEqualTo(new Totals(0, 0, 0, 0, 0));
        assertThat(dashboard.dailyArticles()).hasSize(30).allMatch(point -> point.articleCount() == 0);
        assertThat(dashboard.topArticles()).isEmpty();
        verifyNoInteractions(interactionClient);
    }

    @Test
    void unavailableInteractionDoesNotReturnMisleadingZeroTotals() {
        Page<ArticleDO> page = new Page<ArticleDO>().setRecords(List.of(article(1, LocalDate.now())));
        when(articleMapper.selectPage(any(), any())).thenReturn(page);
        when(interactionClient.getUserFootListByArticleIds(List.of(1)))
                .thenReturn(CommonResult.error(503, "Unavailable"));

        assertThat(service.getDashboard(12)).isEmpty();
    }

    private ArticleDO article(int id, LocalDate date) {
        return ArticleDO.builder().id(id).title("Article " + id).createTime(date.atStartOfDay()).build();
    }
}
