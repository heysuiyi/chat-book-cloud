package com.putl.agentservice.api.http;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModelDispatchExceptionHandler {
    @ExceptionHandler(ModelDispatchException.class)
    public ResponseEntity<CommonResult<Void>> handle(ModelDispatchException ex) {
        HttpStatus status = switch (ex.code()) {
            case MODEL_CONTEXT_LIMIT -> HttpStatus.BAD_REQUEST;
            case MODEL_PAYMENT_REQUIRED -> HttpStatus.BAD_GATEWAY;
            case MODEL_QUEUE_FULL, MODEL_QUEUE_TIMEOUT -> HttpStatus.TOO_MANY_REQUESTS;
            case MODEL_ROUTE_UNAVAILABLE, MODEL_DIRECTORY_NOT_READY, MODEL_EXECUTOR_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).body(CommonResult.error(status.value(), ex.getMessage()));
    }
}
