package com.putl.agentservice.api.http;

import com.putl.agentservice.book.BookDraftService;
import com.putl.agentservice.book.BookWritingPlan;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Agent 书稿")
@RestController
@RequestMapping("/agent/book")
public class BookDraftController {

    private final BookDraftService bookDrafts;

    public BookDraftController(BookDraftService bookDrafts) {
        this.bookDrafts = bookDrafts;
    }

    @Operation(summary = "从书级计划投影各章写作计划")
    @PostMapping("/plan/preview")
    public CommonResult<BookDraftService.Preview> preview(@RequestBody BookWritingPlan request) {
        return CommonResult.success(bookDrafts.preview(request));
    }

    @Operation(summary = "根据书级计划与确认版章计划按节生成章稿")
    @PostMapping("/draft/generate")
    public CommonResult<BookDraftService.ChapterDraft> generate(
            @RequestBody BookDraftService.GenerateChapterRequest request) {
        return CommonResult.success(bookDrafts.generate(request));
    }

    @Operation(summary = "对照前置章稿的采用版摘录复验章稿")
    @PostMapping("/draft/recheck")
    public CommonResult<BookDraftService.ChapterReview> recheck(
            @RequestBody BookDraftService.RecheckChapterRequest request) {
        return CommonResult.success(bookDrafts.recheck(request));
    }

    @Operation(summary = "读取直接前置章稿的采用版原文供选择摘录")
    @PostMapping("/draft/recheck/source")
    public CommonResult<BookDraftService.ChapterSource> reviewSource(
            @RequestBody BookDraftService.RecheckSourceRequest request) {
        return CommonResult.success(bookDrafts.reviewSource(request));
    }
}
