package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.AgentModelProperties.Provider;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.model.vo.AiInvocationResult;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

/** 统一 HTTP 传输和取消处理。请求编码、事件边界和完成条件由各厂商决定。 */
abstract class HttpModelProvider implements ModelProvider {
    private final ModelVendor vendor;
    private final Provider defaults;
    private final HttpClient http;
    final ObjectMapper json;

    HttpModelProvider(ModelVendor vendor, AgentModelProperties properties, ObjectMapper json) {
        this.vendor = vendor;
        this.defaults = properties.settings(vendor.id());
        this.json = json;
        var connectTimeout = vendor == ModelVendor.OPENAI ? timeout(defaults) : Duration.ofSeconds(10);
        http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    }

    @Override
    public String id() {
        return vendor.id();
    }

    abstract HttpRequest call(ModelRequest request, boolean stream, Provider settings) throws IOException;
    abstract AiInvocationResult<String> decode(ModelRequest request, JsonNode root, Instant start);
    abstract AiInvocationResult<String> readStream(ModelRequest request, BufferedReader reader, Consumer<String> consumer,
                                                   StreamingControl control, Instant start) throws IOException;

    @Override
    public AiInvocationResult<String> execute(ModelRequest request) {
        return execute(request, defaults);
    }

    @Override
    public AiInvocationResult<String> execute(ModelRequest request, Provider snapshot) {
        Instant start = Instant.now();
        try {
            var response = http.send(call(request, false, snapshot), HttpResponse.BodyHandlers.ofString());
            requireSuccess(response.statusCode());
            return decode(request, json.readTree(response.body()), start);
        } catch (InterruptedException | IOException ex) {
            throw failure(ex, StreamingControl.noop());
        }
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer, StreamingControl control) {
        return executeStream(request, consumer, control, defaults);
    }

    @Override
    public AiInvocationResult<String> executeStream(ModelRequest request, Consumer<String> consumer,
                                                    StreamingControl control, Provider snapshot) {
        Instant start = Instant.now();
        if (control == null) control = StreamingControl.noop();
        control.throwIfCancelled();
        try {
            var response = openStream(request, snapshot, control);
            try (var body = response.body();
                 var registration = control.subscribeCancellation(() -> closeQuietly(body));
                 var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                control.throwIfCancelled();
                requireSuccess(response.statusCode());
                var result = readStream(request, reader, consumer == null ? ignored -> {} : consumer, control, start);
                control.throwIfCancelled();
                return result;
            }
        } catch (InterruptedException | IOException ex) {
            throw failure(ex, control);
        }
    }

    HttpResponse<InputStream> openStream(ModelRequest request, Provider settings, StreamingControl control)
            throws IOException, InterruptedException {
        return sendStream(call(request, true, settings));
    }

    HttpResponse<InputStream> sendStream(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    HttpRequest post(URI uri, Provider settings, boolean stream, Object body, String bearer) throws IOException {
        var builder = HttpRequest.newBuilder(uri).timeout(timeout(settings))
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json");
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return builder.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
    }

    private static Duration timeout(Provider settings) {
        Integer configured = settings.getTimeoutMs();
        return Duration.ofMillis(configured == null ? 300_000 : Math.max(1, configured));
    }

    void requireSuccess(int status) {
        if (status < 200 || status >= 300) throw ModelProvider.httpError(vendor.displayName(), status);
    }

    private IllegalStateException failure(Exception ex, StreamingControl control) {
        boolean interrupted = ex instanceof InterruptedException;
        if (interrupted) Thread.currentThread().interrupt();
        control.throwIfCancelled();
        // Gemini 的地址含有凭证，不能将底层异常及其请求地址带出适配器。
        if (vendor == ModelVendor.GEMINI) {
            return new IllegalStateException(interrupted ? "Gemini 请求中断" : "Gemini 请求或响应读取失败");
        }
        return new IllegalStateException(vendor.displayName() + (interrupted ? " 请求中断" : " 请求失败"), ex);
    }

    static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // 取消和读完响应可能同时关闭流。
        }
    }
}
