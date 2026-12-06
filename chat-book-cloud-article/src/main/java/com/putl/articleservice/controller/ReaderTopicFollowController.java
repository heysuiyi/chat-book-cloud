package com.putl.articleservice.controller;

import com.putl.articleservice.controller.vo.FollowedTopicVO;
import com.putl.articleservice.controller.vo.ReaderTopicOptionVO;
import com.putl.articleservice.service.ReaderTopicFollowService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/article/reader-topics")
@RequiredArgsConstructor
public class ReaderTopicFollowController {

    private final ReaderTopicFollowService readerTopics;

    @GetMapping
    public CommonResult<List<FollowedTopicVO>> list() {
        return CommonResult.success(readerTopics.listFollowedTopics(currentReaderId()));
    }

    @GetMapping("/catalog")
    public CommonResult<List<ReaderTopicOptionVO>> catalog() {
        return CommonResult.success(readerTopics.listTopicOptions(currentReaderId()));
    }

    @PutMapping("/{topicId}")
    public CommonResult<Void> follow(@PathVariable String topicId) {
        readerTopics.followTopic(currentReaderId(), Integer.parseInt(topicId));
        return CommonResult.success();
    }

    @DeleteMapping("/{topicId}")
    public CommonResult<Void> unfollow(@PathVariable String topicId) {
        readerTopics.unfollowTopic(currentReaderId(), Integer.parseInt(topicId));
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
