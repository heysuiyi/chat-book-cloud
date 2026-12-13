package com.putl.agentservice.client.engine.request;

import com.putl.agentservice.config.AgentModelProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ModelRequestFactory {
    private final AgentModelProperties properties;

    public Integer chatOutputTokens() {
        return properties.activeMaxTokens().getChat();
    }

    public ModelRequest.Builder chat(double temperature, String prompt) {
        return request(properties.activeModel().getChat(), chatOutputTokens(), temperature, prompt);
    }

    public ModelRequest.Builder generate(double temperature, String prompt) {
        return request(properties.activeModel().getGenerate(), properties.activeMaxTokens().getGenerate(), temperature, prompt);
    }

    public ModelRequest.Builder optimize(double temperature, String prompt) {
        return request(properties.activeModel().getOptimize(), properties.activeMaxTokens().getOptimize(), temperature, prompt);
    }

    public ModelRequest.Builder optimize(double temperature, int outputLimit, String prompt) {
        int tokens = Math.min(properties.activeMaxTokens().getOptimize(), outputLimit);
        return request(properties.activeModel().getOptimize(), tokens, temperature, prompt);
    }

    public ModelRequest.Builder notebook(double temperature, String prompt) {
        return request(properties.activeModel().getNotebook(), properties.activeMaxTokens().getNotebook(), temperature, prompt);
    }

    private ModelRequest.Builder request(String model, Integer limit, double temperature, String prompt) {
        return ModelRequest.builder().model(model).maxOutputTokens(limit).temperature(temperature).systemPrompt(prompt);
    }
}
