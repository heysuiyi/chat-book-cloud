package com.putl.agentservice.prompt;

import com.putl.agentservice.constants.PromptTemplates;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PromptTemplateLoader {

    // 只缓存随包发布的静态指令。预算预检与生成共用同一份文本，用户数据不进入缓存。
    private final ConcurrentHashMap<String, String> templates = new ConcurrentHashMap<>();

    public String load(String name) {
        return templates.computeIfAbsent(name, PromptTemplateLoader::read);
    }

    public String article(String name) {
        return load(name) + "\n\n" + load(PromptTemplates.ARTICLE_OUTPUT);
    }

    private static String read(String name) {
        ClassPathResource resource = new ClassPathResource("prompts/" + name);
        try (var stream = resource.getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load prompt template: " + name, ex);
        }
    }
}
