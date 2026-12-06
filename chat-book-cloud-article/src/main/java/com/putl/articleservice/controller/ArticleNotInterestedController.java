package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.ArticleNotInterestedVO;
import com.putl.articleservice.service.ArticleNotInterestedService;
import com.putl.articleservice.utils.PageResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/article/recommendation-feedback/not-interested")
@RequiredArgsConstructor
public class ArticleNotInterestedController {

    private final ArticleNotInterestedService feedback;

    @GetMapping
    public CommonResult<PageResult<ArticleNotInterestedVO>> list(@RequestParam(defaultValue = "1") String pageNo,
                                                                 @RequestParam(defaultValue = "20") String pageSize) {
        return CommonResult.success(feedback.list(currentReaderId(), Integer.parseInt(pageNo), Integer.parseInt(pageSize)));
    }

    @GetMapping("/{articleId}")
    public CommonResult<Boolean> status(@PathVariable String articleId) {
        return CommonResult.success(feedback.isNotInterested(currentReaderId(), Integer.parseInt(articleId)));
    }

    @PutMapping("/{articleId}")
    public CommonResult<Void> markNotInterested(@PathVariable String articleId) {
        feedback.markNotInterested(currentReaderId(), Integer.parseInt(articleId));
        return CommonResult.success();
    }

    @DeleteMapping("/{articleId}")
    public CommonResult<Void> undo(@PathVariable String articleId) {
        feedback.undo(currentReaderId(), Integer.parseInt(articleId));
        return CommonResult.success();
    }

    private int currentReaderId() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            throw new AuthenticationException("请先登录");
        }
        return Integer.parseInt(userId);
    }
}
