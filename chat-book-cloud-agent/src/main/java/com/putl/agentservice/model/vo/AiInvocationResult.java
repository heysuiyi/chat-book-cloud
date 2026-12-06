package com.putl.agentservice.model.vo;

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

    public AiInvocationResult(T data, Integer tokenInput, Integer tokenOutput, Integer latencyMs, String model) {
        this(data, tokenInput, tokenOutput, latencyMs, model, null);
    }

    /** A single model request, even when a chat turn totals usage across several calls. */
    public record ContextUsage(String model, int inputTokens, Integer windowTokens) {}
}
