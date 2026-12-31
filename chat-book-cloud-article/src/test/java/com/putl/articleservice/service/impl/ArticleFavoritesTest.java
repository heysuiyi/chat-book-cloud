package com.putl.articleservice.service.impl;

import com.putl.interactionservice.api.dto.HistoryIds;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.articleservice.controller.ArticlePageController;
import com.putl.articleservice.controller.dto.PageRequestDTO;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.exception.BusinessException;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.utils.PageResult;
import com.putl.interactionservice.api.InteractionClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ArticleFavoritesTest {
    private static final String USER_ID = "42";
    private static final String SECRET = "test-secret";
    private static final String TOKEN = InternalTokenUtil.generateSignature(USER_ID + "::null", SECRET);

    @Mock
    private InteractionClient interactionClient;
    private ArticlePagePageServiceImpl service;
    private ArticlePageController controller;
    private PageRequestDTO request;

    @BeforeEach
    void setUp() {
        service = spy(new ArticlePagePageServiceImpl());
        ReflectionTestUtils.setField(service, "interactionClient", interactionClient);
        ReflectionTestUtils.setField(service, "internalSecret", SECRET);
        controller = new ArticlePageController(service, null, null);
        request = new PageRequestDTO();
        request.setPageNo(1);
        request.setPageSize(15);
        UserContext.setUser(UserInfo.builder().userId(USER_ID).build());
    }

    @AfterEach
    void clearUser() {
        UserContext.remove();
    }

    @Test
    void personalListsRequireAValidUserId() {
        UserContext.remove();
        assertThat(controller.getUserHistoryPage(request).getCode()).isEqualTo(401);
        assertThat(controller.getUserCollectPage(request).getCode()).isEqualTo(401);
        assertThat(controller.getUserDraftArticlePage(request).getCode()).isEqualTo(401);
        assertThat(controller.getManagedArticlePage(request, null).getCode()).isEqualTo(401);
        assertThat(controller.getUserArticlePage(request).getCode()).isEqualTo(401);
        UserContext.setUser(UserInfo.builder().userId("invalid").build());
        assertThat(controller.getUserHistoryPage(request).getCode()).isEqualTo(401);
    }

    @Test
    void historyUsesReadingOrderAndKeepsTheTotalWhenAnArticleIsHidden() {
        var ids = List.of(81, 77, 83);
        var first = ArticleListVO.builder().id(81).userId(99).build();
        var last = ArticleListVO.builder().id(83).userId(67).build();
        when(interactionClient.getHistoryIds(USER_ID, TOKEN, 1, 15))
                .thenReturn(CommonResult.success(new HistoryIds(ids, 16, true)));
        doReturn(List.of(last, first)).when(service).selectIds(ids);

        var history = controller.getUserHistoryPage(request).getData();

        assertThat(history.getList()).containsExactly(first, last);
        assertThat(history.getTotal()).isEqualTo(16);
    }

    @Test
    void returnsCollectedPublishedArticlesIncludingOtherAuthors() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ArticleDO.class);
        when(interactionClient.getCollectedArticleIds(USER_ID, TOKEN)).thenReturn(CommonResult.success(List.of(81)));
        ArticleListVO article = ArticleListVO.builder().id(81).userId(99).build();
        doAnswer(invocation -> {
            LambdaQueryWrapper<ArticleDO> query = invocation.getArgument(2);
            assertThat(query.getSqlSegment()).contains("status =", "id IN").doesNotContain("user_id");
            assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(ArticleStatus.PUBLISHED, 81);
            return new PageResult<>(List.of(article), 1L);
        }).when(service).toBean(eq(1), eq(15), any());

        CommonResult<PageResult<ArticleListVO>> response = controller.getUserCollectPage(request);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData().getList()).containsExactly(article);
        assertThat(response.getData().getTotal()).isEqualTo(1);
    }

    @Test
    void returnsAnEmptyPageWithoutRunningAnArticleQuery() {
        when(interactionClient.getCollectedArticleIds(USER_ID, TOKEN)).thenReturn(CommonResult.success(List.of()));

        CommonResult<PageResult<ArticleListVO>> response = controller.getUserCollectPage(request);

        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData().getList()).isEmpty();
        assertThat(response.getData().getTotal()).isZero();
        verify(service, never()).toBean(anyInt(), anyInt(), any());
    }

    @Test
    void reportsAnUnavailableInteractionServiceWithoutRunningAnArticleQuery() {
        when(interactionClient.getCollectedArticleIds(USER_ID, TOKEN))
            .thenReturn(CommonResult.error(503, "收藏记录暂时无法加载"));

        assertThatExceptionOfType(BusinessException.class)
            .isThrownBy(() -> controller.getUserCollectPage(request))
            .satisfies(error -> assertThat(error.getCode()).isEqualTo(503));
        verify(service, never()).toBean(anyInt(), anyInt(), any());
    }
}
