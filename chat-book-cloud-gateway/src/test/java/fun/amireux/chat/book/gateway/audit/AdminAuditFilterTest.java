package fun.amireux.chat.book.gateway.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import fun.amireux.chat.book.gateway.config.AuthenticationProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminAuditFilterTest {
    private final AdminAuditClient audit = mock(AdminAuditClient.class);
    private final AdminAuditFilter filter = new AdminAuditFilter(audit, new ObjectMapper());

    @BeforeEach
    void acceptAudit() {
        when(audit.start(any())).thenReturn(Mono.empty());
        when(audit.finish(any())).thenReturn(Mono.empty());
    }

    @ParameterizedTest
    @CsvSource({
            "PUT, /api/user/admin/21/role, USER_ROLE_CHANGE, USER, 21",
            "POST, /api/article/admin/review/approve, ARTICLE_APPROVE, ARTICLE, 21",
            "PUT, /api/interaction/admin/review/21/hide, COMMENT_HIDE, COMMENT, 21",
            "DELETE, /api/article/system-tag/delete?systemTagId=21, TAG_DELETE, TAG, 21",
            "PUT, /api/agent/admin/model-config/directory/channels/21/status, MODEL_CHANNEL_STATUS, MODEL_CHANNEL, 21"
    })
    void tracksEachDomainAndDistinguishesDenialFromHttpSuccess(
            String method, String path, String action, String target, int id) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest
                .method(org.springframework.http.HttpMethod.valueOf(method), java.net.URI.create(path))
                .header("X-User-Id", "7").body("{\"articleId\":21}"));
        filter.filter(exchange, next -> {
            var response = next.getResponse();
            byte[] body = "{\"code\":403}".getBytes(StandardCharsets.UTF_8);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
        }).block(Duration.ofSeconds(5));

        var started = ArgumentCaptor.forClass(AdminAudit.Start.class);
        var finished = ArgumentCaptor.forClass(AdminAudit.Finish.class);
        var order = inOrder(audit);
        order.verify(audit).start(started.capture());
        order.verify(audit).finish(finished.capture());
        assertThat(started.getValue().operatorId()).isEqualTo(7);
        assertThat(started.getValue().action()).isEqualTo(action);
        assertThat(started.getValue().targetType()).isEqualTo(target);
        assertThat(started.getValue().targets()).containsExactly(new AdminAudit.Target(id, null));
        assertThat(finished.getValue()).isEqualTo(new AdminAudit.Finish(started.getValue().requestId(),
                AdminAudit.Result.DENIED, 403, null));
        assertThat(exchange.getResponse().getBodyAsString().block()).isEqualTo("{\"code\":403}");
    }

    @Test
    void preservesOriginalModelRequestAndRecordsOnlyAllowedMetadata() {
        String body = "{\"providerId\":\"demo\",\"code\":\"primary\",\"apiKey\":\"fixture-secret\"}";
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/agent/admin/model-config/directory/channels")
                .header("X-User-Id", "7").body(body));
        filter.filter(exchange, next -> DataBufferUtils.join(next.getRequest().getBody()).flatMap(buffer -> {
            try {
                assertThat(buffer.toString(StandardCharsets.UTF_8)).isEqualTo(body);
            } finally {
                DataBufferUtils.release(buffer);
            }
            return next.getResponse().setComplete();
        })).block(Duration.ofSeconds(5));
        var event = ArgumentCaptor.forClass(AdminAudit.Start.class);
        verify(audit).start(event.capture());
        assertThat(event.getValue().targets()).containsExactly(new AdminAudit.Target(null, "demo/primary"));
        assertThat(event.getValue().toString()).doesNotContain("fixture-secret");
    }

    @Test
    void recordsBatchObjectsSeparatelyAndBlocksTheWriteIfRegistrationFails() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.put("/api/article/admin/batch/unpublish")
                .header("X-User-Id", "7").body("{\"articleIds\":[21,22,21],\"reason\":\"private text\"}"));
        when(audit.start(any())).thenReturn(Mono.error(new IllegalStateException("test storage unavailable")));
        assertThatThrownBy(() -> filter.filter(exchange, next -> {
            throw new AssertionError("Unaudited mutation reached the service");
        }).block(Duration.ofSeconds(5))).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        var event = ArgumentCaptor.forClass(AdminAudit.Start.class);
        verify(audit).start(event.capture());
        assertThat(event.getValue().action()).isEqualTo("ARTICLE_BATCH_UNPUBLISH");
        assertThat(event.getValue().targets()).containsExactly(new AdminAudit.Target(21, null), new AdminAudit.Target(22, null));
        verify(audit, never()).finish(any());
    }

    @Test
    void leavesReadOnlyRequestsOutOfAudit() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest
                .get("/api/agent/admin/model-config/directory").header("X-User-Id", "7"));
        filter.filter(exchange, next -> Mono.empty()).block(Duration.ofSeconds(5));
        verifyNoInteractions(audit);
    }

    @Test
    void sendsSignedStagesToTheUserServiceAndPreservesCreatedObjectId() {
        String key = "audit-transport-fixture";
        var auth = new AuthenticationProperties();
        auth.setInternalSecret(key);
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create().host("127.0.0.1").port(0).handle((request, response) ->
                request.receive().aggregate().asString().flatMap(payload -> {
                    String stage = request.uri().substring(request.uri().lastIndexOf('/') + 1);
                    String signature = request.requestHeaders().get(AdminAudit.SIGNATURE);
                    if (!InternalTokenUtil.verifySignature(AdminAudit.signedPayload(stage, payload), signature, key)) {
                        return response.status(403).send().then();
                    }
                    requests.add(request.uri() + " " + payload);
                    return response.status(204).send().then();
                })).bindNow();
        try {
            @SuppressWarnings("unchecked")
            ObjectProvider<ReactorLoadBalancerExchangeFilterFunction> discovery = mock(ObjectProvider.class);
            var client = new AdminAuditClient(new ObjectMapper(), auth, discovery, "http://127.0.0.1:" + server.port());
            var filterWithTransport = new AdminAuditFilter(client, new ObjectMapper());
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/article/system-tag/create")
                    .header("X-User-Id", "7"));
            filterWithTransport.filter(exchange, next -> {
                var response = next.getResponse();
                return response.writeWith(Mono.just(response.bufferFactory().wrap(
                        "{\"code\":200,\"data\":{\"id\":51}}".getBytes(StandardCharsets.UTF_8))));
            }).block(Duration.ofSeconds(5));
            assertThat(requests).hasSize(2);
            assertThat(requests.get(0)).startsWith(AdminAudit.PATH + "/start ").contains("TAG_CREATE");
            assertThat(requests.get(1)).startsWith(AdminAudit.PATH + "/finish ").contains("\"createdTargetId\":51");
            assertThat(exchange.getResponse().getBodyAsString().block()).contains("\"id\":51");
        } finally {
            server.disposeNow();
        }
    }
}
