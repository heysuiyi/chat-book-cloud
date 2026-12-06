package fun.amireux.chat.book.gateway.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import fun.amireux.chat.book.framework.common.pojo.AdminAudit;
import fun.amireux.chat.book.framework.common.utils.InternalTokenUtil;
import fun.amireux.chat.book.gateway.config.AuthenticationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;

@Component
class AdminAuditClient {
    private final WebClient http;
    private final ObjectMapper json;
    private final String secret;

    AdminAuditClient(ObjectMapper json, AuthenticationProperties auth,
                     ObjectProvider<ReactorLoadBalancerExchangeFilterFunction> loadBalancer,
                     @Value("${USER_SERVICE_URI:lb://chat-book-cloud-user}") String userService) {
        var builder = WebClient.builder();
        if (userService.startsWith("lb://")) {
            builder.filter(loadBalancer.getObject()).baseUrl("http://" + userService.substring(5));
        } else {
            builder.baseUrl(userService);
        }
        this.http = builder.build();
        this.json = json;
        this.secret = auth.getInternalSecret();
    }

    Mono<Void> start(AdminAudit.Start event) { return send("start", event); }

    Mono<Void> finish(AdminAudit.Finish event) { return send("finish", event).retry(1); }

    private Mono<Void> send(String stage, Object event) {
        return Mono.fromCallable(() -> json.writeValueAsString(event)).flatMap(payload -> http.post()
                        .uri(AdminAudit.PATH + "/" + stage)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(AdminAudit.SIGNATURE,
                                InternalTokenUtil.generateSignature(AdminAudit.signedPayload(stage, payload), secret))
                        .bodyValue(payload)
                        .retrieve().toBodilessEntity())
                .timeout(Duration.ofSeconds(3)).then();
    }
}
