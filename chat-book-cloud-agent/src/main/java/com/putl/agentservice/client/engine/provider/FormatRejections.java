package com.putl.agentservice.client.engine.provider;

import com.putl.agentservice.client.engine.request.ModelRequest;
import com.putl.agentservice.config.AgentModelProperties.Provider;

import java.util.LinkedHashMap;
import java.util.concurrent.TimeUnit;

/** 每项可选能力独享有界缓存。更换渠道连接后重新协商，不保留请求内容、密钥或错误正文。 */
final class FormatRejections {
    private static final long TTL = TimeUnit.MINUTES.toNanos(10);
    private final LinkedHashMap<Key, Long> rejected = new LinkedHashMap<>();

    private record Key(Long channel, long revision, String endpoint, String model) {
        static Key of(Provider settings, ModelRequest request) {
            return new Key(settings.getChannelId(), settings.getConnectionVersion(), settings.getBaseUrl(), request.getModel());
        }
    }

    synchronized boolean contains(Provider settings, ModelRequest request) {
        var key = Key.of(settings, request);
        Long until = rejected.get(key);
        if (until == null) return false;
        if (System.nanoTime() - until < 0) return true;
        rejected.remove(key);
        return false;
    }

    synchronized void remember(Provider settings, ModelRequest request) {
        rejected.put(Key.of(settings, request), System.nanoTime() + TTL);
        if (rejected.size() > 512) rejected.remove(rejected.keySet().iterator().next());
    }
}
