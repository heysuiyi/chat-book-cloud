package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.entity.ArticleStatDO;
import com.putl.interactionservice.mapper.ArticleStatMapper;
import com.putl.interactionservice.service.HotArticleRankService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
    private HotArticleRankService hotArticleRankService;
    @InjectMocks
    private UserFootServiceImpl service;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, UserFootDO.class);
        TableInfoHelper.initTableInfo(assistant, ArticleStatDO.class);
        ReflectionTestUtils.setField(service, "baseMapper", userFootMapper);
    }

    @Test
    void getsOnlyActiveArticleCollectionIdsForTheCurrentUser() {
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
    void aRereadUpdatesHistoryEvenWhenItDoesNotCountAsAnotherView() {
        when(userFootMapper.selectOne(any())).thenReturn(FOOT);
        when(hotArticleRankService.tryAcquireViewToken(42, 7)).thenReturn(false);

        assertThat(service.addBrowse(42, 7)).isTrue();

        verify(userFootMapper).recordArticleRead(42, 7);
        verifyNoInteractions(articleStatMapper);
    }

    @Test
    void browseEndpointReturnsTheStoredCountForNewAndRepeatedReads() throws Exception {
        when(userFootMapper.selectOne(any())).thenReturn(FOOT);
        when(hotArticleRankService.tryAcquireViewToken(42, 7)).thenReturn(true, false);
        var updated = ArticleStatDO.builder().articleId(42).viewCount(42L).build();
        when(articleStatMapper.selectOne(any())).thenReturn(
                ArticleStatDO.builder().articleId(42).build(), updated, updated);
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();

        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            for (int read = 0; read < 2; read++) {
                mvc.perform(post("/interaction/foot/browse-with-count").param("articleId", "42"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data").value(42));
            }
        } finally {
            UserContext.remove();
        }

        verify(articleStatMapper).changeCounts(42, 1, 0, 0, 0);
        verify(userFootMapper, times(2)).recordArticleRead(42, 7);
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
        ArticleStatDO rebuiltStat = ArticleStatDO.builder().articleId(missingArticleId)
            .viewCount(15L).praiseCount(7L).commentCount(5L).collectCount(4L).build();
        ArticleStatDO persistedStat = ArticleStatDO.builder().articleId(missingArticleId)
            .viewCount(16L).praiseCount(7L).commentCount(5L).collectCount(4L).build();

        given(articleStatMapper.selectList(any())).willReturn(List.of(existingStat), List.of(persistedStat));
        given(articleStatMapper.aggregateArticleStats(List.of(missingArticleId))).willReturn(List.of(rebuiltStat));

        List<UserFootListVO> result = service.getUserFootListByArticleIds(
            Arrays.asList(existingArticleId, missingArticleId, null, missingArticleId));

        assertThat(result).extracting(UserFootListVO::getArticleId)
            .containsExactly(existingArticleId, missingArticleId, null, missingArticleId);
        assertThat(result.get(0).getArticleId()).isEqualTo(existingArticleId);
        assertThat(result.get(0).getViewCount()).isEqualTo(88L);
        assertThat(result.get(0).getPraiseCount()).isEqualTo(12L);
        assertThat(result.get(0).getCommentCount()).isEqualTo(6L);
        assertThat(result.get(0).getCollectCount()).isEqualTo(3L);

        assertThat(result.get(1).getArticleId()).isEqualTo(missingArticleId);
        assertThat(result.get(1).getViewCount()).isEqualTo(16L);
        assertThat(result.get(1).getPraiseCount()).isEqualTo(7L);
        assertThat(result.get(1).getCommentCount()).isEqualTo(5L);
        assertThat(result.get(1).getCollectCount()).isEqualTo(4L);

        assertThat(result.get(2).getViewCount()).isZero();
        assertThat(result.get(3)).isEqualTo(result.get(1));
        verify(articleStatMapper).insertMissingStats(List.of(rebuiltStat));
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
        when(userFootMapper.selectNotifications(1)).thenReturn(List.of(notification("COLLECT"), notification("BROWSE")));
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
        verify(articleClient).selectIds(List.of(42));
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
    void historyIdsPageDoesNotCallBackIntoTheArticleService() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();
        when(userFootMapper.selectPage(any(Page.class), any())).thenReturn(
                new Page<UserFootDO>(2, 1, 2).setRecords(List.of(FOOT)));
        mvc.perform(get("/interaction/foot/history-ids").param("page", "1").param("size", "1"))
                .andExpect(jsonPath("$.code").value(401));
        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            mvc.perform(get("/interaction/foot/history-ids").param("page", "2").param("size", "1"))
                    .andExpect(jsonPath("$.data.ids[0]").value(42))
                    .andExpect(jsonPath("$.data.total").value(2))
                    .andExpect(jsonPath("$.data.hasMore").value(false));
            verifyNoInteractions(articleClient);
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void historyPageHasMoreWhenEveryArticleOnTheCurrentPageIsUnavailable() throws Exception {
        when(userFootMapper.selectPage(any(Page.class), any())).thenReturn(
                new Page<UserFootDO>(1, 1, 2).setRecords(List.of(FOOT)),
                new Page<UserFootDO>(2, 1, 2).setRecords(List.of(FOOT)));
        when(articleClient.selectIds(List.of(42))).thenReturn(
                CommonResult.success(List.of()), CommonResult.success(List.of(ARTICLE)));
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();

        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            mvc.perform(get("/interaction/foot/history-page").param("page", "1").param("size", "1"))
                    .andExpect(jsonPath("$.data.items").isEmpty())
                    .andExpect(jsonPath("$.data.hasMore").value(true));
            mvc.perform(get("/interaction/foot/history-page").param("page", "2").param("size", "1"))
                    .andExpect(jsonPath("$.data.items[0].id").value(42))
                    .andExpect(jsonPath("$.data.hasMore").value(false));
        } finally {
            UserContext.remove();
        }
    }

    @Test
    void historyPageRequiresASessionAndValidPagination() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new UserFootController(service)).build();
        mvc.perform(get("/interaction/foot/history-page").param("page", "1").param("size", "10"))
                .andExpect(jsonPath("$.code").value(401));
        UserContext.setUser(UserInfo.builder().userId("7").build());
        try {
            mvc.perform(get("/interaction/foot/history-page").param("page", "0").param("size", "10"))
                    .andExpect(jsonPath("$.code").value(400));
        } finally {
            UserContext.remove();
        }
        verifyNoInteractions(userFootMapper, articleClient);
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
        when(userFootMapper.selectNotifications(1)).thenReturn(List.of(notification("COLLECT")));
        when(articleClient.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of(ARTICLE)));
        when(userClient.getUsersByIds(List.of(7))).thenReturn(CommonResult.error(500, "User service unavailable"));

        assertThat(service.getNotifications(1)).singleElement().satisfies(notification -> {
            assertThat(notification.getSenderName()).isNull();
            assertThat(notification.getArticleTitle()).isEqualTo(ARTICLE.getTitle());
        });
    }

    private NotificationVO notification(String action) {
        return NotificationVO.builder()
            .id(FOOT.getId()).senderId(FOOT.getUserId()).articleId(FOOT.getDocumentId()).actionType(action).build();
    }
}
