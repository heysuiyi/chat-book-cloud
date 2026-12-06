package com.putl.interactionservice.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.putl.articleservice.api.ArticleClient;
import com.putl.interactionservice.controller.ReviewController;
import com.putl.interactionservice.controller.vo.ReviewVO;
import com.putl.interactionservice.entity.ReviewDO;
import com.putl.interactionservice.enums.ReviewStatus;
import com.putl.interactionservice.mapper.ReviewMapper;
import com.putl.interactionservice.reading.CommentReadingService;
import com.putl.interactionservice.service.ReviewService;
import com.putl.interactionservice.service.ReviewService.ModerationResult;
import com.putl.interactionservice.service.UserFootService;
import com.putl.userservice.api.UserClient;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.context.UserInfo;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReviewServiceImplTest {

    @BeforeEach
    void setUser() {
        UserContext.setUser(UserInfo.builder().userId("8").build());
    }

    @AfterEach
    void clearUser() {
        UserContext.remove();
    }

    @Test
    void repliesKeepTheDirectParentInsteadOfTheRootComment() {
        var parent = new ReviewDO();
        parent.setId(37);
        parent.setParentId(12);
        parent.setTextId(42);
        parent.setStatus(ReviewStatus.NORMAL.getCode());
        ReviewMapper reviews = mock(ReviewMapper.class);
        when(reviews.selectById(37)).thenReturn(parent);
        when(reviews.insert(any(ReviewDO.class))).thenAnswer(call -> {
            ReviewDO reply = call.getArgument(0);
            assertThat(reply.getParentId()).isEqualTo(37);
            assertThat(reply.getTextId()).isEqualTo(42);
            return 1;
        });
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), mock(UserFootService.class), mock(CommentReadingService.class));

        assertThat(service.save(comment(37))).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"43,0", "42,1", "42,2", "0,0"})
    void rejectedParentsDoNotCreateCommentsOrChangeStatistics(int article, int status) {
        ReviewMapper reviews = mock(ReviewMapper.class);
        var stats = mock(UserFootService.class);
        if (article != 0) {
            var parent = new ReviewDO();
            parent.setTextId(article);
            parent.setStatus(status);
            when(reviews.selectById(37)).thenReturn(parent);
        }
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), stats, mock(CommentReadingService.class));

        assertThatThrownBy(() -> service.save(comment(37))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(stats);
        verify(reviews, never()).insert(any(ReviewDO.class));
    }

    @Test
    void onlyStructuredMentionEnqueuesReading() {
        ReviewMapper reviews = mock(ReviewMapper.class);
        var reading = mock(CommentReadingService.class);
        when(reviews.insert(any(ReviewDO.class))).thenAnswer(call -> {
            ReviewDO saved = call.getArgument(0);
            saved.setId(11);
            return 1;
        });
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), mock(UserFootService.class), reading);
        var plain = comment(0);
        plain.setContent("引用：`@AI`");
        assertThat(service.save(plain)).isTrue();
        verifyNoInteractions(reading);

        var question = comment(0);
        question.setMention("AI");
        assertThat(service.save(question)).isTrue();
        verify(reading).validateMention(question.getContent(), 42, 0);
        verify(reading).enqueue(org.mockito.ArgumentMatchers.argThat(row -> row.getId() == 11));
    }

    @ParameterizedTest
    @CsvSource({
            "hide, 0, , SUCCESS, 2",
            "hide, 2, , SUCCESS,",
            "hide, 1, , CONFLICT,",
            "restore, 2, , SUCCESS, 0",
            "restore, 0, , SUCCESS,",
            "restore, 1, , CONFLICT,",
            "delete, 0, 0, SUCCESS, 1",
            "delete, 2, 0, CONFLICT,",
            "delete, 2, 2, SUCCESS, 1",
            "delete, 2, , SUCCESS, 1",
            "delete, 1, 2, SUCCESS,",
            "delete, , , NOT_FOUND,"
    })
    void moderationChecksLockedStatusBeforeWriting(String action, Integer current, Integer expected,
                                                    ModerationResult result, Integer updated) {
        var reviews = mock(ReviewMapper.class);
        if (current != null) {
            var stored = new ReviewDO();
            stored.setStatus(current);
            when(reviews.lockReview(11)).thenReturn(stored);
        }
        when(reviews.updateById(any(ReviewDO.class))).thenReturn(1);
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), mock(UserFootService.class),
                mock(CommentReadingService.class));

        assertThat(switch (action) {
            case "hide" -> service.hideReview(11);
            case "restore" -> service.restoreReview(11);
            case "delete" -> service.deleteReview(11, expected);
            default -> throw new AssertionError(action);
        }).isEqualTo(result);

        verify(reviews).lockReview(11);
        if (updated == null) {
            verify(reviews, never()).updateById(any(ReviewDO.class));
        } else {
            verify(reviews).updateById(argThat((ReviewDO row) ->
                    row.getId() == 11 && updated.equals(row.getStatus()) && row.getUpdateTime() != null));
        }
    }

    private ReviewVO comment(int parentId) {
        var comment = new ReviewVO();
        comment.setArticleId(42);
        comment.setParentId(parentId);
        comment.setContent("文章里的维护成本是怎么计算的？");
        return comment;
    }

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
        var service = new ReviewServiceImpl(reviews, mock(UserClient.class), mock(UserFootService.class), mock(CommentReadingService.class));

        assertThat(service.getByArticleId(42)).isEmpty();
    }

    @Test
    void publicCommentsDoNotRevealCommentsFromAnUnpublishedArticle() {
        ReviewService reviews = mock(ReviewService.class);
        ArticleClient articles = mock(ArticleClient.class);
        when(articles.selectIds(List.of(42))).thenReturn(CommonResult.success(List.of()));
        var controller = new ReviewController(reviews, articles, mock(CommentReadingService.class));

        assertThat(controller.getByArticleId(42).getData()).isEmpty();
        verifyNoInteractions(reviews);
    }
}
