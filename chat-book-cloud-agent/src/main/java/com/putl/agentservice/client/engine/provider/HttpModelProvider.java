package com.putl.agentservice.client.engine.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.config.AgentModelProperties.Provider;
import com.putl.agentservice.config.ModelVendor;
import com.putl.agentservice.client.engine.response.ModelStream;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;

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

/** 统一 HTTP 传输和取消处理。请求编码、事件边界和完成条件由各厂商决定。 */
abstract class HttpModelProvider implements ModelProvider {
    private final ModelVendor vendor;
    private final Provider defaults;
    private final HttpClient http;
    final ObjectMapper json;
    final ObjectReader events;

    HttpModelProvider(ModelVendor vendor, AgentModelProperties properties, ObjectMapper json) {
        this.vendor = vendor;
        this.defaults = properties.settings(vendor.id());
        this.json = json;
        this.events = json.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        var connectTimeout = vendor == ModelVendor.OPENAI ? timeout(defaults) : Duration.ofSeconds(10);
        http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    }

    @Override
    public String id() {
        return vendor.id();
    }

    abstract HttpRequest call(ModelRequest request, boolean stream, Provider settings) throws IOException;
    abstract void decode(ModelRequest request, JsonNode root, ModelStream output);
    abstract void readStream(ModelRequest request, Provider settings, BufferedReader reader, ModelStream output) throws IOException;

    @Override
    public final void generate(ModelRequest request, Provider snapshot, ModelStream output) {
        Provider settings = snapshot == null ? defaults : snapshot;
        var control = output.control();
        control.throwIfCancelled();
        try {
            if (!output.streaming()) {
                var response = http.send(call(request, false, settings), HttpResponse.BodyHandlers.ofString());
                control.throwIfCancelled();
                UnsupportedFormatException.check(request, response.statusCode(), response.body());
                requireSuccess(response.statusCode());
                decode(request, events.readTree(response.body()), output);
                return;
            }
            var response = openStream(request, settings, control);
            try (var body = response.body();
                 var registration = control.subscribeCancellation(() -> closeQuietly(body));
                 var reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                control.throwIfCancelled();
                int status = response.statusCode();
                if (status == 400 || status == 422) {
                    UnsupportedFormatException.check(request, status, new String(body.readNBytes(4096), StandardCharsets.UTF_8));
                }
                requireSuccess(status);
                readStream(request, settings, reader, output);
                control.throwIfCancelled();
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
