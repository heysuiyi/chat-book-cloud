package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.config.AgentModelProperties;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Builds Gemini REST endpoints for both the official API and compatible gateways. */
public final class GeminiApi {
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final Pattern VERSION_SUFFIX = Pattern.compile(".*/v[0-9]+(?:(?:alpha|beta)[0-9]*)?$");

    private GeminiApi() {}

    public static URI models(AgentModelProperties.Provider settings, String pageToken) {
        return endpoint(settings, "", pageToken == null ? "" : "&pageToken=" + encode(pageToken));
    }

    static URI generate(AgentModelProperties.Provider settings, String model, boolean stream) {
        String id = modelId(model);
        if (id == null) throw new IllegalArgumentException("Gemini 模型 ID 格式无效");
        return endpoint(settings, "/" + id + (stream ? ":streamGenerateContent" : ":generateContent"),
                stream ? "&alt=sse" : "");
    }

    public static String modelId(String name) {
        if (name == null) return null;
        String id = name.startsWith("models/") ? name.substring("models/".length()) : name;
        return MODEL_ID.matcher(id).matches() ? id : null;
    }

    private static URI endpoint(AgentModelProperties.Provider settings, String path, String parameters) {
        String base = settings.getBaseUrl().replaceFirst("/+$", "");
        String version = VERSION_SUFFIX.matcher(base).matches() ? "" : "/v1beta";
        return URI.create(base + version + "/models" + path + "?key=" + encode(settings.getApiKey()) + parameters);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
