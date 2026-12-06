package com.putl.articleservice.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.articleservice.controller.vo.ArticleListVO;
import com.putl.articleservice.enums.ArticleStatus;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.service.ArticleListCacheService;
import com.putl.articleservice.service.ArticlePageService;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 文章列表首页缓存服务实现
 * 最新/标签列表缓存使用较长 TTL，热榜第一页使用短 TTL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleListCacheServiceImpl implements ArticleListCacheService {

    private final ArticlePageService articlePageService;
    private final ArticleMapper articleMapper;
    private final CacheManager cacheManager;

    @Override
    public PageResult<ArticleListVO> getNewPage(Integer pageNo, Integer pageSize) {
        return getPublicPage("articleListCache", "new:" + pageNo + ":" + pageSize,
                () -> articlePageService.getNewPage(pageNo, pageSize));
    }

    @Override
    public PageResult<ArticleListVO> getHotPage(Integer pageNo, Integer pageSize) {
        return getPublicPage("hotArticleListCache", "hot:" + pageNo + ":" + pageSize,
                () -> articlePageService.getHotPage(pageNo, pageSize));
    }

    @Override
    public PageResult<ArticleListVO> getTodayHotPage(Integer pageNo, Integer pageSize) {
        return articlePageService.getTodayHotPage(pageNo, pageSize);
    }

    @Override
    public PageResult<ArticleListVO> getTagPage(Integer pageNo, Integer pageSize, String authorTagName) {
        return getPublicPage("articleListCache", "tag:" + authorTagName + ":" + pageNo + ":" + pageSize,
                () -> articlePageService.getTagPage(pageNo, pageSize, authorTagName));
    }

    private PageResult<ArticleListVO> getPublicPage(String cacheName, String key,
                                                     Supplier<PageResult<ArticleListVO>> loadPage) {
        var cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            return loadPage.get();
        }
        var cached = cache.get(key);
        if (cached != null && cached.get() instanceof PageResult<?> raw) {
            // A request that started before the moderation commit can refill a previously evicted page.
            @SuppressWarnings("unchecked")
            var page = (PageResult<ArticleListVO>) raw;
            var ids = page.getList().stream().map(ArticleListVO::getId).distinct().toList();
            Map<Integer, ArticleDO> publicArticles = ids.isEmpty() ? Map.of() : articleMapper.selectList(Wrappers.<ArticleDO>lambdaQuery()
                    .select(ArticleDO::getId, ArticleDO::getTitle, ArticleDO::getAbstractText)
                    .in(ArticleDO::getId, ids).eq(ArticleDO::getStatus, ArticleStatus.PUBLISHED)
                    .isNull(ArticleDO::getModerationId)).stream()
                    .collect(Collectors.toMap(ArticleDO::getId, article -> article));
            if (publicArticles.size() == ids.size() && page.getList().stream().allMatch(cachedArticle -> {
                var article = publicArticles.get(cachedArticle.getId());
                return article != null && Objects.equals(article.getTitle(), cachedArticle.getTitle())
                        && Objects.equals(article.getAbstractText(), cachedArticle.getAbstractText());
            })) {
                return page;
            }
            cache.evict(key);
        }
        var page = loadPage.get();
        if (!page.getList().isEmpty()) {
            cache.put(key, page);
        }
        return page;
    }

    @Override
    @CacheEvict(value = "articleListCache", allEntries = true)
    public void evictNewCache() {
        log.debug("Evict new cache");
    }

    @Override
    @CacheEvict(value = "hotArticleListCache", allEntries = true)
    public void evictHotCache() {
        log.debug("Evict hot cache");
    }

    @Override
    @CacheEvict(value = "hotArticleListCache", allEntries = true)
    public void evictTodayHotCache() {
        log.debug("Evict todayHot cache");
    }
}
