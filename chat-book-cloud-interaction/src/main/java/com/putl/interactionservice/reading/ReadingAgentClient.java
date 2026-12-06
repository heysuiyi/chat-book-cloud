package com.putl.interactionservice.reading;

import com.putl.interactionservice.api.dto.CommentReading;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import feign.Feign;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "chat-book-cloud-agent", contextId = "commentReadingAgent",
        configuration = ReadingAgentClient.ModelCallConfiguration.class)
public interface ReadingAgentClient {
    @PostMapping(CommentReading.ANSWER_PATH)
    CommonResult<CommentReading.Answer> answer(@RequestHeader(CommentReading.TOKEN_HEADER) String token,
            @RequestBody CommentReading.Question question);

    class ModelCallConfiguration {
        // A model call uses its own read timeout instead of the short default circuit-breaker time limit.
        @Bean
        @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
        Feign.Builder modelCallBuilder() {
            return Feign.builder();
        }
    }
}
