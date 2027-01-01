package com.putl.agentservice.model.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiInvocationResult<T> {

    private T data;

    private Integer tokenInput;

    private Integer tokenOutput;

    private Integer latencyMs;

    private String model;

    private ContextUsage contextUsage;

    @JsonIgnore
    private CacheUsage cacheUsage;

    public AiInvocationResult(T data, Integer tokenInput, Integer tokenOutput, Integer latencyMs, String model) {
        this(data, tokenInput, tokenOutput, latencyMs, model, null);
    }

    public AiInvocationResult(T data, Integer tokenInput, Integer tokenOutput, Integer latencyMs,
                              String model, ContextUsage contextUsage) {
        this(data, tokenInput, tokenOutput, latencyMs, model, contextUsage, null);
    }

    /** 转换业务结果时保留本次模型调用的全部计量信息。 */
    public <R> AiInvocationResult<R> withData(R value) {
        return new AiInvocationResult<>(value, tokenInput, tokenOutput, latencyMs, model, contextUsage, cacheUsage);
    }

    public record CacheUsage(Long readTokens, Long writeTokens) {
        public static CacheUsage fromJson(JsonNode read, JsonNode write) {
            return new CacheUsage(tokenCount(read), tokenCount(write));
        }

        private static Long tokenCount(JsonNode field) {
            return field != null && field.isIntegralNumber() && field.canConvertToLong() && field.longValue() >= 0
                    ? field.longValue() : null;
        }
    }

    /** A single model request, even when a chat turn totals usage across several calls. */
    public record ContextUsage(String model, int inputTokens, Integer windowTokens) {}
}
