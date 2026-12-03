package com.putl.articleservice.controller;

import com.putl.articleservice.model.book.BookEdition;
import com.putl.articleservice.model.book.BookManuscript;
import com.putl.articleservice.model.book.BookManuscriptCheck;
import com.putl.articleservice.service.BookManuscriptService;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.exceptions.AuthenticationException;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/article/book")
public class BookManuscriptController {

    private final BookManuscriptService books;

    public BookManuscriptController(BookManuscriptService books) {
        this.books = books;
    }

    @PostMapping("/check")
    public CommonResult<BookManuscriptCheck> check(@RequestBody BookManuscript manuscript) {
        return CommonResult.success(books.check(currentAuthor(), manuscript));
    }

    @PostMapping("/editions")
    public CommonResult<BookEdition> freeze(@RequestBody BookManuscript manuscript) {
        return CommonResult.success(books.freeze(currentAuthor(), manuscript));
    }

    @GetMapping("/editions/{editionId}")
    public CommonResult<BookEdition> getEdition(@PathVariable String editionId) {
        return CommonResult.success(books.getEdition(currentAuthor(), editionId));
    }

    @GetMapping("/editions/{editionId}/markdown")
    public ResponseEntity<byte[]> download(@PathVariable String editionId) {
        byte[] markdown = books.download(currentAuthor(), editionId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/markdown;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("book-" + editionId + ".md").build().toString())
                .body(markdown);
    }

    private Integer currentAuthor() {
        String userId = UserContext.getUserId();
        if (userId == null) {
            throw new AuthenticationException("请先登录");
        }
        return Integer.valueOf(userId);
    }
}
