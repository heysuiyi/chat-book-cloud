package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.entity.ArticleStatDO;
import com.putl.interactionservice.mapper.ArticleStatMapper;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.mapper.dto.ArticleCommentCountAggregate;
import com.putl.interactionservice.mapper.dto.ArticleFootStatAggregate;
import com.putl.interactionservice.service.HotArticleRankService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.interactionservice.controller.UserFootController;
import com.putl.interactionservice.controller.vo.NotificationVO;
import com.putl.interactionservice.entity.UserFootDO;
import com.putl.interactionservice.mapper.UserFootMapper;
import com.putl.userservice.api.UserClient;
import com.putl.userservice.api.dto.UserResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UserFootServiceImplTest {
    private static final UserFootDO FOOT = UserFootDO.builder().id(1).userId(7).documentId(42).build();
    private static final ArticleListVO ARTICLE = ArticleListVO.builder().id(42).title("浏览过的文章").build();

    @Mock
    private UserFootMapper userFootMapper;
    @Mock
    private ArticleClient articleClient;
    @Mock
    private UserClient userClient;
    @Mock
    private ArticleStatMapper articleStatMapper;
    @Mock
    private ReviewMapper reviewMapper;
    @Mock
    private HotArticleRankService hotArticleRankService;
    @InjectMocks
    private UserFootServiceImpl service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", userFootMapper);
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

        assertThat(service.getCollectedArticleIds(42)).containsExactly(81, 93);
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

        List<UserFootListVO> result = service.getUserFootListByArticleIds(List.of(existingArticleId, missingArticleId));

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

    @Test
    void articleBatchRequestUsesTheArticleServiceRoute() throws NoSuchMethodException {
        var request = new SpringMvcContract().parseAndValidateMetadata(
                ArticleClient.class, ArticleClient.class.getMethod("selectIds", List.class)).template();

        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/article/ids");
    }

    @Test
    void browsingHistoryEndpointReturnsArticlesForTheSignedInUser() throws Exception {
        when(userFootMapper.selectPage(any(Page.class), any()))
                .thenReturn(new Page<UserFootDO>(1, 10).setRecords(List.of(FOOT)));
        when(articleClient.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of(ARTICLE)));
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();

        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            mvc.perform(get("/interaction/foot/getHistory").param("page", "1").param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].id").value(42))
                    .andExpect(jsonPath("$.data[0].title").value(ARTICLE.getTitle()));
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void notificationsResolveTitlesAndBatchSenderNamesAcrossActions() {
        when(userFootMapper.selectList(any())).thenReturn(List.of(), List.of(FOOT), List.of(), List.of(FOOT));
        when(articleClient.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of(ARTICLE)));
        when(userClient.getUsersByIds(List.of(7))).thenReturn(CommonResult.success(
                List.of(UserResult.builder().id(7).username("小林").build())));

        List<NotificationVO> notifications = service.getNotifications(1);

        assertThat(notifications).extracting(NotificationVO::getActionType).containsExactly("COLLECT", "BROWSE");
        assertThat(notifications).allSatisfy(notification -> {
            assertThat(notification.getSenderName()).isEqualTo("小林");
            assertThat(notification.getArticleTitle()).isEqualTo(ARTICLE.getTitle());
        });
        verify(userClient).getUsersByIds(List.of(7));
    }

    @Test
    void historyReturnsAnEmptyListWithoutCallingArticleServiceWhenThereAreNoRecords() {
        when(userFootMapper.selectPage(any(Page.class), any())).thenReturn(new Page<UserFootDO>(1, 10));

        var response = service.getHistory(7, 1, 10);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData()).isEmpty();
        verifyNoInteractions(articleClient);
    }

    @Test
    void historyEndpointReturnsAnErrorWhenArticleLookupFails() throws Exception {
        when(userFootMapper.selectPage(any(Page.class), any()))
                .thenReturn(new Page<UserFootDO>(1, 10).setRecords(List.of(FOOT)));
        when(articleClient.selectIds(List.of(42))).thenReturn(CommonResult.error(500, "Article service unavailable"));
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();

        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            mvc.perform(get("/interaction/foot/getHistory").param("page", "1").param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(503))
                    .andExpect(jsonPath("$.msg").value("浏览历史加载失败"));
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void userLookupFailureKeepsTheNotificationAndItsArticleTitle() {
        when(userFootMapper.selectList(any())).thenReturn(List.of(), List.of(FOOT), List.of(), List.of());
        when(articleClient.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of(ARTICLE)));
        when(userClient.getUsersByIds(List.of(7))).thenReturn(CommonResult.error(500, "User service unavailable"));

        assertThat(service.getNotifications(1)).singleElement().satisfies(notification -> {
            assertThat(notification.getSenderName()).isNull();
            assertThat(notification.getArticleTitle()).isEqualTo(ARTICLE.getTitle());
        });
    }
}
