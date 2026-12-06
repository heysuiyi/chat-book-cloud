package com.putl.articleservice.controller;

import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CommentReadingControllerTest {
    @Test
    void returnsOnlyThePublicSnapshotAndExcludesHiddenMarkup() {
        var articles = mock(ArticleMapper.class);
        var contents = mock(ArticleInfoMapper.class);
        var controller = new CommentReadingController(articles, contents);
        String secret = "snapshot-test";
        ReflectionTestUtils.setField(controller, "secret", secret);
        String token = InternalTokenUtil.generateSignature(CommentReading.SNAPSHOT_PATH + "/42", secret);
        assertThat(controller.snapshot(43, token).getCode()).isEqualTo(403);
        verifyNoInteractions(articles);

        var article = ArticleDO.builder().status(ArticleStatus.DRAFT).title("批次").build();
        when(articles.selectById(42)).thenReturn(article);
        assertThat(controller.snapshot(42, token).getData()).isNull();
        article.setStatus(ArticleStatus.PUBLISHED);
        article.setModerationId(10);
        assertThat(controller.snapshot(42, token).getData()).isNull();
        verifyNoInteractions(contents);

        article.setModerationId(null);
        var body = ArticleInfoDO.builder().contentFormat("MARKDOWN")
                .content("## 正文\n\n按清单**逐件**复核。\n\n<script>内部标记</script>\n\n<div hidden>隐藏内容</div>").build();
        when(contents.selectOne(any())).thenReturn(body);
        var snapshot = controller.snapshot(42, token).getData();
        assertThat(snapshot.text()).isEqualTo("正文\n\n按清单逐件复核。");
        assertThat(snapshot.version()).hasSize(64);
        body.setContent("新的正文");
        assertThat(controller.snapshot(42, token).getData().version()).isNotEqualTo(snapshot.version());
    }
}
