package com.putl.interactionservice.api;

import com.putl.interactionservice.api.dto.HistoryIds;
import com.putl.interactionservice.api.config.InteractionFeignConfig;
import com.putl.interactionservice.api.dto.NotificationVO;
import com.putl.interactionservice.api.dto.ReviewListVO;
import com.putl.interactionservice.api.dto.ReviewVO;
import com.putl.interactionservice.api.dto.UserFootListVO;
import com.putl.interactionservice.api.dto.UserFootVO;
import com.putl.interactionservice.api.fallback.InteractionClientFallback;
import com.putl.articleservice.api.dto.ArticleListVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@FeignClient(name = "chat-book-cloud-interaction", configuration = InteractionFeignConfig.class, fallbackFactory = InteractionClientFallback.class)
public interface InteractionClient {

    @PostMapping("/interaction/foot/browse")
    boolean addBrowse(@RequestParam("articleId") Integer articleId);

    @PostMapping("/interaction/foot/praise")
    CommonResult<Integer> updatePraise(@RequestParam("articleId") Integer articleId);

    @PostMapping("/interaction/foot/collection")
    CommonResult<Integer> updateCollection(@RequestParam("articleId") Integer articleId);

    @GetMapping("/interaction/foot/collectedArticleIds")
    CommonResult<List<Integer>> getCollectedArticleIds(@RequestHeader("X-User-Id") String userId,
                                                      @RequestHeader("X-Internal-Token") String internalToken);

    @PostMapping("/interaction/foot/comment")
    CommonResult<Integer> updateComment(@RequestParam("articleId") Integer articleId);

    @GetMapping("/interaction/foot/getUserFoot")
    UserFootVO getUserFoot(@RequestParam("articleId") Integer articleId, @RequestParam("userId") Integer userId);

    @GetMapping("/interaction/foot/getUserFootList")
    UserFootListVO getUserFootList(@RequestParam("articleId") Integer articleId);

    @PostMapping("/interaction/foot/getUserFootListByArticleIds")
    CommonResult<List<UserFootListVO>> getUserFootListByArticleIds(@RequestBody List<Integer> articleIds);

    @PostMapping("/interaction/internal/hot/initialize-all")
    CommonResult<Long> initializeAllHotRankIfAbsent();

    @GetMapping("/interaction/foot/history-ids")
    CommonResult<HistoryIds> getHistoryIds(@RequestHeader("X-User-Id") String userId,
                                           @RequestHeader("X-Internal-Token") String internalToken,
                                           @RequestParam("page") Integer page, @RequestParam("size") Integer size);

    @GetMapping("/interaction/foot/getHistory")
    CommonResult<List<ArticleListVO>> getHistory(@RequestParam("page") Integer page, @RequestParam("size") Integer size);

    @GetMapping("/interaction/foot/getNotifications")
    CommonResult<List<NotificationVO>> getNotifications();

    @GetMapping("/interaction/review/getByArticleId")
    CommonResult<List<ReviewListVO>> getReviewsByArticleId(@RequestParam("articleId") Integer articleId);

    @PostMapping("/interaction/review/save")
    CommonResult<String> saveReview(@RequestBody ReviewVO reviewVO);
}
