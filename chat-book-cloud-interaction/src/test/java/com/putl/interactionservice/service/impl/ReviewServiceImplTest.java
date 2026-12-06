package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.articleservice.api.ArticleClient;
import com.putl.interactionservice.controller.ReviewController;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.enums.ReviewStatus;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.service.ReviewService;
import com.putl.interactionservice.service.UserFootService;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReviewServiceImplTest {

    @Test
    void publicCommentsQueryRequiresNormalStatus() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ReviewDO.class);
        ReviewMapper reviews = mock(ReviewMapper.class);
        when(reviews.selectList(any(Wrapper.class))).thenAnswer(call -> {
            LambdaQueryWrapper<?> query = call.getArgument(0);
            assertThat(query.getSqlSegment()).contains("status =");
            assertThat(query.getParamNameValuePairs().values()).contains(ReviewStatus.NORMAL.getCode());
            return List.of();
        });
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), mock(UserFootService.class));

        assertThat(service.getByArticleId(42)).isEmpty();
    }

    @Test
    void publicCommentsDoNotRevealCommentsFromAnUnpublishedArticle() {
        ReviewService reviews = mock(ReviewService.class);
        ArticleClient articles = mock(ArticleClient.class);
        when(articles.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of()));
        var controller = new ReviewController(reviews, articles);

        assertThat(controller.getByArticleId(42).getData()).isEmpty();
        verifyNoInteractions(reviews);
    }
}
