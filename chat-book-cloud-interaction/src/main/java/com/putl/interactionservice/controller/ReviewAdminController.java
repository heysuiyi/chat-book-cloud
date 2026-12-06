package com.putl.interactionservice.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.putl.interactionservice.service.ReviewService;
import com.putl.interactionservice.service.ReviewService.ModerationResult;
import com.putl.interactionservice.controller.vo.ReviewAdminStatsVO;
import com.putl.interactionservice.controller.vo.ReviewVO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * 后台评论治理接口
 */
@Tag(name = "后台评论治理接口")
@RestController
@RequestMapping("/interaction/admin/review")
@RequiredArgsConstructor
@RequireAdmin
public class ReviewAdminController {

    private final ReviewService reviewService;

    @Operation(summary = "评论分页查询（管理员）")
    @GetMapping("/page")
    public CommonResult<IPage<ReviewVO>> getAdminPage(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer size,
            @RequestParam(required = false) Integer articleId,
            @RequestParam(required = false) Integer userId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime) {
        return CommonResult.success(reviewService.getAdminPage(
                page, size, articleId, userId, keyword, status, startTime, endTime));
    }

    @Operation(summary = "评论治理统计")
    @GetMapping("/stats")
    public CommonResult<ReviewAdminStatsVO> getAdminStats() {
        return CommonResult.success(reviewService.getAdminStats());
    }

    @Operation(summary = "删除评论")
    @DeleteMapping("/{id}")
    public ResponseEntity<CommonResult<Void>> delete(@PathVariable int id,
                                                     @RequestParam(required = false) Integer expectedStatus) {
        return moderationResponse(reviewService.deleteReview(id, expectedStatus));
    }

    @Operation(summary = "屏蔽评论")
    @PutMapping("/{id}/hide")
    public ResponseEntity<CommonResult<Void>> hide(@PathVariable int id) {
        return moderationResponse(reviewService.hideReview(id));
    }

    @Operation(summary = "恢复评论")
    @PutMapping("/{id}/restore")
    public ResponseEntity<CommonResult<Void>> restore(@PathVariable int id) {
        return moderationResponse(reviewService.restoreReview(id));
    }

    private ResponseEntity<CommonResult<Void>> moderationResponse(ModerationResult result) {
        return switch (result) {
            case SUCCESS -> ResponseEntity.ok(CommonResult.success());
            case NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(CommonResult.error(404, "评论已不存在。"));
            case CONFLICT -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(CommonResult.error(409, "评论状态已变化，请查看最新列表后再操作。"));
        };
    }
}
