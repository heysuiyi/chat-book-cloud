package com.putl.articleservice.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.mapper.ArticleInfoMapper;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleInfoDO;
import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import lombok.RequiredArgsConstructor;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.stream.Collectors;

@RestController
@RequiredArgsConstructor
public class CommentReadingController {
    private static final Parser MARKDOWN = Parser.builder().build();
    private static final HtmlRenderer HTML = HtmlRenderer.builder().sanitizeUrls(true).build();
    private static final String PUBLIC_BLOCKS = "p, h1, h2, h3, h4, h5, h6, li, dt, dd, pre, th, td, figcaption";

    private final ArticleMapper articles;
    private final ArticleInfoMapper contents;

    @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}")
    private String secret;

    @GetMapping(CommentReading.SNAPSHOT_PATH)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CommonResult<CommentReading.Snapshot> snapshot(
            @RequestParam Integer articleId,
            @RequestHeader(CommentReading.TOKEN_HEADER) String token) {
        if (!InternalTokenUtil.verifySignature(CommentReading.SNAPSHOT_PATH + "/" + articleId, token, secret)) {
            return CommonResult.error(403, "无权访问阅读资料");
        }
        var article = articles.selectById(articleId);
        if (article == null || !article.isPubliclyVisible()) return CommonResult.success(null);
        var info = contents.selectOne(Wrappers.<ArticleInfoDO>lambdaQuery().eq(ArticleInfoDO::getArticleId, articleId));
        if (info == null) return CommonResult.success(null);
        String title = Objects.toString(article.getTitle(), "");
        String body = Objects.toString(info.getContent(), "");
        String format = Objects.toString(info.getContentFormat(), "");
        String version = fingerprint(title, format, body, Objects.toString(article.getUpdateTime(), ""));
        String text = readableText("MARKDOWN".equalsIgnoreCase(format) ? HTML.render(MARKDOWN.parse(body)) : body);
        return CommonResult.success(new CommentReading.Snapshot(version, title, text));
    }

    static String readableText(String html) {
        var body = Jsoup.parse(html).body();
        body.select("base, embed, form, iframe, link, meta, object, script, style, template, noscript, [hidden], [aria-hidden=true]").remove();
        var blocks = body.select(PUBLIC_BLOCKS).stream()
                .filter(block -> block.select(PUBLIC_BLOCKS).stream().noneMatch(child -> child != block))
                .map(Element::text).filter(text -> !text.isBlank()).collect(Collectors.joining("\n\n"));
        return blocks.isEmpty() ? body.text() : blocks;
    }

    private String fingerprint(String... fields) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                digest.update(Integer.toString(field.length()).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) ':');
                digest.update(field.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
