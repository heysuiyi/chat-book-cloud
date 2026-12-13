package com.putl.agentservice.api.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.ModelTaskExecutor;
import com.putl.agentservice.client.task.CommentReadingTask;
import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class CommentReadingController {
    private final ModelTaskExecutor executor;
    private final CommentReadingTask task;
    private final ObjectMapper json;

    @Value("${authentication.internal-secret:chat-book-cloud-internal-secret-key-2026}")
    private String secret;

    @PostMapping(CommentReading.ANSWER_PATH)
    public CommonResult<CommentReading.Answer> answer(
            @RequestHeader(CommentReading.TOKEN_HEADER) String token,
            @RequestBody CommentReading.Question question) throws JsonProcessingException {
        if (!InternalTokenUtil.verifySignature(CommentReading.ANSWER_PATH, token, secret)) {
            return CommonResult.error(403, "无权调用阅读助手");
        }
        var reply = executor.execute(task, json.writeValueAsString(question));
        if (reply == null || reply.getData() == null) {
            throw new IllegalStateException("模型未返回阅读助手答复");
        }
        return CommonResult.success(reply.getData());
    }
}
