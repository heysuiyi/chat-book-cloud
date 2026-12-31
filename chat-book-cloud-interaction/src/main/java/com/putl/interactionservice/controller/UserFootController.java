package com.putl.interactionservice.controller;

import com.putl.interactionservice.api.dto.HistoryIds;
import com.putl.articleservice.api.dto.ArticleListVO;
import com.putl.interactionservice.service.UserFootService;
import com.putl.interactionservice.controller.vo.NotificationVO;
import com.putl.interactionservice.controller.vo.HistoryPageVO;
import com.putl.interactionservice.controller.vo.UserFootListVO;
import com.putl.interactionservice.controller.vo.UserFootVO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.pojo.ErrorType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.IntFunction;

@Tag(name = "互动服务-足迹接口")
@RestController
@RequestMapping("/interaction/foot")
@RequiredArgsConstructor
@Slf4j
public class UserFootController {
    private final UserFootService userFootService;

    @Operation(summary = "添加浏览记录")
    @PostMapping("/browse")
    public boolean addBrowse(@RequestParam Integer articleId) {
        return userFootService.addBrowse(articleId, browseUserId());
    }

    @Operation(summary = "记录浏览并返回当前文章阅读数")
    @PostMapping("/browse-with-count")
    public CommonResult<Long> addBrowseAndGetViewCount(@RequestParam Integer articleId) {
        return CommonResult.success(userFootService.addBrowseAndGetViewCount(articleId, browseUserId()));
    }

    private Integer browseUserId() {
        String userId = UserContext.getUserId();
        return userId == null ? null : Integer.parseInt(userId);
    }

    @Operation(summary = "更新点赞记录")
    @PostMapping("/praise")
    public CommonResult<Integer> updatePraise(@RequestParam Integer articleId) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        int praise = userFootService.updatePraise(articleId, Integer.parseInt(userId));
        return CommonResult.success(praise);
    }

    @Operation(summary = "更新收藏记录")
    @PostMapping("/collection")
    public CommonResult<Integer> updateCollection(@RequestParam Integer articleId) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        int collection = userFootService.updateCollection(articleId, Integer.parseInt(userId));
        return CommonResult.success(collection);
    }

    @Operation(summary = "获取当前用户收藏的文章 ID")
    @GetMapping("/collectedArticleIds")
    public CommonResult<List<Integer>> getCollectedArticleIds() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        return CommonResult.success(userFootService.getCollectedArticleIds(Integer.parseInt(userId)));
    }

    @Operation(summary = "更新评论记录")
    @PostMapping("/comment")
    public CommonResult<Integer> updateComment(@RequestParam Integer articleId) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        int comment = userFootService.updateComment(articleId, Integer.parseInt(userId));
        return CommonResult.success(comment);
    }

    @Operation(summary = "获取用户足迹信息")
    @GetMapping("/getUserFoot")
    public UserFootVO getUserFoot(@RequestParam Integer articleId, @RequestParam Integer userId) {
        return userFootService.getUserFoot(articleId, userId);
    }

    @Operation(summary = "获取文章列表数据")
    @GetMapping("/getUserFootList")
    public UserFootListVO getUserFootList(@RequestParam Integer articleId) {
        return userFootService.getUserFootList(articleId);
    }

    @Operation(summary = "批量获取文章列表数据")
    @PostMapping("/getUserFootListByArticleIds")
    public CommonResult<List<UserFootListVO>> getUserFootListByArticleIds(@RequestBody List<Integer> articleIds) {
        List<UserFootListVO> result = userFootService.getUserFootListByArticleIds(articleIds);
        return CommonResult.success(result);
    }

    @Operation(summary = "获取用户浏览记录")
    @GetMapping("/getHistory")
    public CommonResult<List<ArticleListVO>> getHistory(@RequestParam("page") Integer page, @RequestParam("size") Integer size) {
        log.info("Entering getHistory interface: page={}, size={}", page, size);
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        return userFootService.getHistory(Integer.parseInt(userId), page, size);
    }

    @Operation(summary = "分页获取用户浏览记录")
    @GetMapping("/history-page")
    public CommonResult<HistoryPageVO> getHistoryPage(@RequestParam int page, @RequestParam int size) {
        return historyPage(page, size, id -> userFootService.getHistoryPage(id, page, size));
    }

    @GetMapping("/history-ids")
    public CommonResult<HistoryIds> getHistoryIds(@RequestParam int page, @RequestParam int size) {
        return historyPage(page, size, id -> CommonResult.success(userFootService.getHistoryIds(id, page, size)));
    }

    private <T> CommonResult<T> historyPage(int page, int size, IntFunction<CommonResult<T>> load) {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        if (page < 1 || size < 1 || size > 100) {
            return CommonResult.error(400, "浏览历史分页参数无效");
        }
        return load.apply(Integer.parseInt(userId));
    }

    @Operation(summary = "获取互动通知（点赞/收藏/评论/浏览）")
    @GetMapping("/getNotifications")
    public CommonResult<List<NotificationVO>> getNotifications() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            return CommonResult.error(ErrorType.ERROR_401);
        }
        List<NotificationVO> notifications = userFootService.getNotifications(Integer.parseInt(userId));
        return CommonResult.success(notifications);
    }
}
