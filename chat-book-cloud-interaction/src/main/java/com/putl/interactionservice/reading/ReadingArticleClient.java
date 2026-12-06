package com.putl.interactionservice.reading;

import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "chat-book-cloud-article", contextId = "commentReadingArticle")
public interface ReadingArticleClient {
    @GetMapping(CommentReading.SNAPSHOT_PATH)
    CommonResult<CommentReading.Snapshot> snapshot(@RequestParam("articleId") int articleId,
            @RequestHeader(CommentReading.TOKEN_HEADER) String token);
}
