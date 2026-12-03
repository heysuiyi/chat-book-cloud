package com.putl.agentservice.client.engine.request;

import org.springframework.stereotype.Component;

@Component
public class ModelRequestFactory {

    public ModelRequest.Builder newRequest(String model,
                                               Integer maxOutputTokens,
                                               double temperature,
                                               String systemPrompt) {
        return ModelRequest.builder()
                .model(model)
                .maxOutputTokens(maxOutputTokens)
                .temperature(temperature)
                .systemPrompt(systemPrompt);
    }
}
