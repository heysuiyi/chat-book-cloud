package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class ChatActivity {
    private final Map<String, Item> items = new LinkedHashMap<>();
    private Consumer<Change> observer = ignored -> {};
    private int revision;

    void observe(Consumer<Change> observer) {
        this.observer = observer;
    }

    void update(Item item) {
        items.put(item.id(), item);
        observer.accept(new Change(++revision, item, null));
    }

    void appendSummary(String id, String delta) {
        if (delta.isEmpty()) return;
        Item item = items.get(id);
        String previous = item == null ? "" : item.detail();
        items.put(id, new Item(id, "reasoning", "思考摘要", "running", previous + delta, null));
        observer.accept(new Change(++revision, new Item(id, "reasoning", "思考摘要", "running", null, null), delta));
    }

    void setThinking(String id, boolean active) {
        update(new Item(id, "thinking", "思考", active ? "running" : "completed", null, null));
    }

    void finishThinking() {
        for (Item item : List.copyOf(items.values())) {
            if (("reasoning".equals(item.kind()) || "thinking".equals(item.kind())) && "running".equals(item.status())) {
                update(new Item(item.id(), item.kind(), item.title(), "completed", item.detail(), null));
            }
        }
    }

    Object attachTo(Object payload, long durationMs) {
        if (items.isEmpty()) return payload;
        var mapper = JsonUtil.getObjectMapper();
        ObjectNode result = payload == null ? mapper.createObjectNode() : mapper.valueToTree(payload);
        result.set("activity", mapper.valueToTree(new Snapshot(revision, List.copyOf(items.values()), durationMs)));
        return result;
    }

    record Item(String id, String kind, String title, String status, String detail, String approvalId) {}
    record Change(int revision, Item item, String delta) {}
    record Snapshot(int revision, List<Item> items, long durationMs) {}
}
