package com.putl.articleservice.service;

import com.putl.articleservice.controller.vo.ArticleNotInterestedVO;
import com.putl.articleservice.exception.ArticleNotFoundException;
import com.putl.articleservice.mapper.ArticleNotInterestedMapper;
import com.putl.articleservice.utils.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ArticleNotInterestedService {

    private final ArticleNotInterestedMapper feedback;

    @Transactional
    public void markNotInterested(int readerId, int articleId) {
        validateArticleId(articleId);
        if (feedback.lockPublicArticle(articleId) == null) {
            throw new ArticleNotFoundException(articleId);
        }
        feedback.save(readerId, articleId);
    }

    public void undo(int readerId, int articleId) {
        validateArticleId(articleId);
        feedback.remove(readerId, articleId);
    }

    public boolean isNotInterested(int readerId, int articleId) {
        validateArticleId(articleId);
        return feedback.contains(readerId, articleId);
    }

    @Transactional(readOnly = true)
    public PageResult<ArticleNotInterestedVO> list(int readerId, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("无效的分页参数");
        }
        long offset = (pageNo - 1L) * pageSize;
        long total = feedback.count(readerId);
        if (offset >= total) return PageResult.empty(total);
        return new PageResult<>(feedback.selectPage(readerId, offset, pageSize), total);
    }

    private void validateArticleId(int articleId) {
        if (articleId <= 0) {
            throw new IllegalArgumentException("无效的文章 ID");
        }
    }
}
