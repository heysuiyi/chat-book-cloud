package com.putl.agentservice.api.websocket;

import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;

import java.util.LinkedHashMap;

public final class CommandFailure {
    private CommandFailure() {}

    public static String of(String event, Integer sessionId, String requestId, String message) {
        var data = new LinkedHashMap<String, Object>();
        if (sessionId != null) data.put("sessionId", sessionId);
        if (requestId != null) data.put("requestId", requestId);
        data.put("message", message);
        return WebSocketResult.of(event, data);
    }
}
