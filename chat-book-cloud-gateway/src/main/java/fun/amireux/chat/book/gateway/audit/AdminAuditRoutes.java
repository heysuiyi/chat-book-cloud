package fun.amireux.chat.book.gateway.audit;

import com.fasterxml.jackson.databind.JsonNode;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class AdminAuditRoutes {
    private static final List<Route> ROUTES = List.of(
            route("PUT", "user/admin/{id}/role", "USER_ROLE_CHANGE", "USER", null),
            route("PUT", "user/admin/{id}/disable", "USER_DISABLE", "USER", null),
            route("PUT", "user/admin/{id}/enable", "USER_ENABLE", "USER", null),
            route("POST", "article/admin/review/approve", "ARTICLE_APPROVE", "ARTICLE", "articleId"),
            route("POST", "article/admin/review/reject", "ARTICLE_REJECT", "ARTICLE", "articleId"),
            route("POST", "article/admin/review/batch", "ARTICLE_BATCH_REVIEW", "ARTICLE", "articleIds"),
            route("PUT", "article/admin/{id}/unpublish", "ARTICLE_UNPUBLISH", "ARTICLE", null),
            route("PUT", "article/admin/{id}/restore", "ARTICLE_RESTORE", "ARTICLE", null),
            route("PUT", "article/admin/batch/unpublish", "ARTICLE_BATCH_UNPUBLISH", "ARTICLE", "articleIds"),
            route("PUT", "article/admin/{id}/moderation-reviews/{review}", "ARTICLE_APPEAL_DECIDE", "ARTICLE", null),
            route("PUT", "article/admin/{id}/moderation-revisions/{review}/{revision}", "ARTICLE_REVISION_DECIDE", "ARTICLE", null),
            route("PUT", "interaction/admin/review/{id}/hide", "COMMENT_HIDE", "COMMENT", null),
            route("PUT", "interaction/admin/review/{id}/restore", "COMMENT_RESTORE", "COMMENT", null),
            route("DELETE", "interaction/admin/review/{id}", "COMMENT_DELETE", "COMMENT", null),
            route("POST", "article/system-tag/create", "TAG_CREATE", "TAG", null),
            route("POST", "article/system-tag/update", "TAG_UPDATE", "TAG", "id"),
            route("DELETE", "article/system-tag/delete", "TAG_DELETE", "TAG", null),
            route("POST", "article/system-tag/article/update", "ARTICLE_TAG_UPDATE", "ARTICLE", "articleId"),
            route("POST", "article/tag-map/update", "TAG_MAP_UPDATE", "AUTHOR_TAG", "authorTagId"),
            route("POST", "article/tag-map/batch-add", "TAG_MAP_BATCH_ADD", "AUTHOR_TAG", "authorTagIds"),
            route("POST", "article/tag-map/batch-apply", "TAG_MAP_SYNC", "AUTHOR_TAG", "authorTagIds"),
            route("POST", "agent/admin/model-config/directory/import", "MODEL_DIRECTORY_IMPORT", "MODEL_CONFIG", null),
            route("POST", "agent/admin/model-config/directory/activate", "MODEL_DIRECTORY_ACTIVATE", "MODEL_CONFIG", null),
            route("POST", "agent/admin/model-config/directory/channels/{id}/import-models", "MODEL_CHANNEL_IMPORT", "MODEL_CHANNEL", null),
            route("PUT", "agent/admin/model-config/directory/providers/{key}/status", "MODEL_PROVIDER_STATUS", "MODEL_PROVIDER", null),
            route("POST", "agent/admin/model-config/directory/channels", "MODEL_CHANNEL_CREATE", "MODEL_CHANNEL", null),
            route("PUT", "agent/admin/model-config/directory/channels/{id}", "MODEL_CHANNEL_UPDATE", "MODEL_CHANNEL", null),
            route("PUT", "agent/admin/model-config/directory/channels/{id}/status", "MODEL_CHANNEL_STATUS", "MODEL_CHANNEL", null),
            route("POST", "agent/admin/model-config/directory/channels/{id}/discovery", "MODEL_CHANNEL_DISCOVER", "MODEL_CHANNEL", null),
            route("PUT", "agent/admin/model-config/directory/channels/{id}/bindings", "MODEL_BINDING_UPDATE", "MODEL_CHANNEL", null),
            route("POST", "agent/admin/model-config/directory/channels/{id}/bindings/{model}/test", "MODEL_BINDING_TEST", "MODEL_CHANNEL", null),
            route("POST", "agent/admin/model-config/directory/models", "MODEL_CREATE", "MODEL", null),
            route("PUT", "agent/admin/model-config/directory/models/{id}", "MODEL_UPDATE", "MODEL", null),
            route("PUT", "agent/admin/model-config/directory/models/{id}/status", "MODEL_STATUS", "MODEL", null),
            route("PUT", "agent/admin/model-config/directory/channels/{id}/upstream-context-window", "MODEL_CONTEXT_WINDOW", "MODEL_CHANNEL", null),
            route("PUT", "agent/admin/model-config/directory/defaults", "MODEL_DEFAULTS_UPDATE", "MODEL_CONFIG", null)
    );

    private AdminAuditRoutes() {}

    static Optional<Match> find(String method, PathContainer path) {
        for (Route route : ROUTES) {
            if (!route.method.equals(method)) continue;
            var match = route.path.matchAndExtract(path);
            if (match != null) return Optional.of(new Match(route, match.getUriVariables()));
        }
        return Optional.empty();
    }

    private static Route route(String method, String path, String action, String type, String bodyId) {
        return new Route(method, PathPatternParser.defaultInstance.parse("/api/" + path.replace("{id}", "{id:[0-9]+}")),
                action, type, bodyId);
    }

    private record Route(String method, PathPattern path, String action, String type, String bodyId) {}

    record Match(Route route, Map<String, String> variables) {
        String action(JsonNode body) {
            if ("ARTICLE_BATCH_REVIEW".equals(route.action)) {
                return switch (body.path("action").asText()) {
                    case "APPROVE" -> "ARTICLE_APPROVE";
                    case "REJECT" -> "ARTICLE_REJECT";
                    default -> route.action;
                };
            }
            return route.action;
        }

        String type() { return route.type; }

        boolean needsBody() {
            return route.bodyId != null || switch (route.action) {
                case "MODEL_CHANNEL_CREATE", "MODEL_CREATE", "MODEL_DEFAULTS_UPDATE", "MODEL_BINDING_UPDATE" -> true;
                default -> false;
            };
        }

        boolean returnsTargetId() { return "TAG_CREATE".equals(route.action); }

        List<AdminAudit.Target> targets(JsonNode body, String systemTagId) {
            var ids = new LinkedHashSet<Integer>();
            if (route.bodyId != null) {
                JsonNode value = body.path(route.bodyId);
                if (value.isArray()) {
                    for (JsonNode item : value) addId(ids, item.asText());
                } else {
                    addId(ids, value.asText());
                }
            }
            addId(ids, variables.get("id"));
            if ("TAG_DELETE".equals(route.action)) addId(ids, systemTagId);
            String key = switch (route.action) {
                case "MODEL_PROVIDER_STATUS" -> safeKey(variables.get("key"));
                case "MODEL_CHANNEL_CREATE" -> qualifiedKey(body, "code");
                case "MODEL_CREATE" -> qualifiedKey(body, "modelKey");
                case "MODEL_DEFAULTS_UPDATE" -> safeKey(body.path("providerId").asText());
                case "MODEL_BINDING_UPDATE" -> safeKey(body.path("modelId").asText());
                case "MODEL_BINDING_TEST" -> safeKey(variables.get("model"));
                default -> "MODEL_CONFIG".equals(route.type) ? "directory" : null;
            };
            if (ids.isEmpty() && variables.containsKey("id")) key = safeKey(variables.get("id"));
            if (ids.isEmpty()) return List.of(new AdminAudit.Target(null, key));
            String targetKey = key;
            return ids.stream().map(id -> new AdminAudit.Target(id, targetKey)).toList();
        }
    }

    private static String qualifiedKey(JsonNode body, String field) {
        String provider = safeKey(body.path("providerId").asText());
        String key = safeKey(body.path(field).asText());
        return provider != null && key != null ? safeKey(provider + "/" + key) : key;
    }

    private static String safeKey(String key) {
        return key != null && key.matches("[A-Za-z0-9_.:/-]{1,128}") ? key : null;
    }

    private static void addId(LinkedHashSet<Integer> ids, String value) {
        Integer id = positiveId(value);
        if (id != null) ids.add(id);
    }

    static Integer positiveId(String value) {
        if (value == null || !value.matches("[0-9]{1,10}")) return null;
        long number = Long.parseLong(value);
        return number > 0 && number <= Integer.MAX_VALUE ? (int) number : null;
    }
}
