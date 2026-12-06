package fun.amireux.chat.book.gateway.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
@Slf4j
public class AdminAuditFilter implements GlobalFilter, Ordered {
    private static final int MAX_METADATA_REQUEST_SIZE = 1024 * 1024;
    private static final byte[] EMPTY = new byte[0];
    private final AdminAuditClient audit;
    private final ObjectMapper json;

    @Override
    public int getOrder() { return -40; }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var request = exchange.getRequest();
        var route = AdminAuditRoutes.find(request.getMethod().name(), request.getPath().pathWithinApplication());
        Integer actor = AdminAuditRoutes.positiveId(request.getHeaders().getFirst("X-User-Id"));
        if (route.isEmpty() || actor == null) return chain.filter(exchange);

        var matched = route.get();
        if (!matched.needsBody()) return auditRequest(exchange, chain, actor, matched, MissingNode.getInstance());
        return DataBufferUtils.join(request.getBody(), MAX_METADATA_REQUEST_SIZE)
                .map(AdminAuditFilter::bytes).defaultIfEmpty(EMPTY)
                .onErrorMap(DataBufferLimitException.class, error ->
                        new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "后台操作请求过大"))
                .flatMap(body -> {
                    var replay = new ServerHttpRequestDecorator(request) {
                        @Override
                        public Flux<DataBuffer> getBody() {
                            return body.length == 0 ? Flux.empty() : Flux.defer(() ->
                                    Flux.just(exchange.getResponse().bufferFactory().wrap(body)));
                        }
                    };
                    return auditRequest(exchange.mutate().request(replay).build(), chain, actor, matched, parse(body));
                });
    }

    private Mono<Void> auditRequest(ServerWebExchange exchange, GatewayFilterChain chain, int actor,
                                    AdminAuditRoutes.Match route, JsonNode body) {
        var request = exchange.getRequest();
        var start = new AdminAudit.Start(UUID.randomUUID(), actor,
                bounded(request.getHeaders().getFirst("X-User-Name")),
                clientAddress(request.getRemoteAddress()), route.action(body), route.type(),
                route.targets(body, request.getQueryParams().getFirst("systemTagId")));
        var outgoing = request.mutate().headers(headers -> headers.remove(HttpHeaders.ACCEPT_ENCODING)).build();
        // Reapply the cached request body when a decorator supplied it.
        var requestWithHeaders = new ServerHttpRequestDecorator(request) {
            @Override
            public HttpHeaders getHeaders() { return outgoing.getHeaders(); }
        };

        var completed = new AtomicBoolean();
        var response = new ServerHttpResponseDecorator(exchange.getResponse()) {
            @Override
            public Mono<Void> writeWith(Publisher<? extends DataBuffer> content) {
                return DataBufferUtils.join(content).map(AdminAuditFilter::bytes).defaultIfEmpty(EMPTY)
                        .flatMap(bytes -> finishOnce(start, route, completed, httpCode(this), bytes)
                                .then(Mono.defer(() -> super.writeWith(Mono.just(bufferFactory().wrap(bytes))))));
            }
        };
        return audit.start(start)
                .onErrorMap(error -> {
                    log.error("Cannot start admin audit {} for {}", start.requestId(), start.action(), error);
                    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "审计日志暂不可用，请稍后重试");
                })
                .then(Mono.defer(() -> chain.filter(exchange.mutate().request(requestWithHeaders).response(response).build())
                        .onErrorResume(error -> finishOnce(start, route, completed, null, EMPTY).then(Mono.error(error)))
                        .then(Mono.defer(() -> finishOnce(start, route, completed, httpCode(response), EMPTY)))));
    }

    private Mono<Void> finishOnce(AdminAudit.Start start, AdminAuditRoutes.Match route, AtomicBoolean completed,
                                  Integer httpStatus, byte[] bytes) {
        if (!completed.compareAndSet(false, true)) return Mono.empty();
        JsonNode body = parse(bytes);
        JsonNode envelopeCode = body.path("code");
        Integer code = httpStatus;
        if ((httpStatus == null || httpStatus < 300) && envelopeCode.isIntegralNumber() && envelopeCode.canConvertToInt()) {
            code = envelopeCode.intValue();
        }
        AdminAudit.Result result = result(code, bytes.length > 0 && !envelopeCode.isIntegralNumber());
        Integer targetId = result == AdminAudit.Result.SUCCESS && route.returnsTargetId()
                ? AdminAuditRoutes.positiveId(body.path("data").path("id").asText()) : null;

        return audit.finish(new AdminAudit.Finish(start.requestId(), result, code, targetId))
                .onErrorResume(error -> {
                    log.error("Cannot finish admin audit {} for {}", start.requestId(), start.action(), error);
                    return Mono.empty();
                });
    }

    static AdminAudit.Result result(Integer code, boolean unrecognizedBody) {
        if (code == null || (unrecognizedBody && code < 300)) return AdminAudit.Result.UNKNOWN;
        if (code == 401 || code == 403) return AdminAudit.Result.DENIED;
        return code == 0 || (code >= 200 && code < 300) ? AdminAudit.Result.SUCCESS : AdminAudit.Result.FAILED;
    }

    private JsonNode parse(byte[] body) {
        if (body.length > 0) {
            try {
                JsonNode parsed = json.readTree(body);
                if (parsed != null) return parsed;
            } catch (IOException ignored) {
                // Invalid payloads still get recorded without extracting fields.
            }
        }
        return MissingNode.getInstance();
    }

    private static Integer httpCode(ServerHttpResponseDecorator response) {
        return response.getStatusCode() == null ? 200 : response.getStatusCode().value();
    }

    private static byte[] bytes(DataBuffer buffer) {
        try {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            return bytes;
        } finally {
            DataBufferUtils.release(buffer);
        }
    }

    private static String bounded(String value) {
        return value == null ? "" : value.codePoints().filter(character -> !Character.isISOControl(character))
                .limit(64).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    private static String clientAddress(InetSocketAddress address) {
        return address == null || address.getAddress() == null ? null : address.getAddress().getHostAddress();
    }
}
