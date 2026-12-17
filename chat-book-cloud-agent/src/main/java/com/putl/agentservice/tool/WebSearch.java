package com.putl.agentservice.tool;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

@Service
public class WebSearch {
    public static final String TOOL_NAME = "web_search";
    private final String endpoint;
    private final RestTemplate http;

    public WebSearch(@Value("${agent.web-search.endpoint:}") String endpoint,
                     @Value("${agent.web-search.timeout-ms:4000}") int timeout) {
        this.endpoint = endpoint.trim();
        var factory = new SimpleClientHttpRequestFactory();
        if (timeout < 1 || timeout > 30000) throw new IllegalArgumentException("搜索超时必须在 1–30000ms 范围内");
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        http = new RestTemplate(factory);
    }

    public record Hit(String title, String url, String snippet, String sourceType) {}

    public boolean configured() {
        return isWebLink(endpoint);
    }

    public static boolean validQuery(String query) {
        return query != null && !query.isBlank() && query.length() <= 200
                && query.codePoints().noneMatch(Character::isISOControl);
    }

    public List<Hit> search(String query) {
        if (!configured()) throw new IllegalStateException("未配置网页搜索");
        if (!validQuery(query)) throw new IllegalArgumentException("请输入 1–200 字的公开检索词");
        URI uri = UriComponentsBuilder.fromUriString(endpoint).queryParam("format", "json")
                .queryParam("q", "{query}").encode().buildAndExpand(query.strip()).toUri();
        try {
            JsonNode body = http.getForObject(uri, JsonNode.class);
            if (body == null || !body.path("results").isArray())
                throw new IllegalStateException("搜索响应格式异常");
            List<Hit> hits = new ArrayList<>();
            for (var item : body.path("results")) {
                String url = item.path("url").asText("");
                String title = item.path("title").asText("").strip();
                if (title.isEmpty() || url.length() > 2048 || !isWebLink(url)) continue;
                hits.add(new Hit(limit(title, 200), url, limit(item.path("content").asText(""), 700), "SEARCH_SNIPPET"));
                if (hits.size() == 5) break;
            }
            return hits;
        } catch (HttpClientErrorException.TooManyRequests e) {
            throw new IllegalStateException("搜索服务限流，请稍后重试");
        } catch (RestClientException e) {
            throw new IllegalStateException("搜索服务超时或暂不可用");
        }
    }

    private static boolean isWebLink(String value) {
        try {
            var uri = URI.create(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String limit(String value, int length) {
        if (value.length() <= length) return value;
        return value.substring(0, Character.isHighSurrogate(value.charAt(length - 1)) ? length - 1 : length);
    }
}
