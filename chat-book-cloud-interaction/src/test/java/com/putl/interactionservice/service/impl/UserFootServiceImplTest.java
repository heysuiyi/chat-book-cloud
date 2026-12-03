package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.articleservice.api.ArticleClient;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.entity.ArticleStatDO;
import com.putl.interactionservice.entity.UserFootDO;
import com.putl.interactionservice.mapper.ArticleStatMapper;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.mapper.UserFootMapper;
import com.putl.interactionservice.mapper.dto.ArticleCommentCountAggregate;
import com.putl.interactionservice.mapper.dto.ArticleFootStatAggregate;
import com.putl.interactionservice.service.HotArticleRankService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class UserFootServiceImplTest {

    @Mock
    private UserFootMapper userFootMapper;

    @Mock
    private ArticleClient articleClient;

    @Mock
    private ArticleStatMapper articleStatMapper;

    @Mock
    private ReviewMapper reviewMapper;

    @Mock
    private HotArticleRankService hotArticleRankService;

    @InjectMocks
    private UserFootServiceImpl userFootService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(userFootService, "baseMapper", userFootMapper);
    }

    @Test
    void getsOnlyActiveArticleCollectionIdsForTheCurrentUser() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), UserFootDO.class);
        given(userFootMapper.<Integer>selectObjs(any())).willAnswer(invocation -> {
            LambdaQueryWrapper<UserFootDO> query = invocation.getArgument(0);
            assertThat(query.getSqlSelect()).isEqualTo("document_id");
            assertThat(query.getSqlSegment())
                .contains("user_id =", "document_type =", "collection_stat =")
                .doesNotContain("document_user_id");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(42, 1, 1);
            return List.of(81, 93);
        });

        assertThat(userFootService.getCollectedArticleIds(42)).containsExactly(81, 93);
    }

    @Test
    void getUserFootListByArticleIdsShouldBackfillMissingArticleStat() {
        Integer existingArticleId = 24;
        Integer missingArticleId = 25;
        ArticleStatDO existingStat = ArticleStatDO.builder()
                .articleId(existingArticleId)
                .viewCount(88L)
                .praiseCount(12L)
                .commentCount(6L)
                .collectCount(3L)
                .build();
        ArticleFootStatAggregate footAggregate = new ArticleFootStatAggregate();
        footAggregate.setArticleId(missingArticleId);
        footAggregate.setTotalCount(15L);
        footAggregate.setReadCount(0L);
        footAggregate.setPraiseCount(7L);
        footAggregate.setCollectCount(4L);
        ArticleCommentCountAggregate commentAggregate = new ArticleCommentCountAggregate();
        commentAggregate.setArticleId(missingArticleId);
        commentAggregate.setCommentCount(5L);

        given(articleStatMapper.selectList(any())).willReturn(List.of(existingStat));
        given(userFootMapper.aggregateArticleStats(any())).willReturn(List.of(footAggregate));
        given(reviewMapper.countByArticleIds(any())).willReturn(List.of(commentAggregate));

        List<UserFootListVO> result = userFootService.getUserFootListByArticleIds(List.of(existingArticleId, missingArticleId));

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getArticleId()).isEqualTo(existingArticleId);
        assertThat(result.get(0).getViewCount()).isEqualTo(88L);
        assertThat(result.get(0).getPraiseCount()).isEqualTo(12L);
        assertThat(result.get(0).getCommentCount()).isEqualTo(6L);
        assertThat(result.get(0).getCollectCount()).isEqualTo(3L);

        assertThat(result.get(1).getArticleId()).isEqualTo(missingArticleId);
        assertThat(result.get(1).getViewCount()).isEqualTo(15L);
        assertThat(result.get(1).getPraiseCount()).isEqualTo(7L);
        assertThat(result.get(1).getCommentCount()).isEqualTo(5L);
        assertThat(result.get(1).getCollectCount()).isEqualTo(4L);

        ArgumentCaptor<ArticleStatDO> statCaptor = ArgumentCaptor.forClass(ArticleStatDO.class);
        verify(articleStatMapper).insert(statCaptor.capture());
        ArticleStatDO rebuiltStat = statCaptor.getValue();
        assertThat(rebuiltStat.getArticleId()).isEqualTo(missingArticleId);
        assertThat(rebuiltStat.getViewCount()).isEqualTo(15L);
        assertThat(rebuiltStat.getPraiseCount()).isEqualTo(7L);
        assertThat(rebuiltStat.getCommentCount()).isEqualTo(5L);
        assertThat(rebuiltStat.getCollectCount()).isEqualTo(4L);
    }
}
