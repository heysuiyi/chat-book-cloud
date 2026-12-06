package com.putl.articleservice.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.articleservice.mapper.ArticleMapper;
import com.putl.articleservice.mapper.entity.ArticleDO;
import com.putl.articleservice.utils.PageResult;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
@EnableScheduling
@ConditionalOnProperty(name = "chat-book.article-search.enabled", havingValue = "true")
public class ArticleSearchIndex {
    private static final String INDEX = "/chat-book-articles-v1";
    private static final int SEARCH_BATCH_SIZE = 200;
    private static final String INDEX_SETTINGS = """
            {
              "settings":{"number_of_replicas":0},
              "mappings":{"dynamic":"strict","properties":{
                "id":{"type":"integer"},
                "createdAt":{"type":"date"},
                "title":{"type":"text"},
                "summary":{"type":"text"},
                "body":{"type":"text"}
              }}
            }
            """;

    private final JdbcTemplate sql;
    private final ArticleMapper articles;
    private final ObjectMapper json;
    private final String endpoint;
    private final String authorization;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private volatile boolean ready;

    public ArticleSearchIndex(JdbcTemplate sql, ArticleMapper articles, ObjectMapper json,
                              @Value("${chat-book.article-search.url}") String endpoint,
                              @Value("${chat-book.article-search.username}") String username,
                              @Value("${chat-book.article-search.password-file}") Path passwordFile) throws IOException {
        this.sql = sql;
        this.articles = articles;
        this.json = json;
        this.endpoint = endpoint.replaceFirst("/+$", "");
        String credentials = username + ":" + Files.readString(passwordFile).strip();
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    public PageResult<ArticleDO> search(int page, int size, String keyword, Integer contentType,
                                       Integer category, List<Integer> categories, String tagName) throws IOException {
        if (!ready) {
            throw new IOException("Article search index has not been initialized");
        }
        ObjectNode request = json.createObjectNode();
        request.put("size", SEARCH_BATCH_SIZE);
        request.put("track_total_hits", false);
        request.put("_source", false);
        request.putArray("sort").addObject().put("createdAt", "desc");
        request.withArray("sort").addObject().put("id", "desc");
        ObjectNode query = request.putObject("query").putObject("multi_match");
        query.put("query", keyword.trim());
        query.put("type", "phrase");
        query.putArray("fields").add("title").add("summary").add("body");

        long offset = (page - 1L) * size;
        long total = 0;
        List<ArticleDO> result = new ArrayList<>(size);
        while (true) {
            JsonNode response = requireSuccess(call("POST", INDEX + "/_search?allow_partial_search_results=false",
                    json.writeValueAsString(request)));
            if (response.path("timed_out").asBoolean()) {
                throw new IOException("Article search timed out");
            }
            JsonNode hits = response.path("hits").path("hits");
            if (hits.isEmpty()) {
                break;
            }
            List<Integer> ids = new ArrayList<>(hits.size());
            for (JsonNode hit : hits) {
                ids.add(Integer.valueOf(hit.path("_id").asText()));
            }
            // Visibility and the current category/tag filters are authoritative in MySQL.
            Map<Integer, ArticleDO> matching = articles.selectPublicSearchMatches(ids, contentType, category, categories, tagName)
                    .stream().collect(Collectors.toMap(ArticleDO::getId, Function.identity()));
            for (Integer id : ids) {
                ArticleDO article = matching.get(id);
                if (article != null) {
                    if (total >= offset && result.size() < size) {
                        result.add(article);
                    }
                    total++;
                }
            }
            if (hits.size() < SEARCH_BATCH_SIZE) {
                break;
            }
            request.set("search_after", hits.get(hits.size() - 1).path("sort"));
        }
        return new PageResult<>(result, total);
    }

    @Scheduled(fixedDelayString = "${chat-book.article-search.sync-delay-ms:3000}")
    void synchronize() {
        try {
            initialize();
            sql.execute((ConnectionCallback<Void>) connection -> {
                try (var statement = connection.createStatement()) {
                    try (var result = statement.executeQuery("SELECT GET_LOCK('chat_book_article_search_sync', 0)")) {
                        if (!result.next() || result.getInt(1) != 1) {
                            return null;
                        }
                    }
                    try {
                        synchronizeBatch();
                    } finally {
                        statement.execute("DO RELEASE_LOCK('chat_book_article_search_sync')");
                    }
                }
                return null;
            });
        } catch (Exception failure) {
            log.warn("Article search synchronization will retry: {}", failure.getMessage());
        }
    }

    private void initialize() throws IOException {
        if (ready) {
            return;
        }
        HttpResponse<String> response = call("HEAD", INDEX, null);
        if (response.statusCode() != 200) {
            if (response.statusCode() != 404) {
                requireSuccess(response);
            }
            response = call("PUT", INDEX, INDEX_SETTINGS);
            if (response.statusCode() != 400 || !"resource_already_exists_exception".equals(
                    json.readTree(response.body()).path("error").path("type").asText())) {
                requireSuccess(response);
            }
        }
        ready = true;
    }

    private void synchronizeBatch() {
        List<Pending> pending = sql.query("""
                SELECT article_id, generation FROM article_search_pending ORDER BY queued_at, article_id LIMIT 40
                """, (rs, row) -> new Pending(rs.getInt(1), rs.getString(2)));
        for (Pending item : pending) {
            try {
                synchronizeArticle(item.id());
                // A write committed during indexing must remain queued.
                sql.update("DELETE FROM article_search_pending WHERE article_id = ? AND generation = ?",
                        item.id(), item.generation());
            } catch (IOException failure) {
                log.warn("Article search sync stopped at article {} and will retry: {}", item.id(), failure.getMessage());
                return;
            }
        }
    }

    private void synchronizeArticle(int id) throws IOException {
        List<ObjectNode> documents = sql.query("""
                SELECT a.title, a.abstract_text, a.create_time, i.content, i.content_format
                FROM article a LEFT JOIN article_info i ON a.id = i.article_id
                WHERE a.id = ? AND a.status = 2 AND a.moderation_id IS NULL
                """, (rs, row) -> {
            ObjectNode document = json.createObjectNode();
            document.put("id", id);
            document.put("title", rs.getString("title"));
            document.put("summary", rs.getString("abstract_text"));
            document.put("createdAt", rs.getTimestamp("create_time").toLocalDateTime().toString());
            String body = rs.getString("content");
            if (body != null && "HTML".equalsIgnoreCase(rs.getString("content_format"))) {
                body = Jsoup.parse(body).text();
            }
            document.put("body", body);
            return document;
        }, id);
        String path = INDEX + "/_doc/" + id;
        if (documents.isEmpty()) {
            HttpResponse<String> response = call("DELETE", path, null);
            if (response.statusCode() == 404 && "not_found".equals(json.readTree(response.body()).path("result").asText())) {
                return;
            }
            requireSuccess(response);
        } else {
            requireSuccess(call("PUT", path, json.writeValueAsString(documents.get(0))));
        }
    }

    private HttpResponse<String> call(String method, String path, String body) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint + path))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Article search request was interrupted", interrupted);
        }
    }

    private JsonNode requireSuccess(HttpResponse<String> response) throws IOException {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            if (response.statusCode() == 404) {
                ready = false;
            }
            throw new IOException("Elasticsearch returned HTTP " + response.statusCode());
        }
        return json.readTree(response.body());
    }

    private record Pending(int id, String generation) {}
}
