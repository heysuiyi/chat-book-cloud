package com.putl.agentservice.client.engine.dispatch;

public final class RedisDispatchKeys {
    private RedisDispatchKeys() {}

    public static String prefix(String scope) {
        return "chatbook:agent-dispatch:{" + scope + "}:";
    }
}
