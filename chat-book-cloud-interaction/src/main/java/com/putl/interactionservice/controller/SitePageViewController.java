package com.putl.interactionservice.controller;

import com.putl.interactionservice.service.SitePageViewService;
import com.putl.interactionservice.service.SitePageViewService.Page;
import com.putl.interactionservice.service.SitePageViewService.Summary;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.mvc.security.annotation.RequireAdmin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/interaction")
@RequiredArgsConstructor
@Validated
public class SitePageViewController {

    private final SitePageViewService pageViews;

    @PostMapping("/page-view")
    public CommonResult<Void> record(@RequestParam Page page, @RequestParam(required = false) String visitor) {
        pageViews.record(page, visitor);
        return CommonResult.success();
    }

    @RequireAdmin
    @GetMapping("/admin/page-view/stats")
    public CommonResult<Summary> stats(@RequestParam(defaultValue = "7") @Min(1) @Max(30) int days) {
        return CommonResult.success(pageViews.stats(days));
    }
}
