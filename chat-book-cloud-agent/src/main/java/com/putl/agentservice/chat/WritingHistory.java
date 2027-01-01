package com.putl.agentservice.chat;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.ConversationTurnMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.tool.ToolApprovalService;
import online.putl.harness.ConversationEntry.Custom;
import online.putl.harness.ConversationEntry;
import online.putl.harness.ConversationStore;
import online.putl.harness.Harness;
import online.putl.harness.ResourceHistory;
import online.putl.harness.approval.ToolOutcome;
import online.putl.harness.model.content.*;
import online.putl.harness.model.message.*;
import online.putl.harness.resource.ResourceRef;

import java.io.IOException;
import java.util.*;

/**
 * 一次已验证的会话提交独占一个实例。ConversationTurns 排斥同会话并发提交。
 * 回执先持久化供断线重试，其他变更与页面回答在同一事务提交。模型执行期间不持有数据库连接。
 */
final class WritingHistory implements ConversationStore {
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    private interface Tagged {}
    private abstract static class Arguments {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        Arguments(Map<String, ?> values) {}
        @JsonValue abstract Map<String, Object> values();
    }

    // 仅支持写作渠道产生的文本、无参工具和字符串/整数书签，不从持久化数据加载任意 Java 类型。
    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new Jdk8Module()).registerModule(new JavaTimeModule())
            .addMixIn(ConversationEntry.Content.class, Tagged.class)
            .addMixIn(Message.class, Tagged.class).addMixIn(AssistantBlock.class, Tagged.class)
            .addMixIn(DataBlock.class, Tagged.class).addMixIn(JsonObject.class, Arguments.class);
    static {
        JSON.addMixIn(ResourceHistory.Exchange.class, Tagged.class);
        JSON.registerModule(new SimpleModule()
                .addKeySerializer(ResourceRef.class, new JsonSerializer<>() {
                    @Override public void serialize(ResourceRef key, JsonGenerator output, SerializerProvider provider) throws IOException {
                        output.writeFieldName(JSON.writeValueAsString(key));
                    }
                }).addKeyDeserializer(ResourceRef.class, new KeyDeserializer() {
                    @Override public Object deserializeKey(String key, DeserializationContext context) throws IOException {
                        return JSON.readValue(key, ResourceRef.class);
                    }
                }));
        JSON.registerSubtypes(ResourceHistory.Read.class, ResourceHistory.Page.class,
                ConversationEntry.MessageEntry.class, Custom.class, ConversationEntry.Compaction.class,
                UserMessage.class, AssistantMessage.class, ToolResultMessage.class, TextBlock.class, ToolCallBlock.class);
    }

    // 只用于分支和回执操作，没有执行工具或调用远端模型的能力。
    private static final Harness JOURNAL = Harness.builder().decisions(turn -> {
        throw new IllegalStateException("历史维护不能启动生成");
    }).build();

    private final ConversationTurnMapper mapper;
    private final int session;
    private long persisted;
    private Snapshot state;
    private Writer active;
    private String writerId;

    WritingHistory(ConversationTurnMapper mapper, int session) {
        this.mapper = mapper;
        this.session = session;
        try {
            var data = mapper.history(session);
            state = data == null ? Snapshot.empty() : JSON.readValue(data, Snapshot.class);
            if (data != null && (state.entries().isEmpty()
                    || !(state.entries().get(0).content() instanceof Custom root)
                    || !"root".equals(root.type()) || !Objects.equals(session, root.data().get("session")))) {
                throw new IllegalStateException("会话历史不属于当前会话");
            }
            persisted = state.version();
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("无法打开会话历史，请联系管理员");
        }
    }

    String claim() {
        writerId = UUID.randomUUID().toString();
        return writerId;
    }

    boolean renew() { return writerId != null && mapper.renew(session, writerId) == 1; }

    void requireWriter() {
        if (writerId != null && !renew()) throw new IllegalStateException("当前会话已由其他请求接管，请刷新后重试");
    }

    @Override public Snapshot load() { return state; }

    @Override public Writer acquire() {
        if (active != null) throw new IllegalStateException("会话正在生成回复");
        return active = new Writer() {
            @Override public void commit(long expected, Change change) {
                if (active != this || state.version() != expected) throw new ConcurrentModificationException();
                state = state.next(change);
                if (change.receipt().isPresent()) save();
            }
            @Override public void close() { if (active == this) active = null; }
        };
    }

    void save() {
        if (persisted == state.version()) return;
        try {
            requireWriter();
            var data = JSON.writeValueAsString(state);
            int count = persisted == 0 ? mapper.createHistory(session, state.version(), data)
                    : mapper.saveHistory(session, persisted, state.version(), data);
            if (count != 1) throw new IllegalStateException("会话已变化，请刷新后重试");
            persisted = state.version();
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("无法保存会话历史");
        }
    }

    private Optional<Custom> last(String type) {
        var path = state.branch();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof Custom item && item.type().equals(type)) return Optional.of(item);
        }
        return Optional.empty();
    }

    String pending() {
        if (state.continuation().isEmpty()) return null;
        return last("reply").map(item -> (String) item.data().get("approval"))
                .orElseThrow(() -> new IllegalStateException("缺少对应的审批卡片"));
    }

    void requireReady(String user, String approval, ToolApprovalService approvals) {
        String id = pending();
        if (id == null) {
            if (approval != null && state.entries().stream().anyMatch(e -> e.content() instanceof Custom item
                    && approval.equals(item.data().get("approval")))) {
                throw new IllegalArgumentException("已处理此审批，请刷新会话查看");
            }
            return;
        }
        if (id.equals(approval)) return;
        if (approval != null) throw new IllegalArgumentException("审批与待继续的任务不匹配");
        if (state.continuation().orElseThrow().turn().calls().isEmpty()) {
            throw new IllegalArgumentException("操作已完成，请先继续回复");
        }
        ToolApprovalService.Status status;
        try {
            status = approvals.read(user, session, id).status();
        } catch (IllegalArgumentException expired) {
            status = null;
        }
        if (status != null && status != ToolApprovalService.Status.DECLINED) {
            throw new IllegalArgumentException("请先确认或取消当前操作，已执行的操作请先继续回复");
        }
        String reason = status == null ? "授权已过期，操作结果未核实" : "作者已取消本次操作";
        var pending = state.continuation().orElseThrow();
        // 取消不调用模型。交给框架关联原调用，下一次 prompt 从新的用户指令开始。
        try (var chat = JOURNAL.conversation(this)) {
            chat.recordToolResults(pending.reference(), List.of(ToolOutcome.denied(0, reason)));
        }
        state = state.next(Change.append(List.of()));
        save();
    }

    int lastReply() {
        return last("reply").map(item -> (Integer) item.data().get("id")).orElse(0);
    }

    // 在当前请求的快照上切到选中回答。源会话不提交此次移动，子会话只导入该路径的可见文本。
    List<AgentMessageDO> branch(int anchor, List<AgentMessageDO> visible) {
        var entries = state.entries();
        var point = entries.stream().filter(entry -> entry.content() instanceof Custom item
                && "reply".equals(item.type()) && Objects.equals(item.data().get("id"), anchor)).findFirst();
        if (point.isEmpty()) return visible; // 旧版回答只有数据库中的活动路径
        if (!state.branch().contains(point.get())) throw new IllegalArgumentException("所选回答已不在当前对话中");
        select(point.get().id());
        var excluded = pageIds(entries);
        excluded.removeAll(pageIds(state.branch()));
        return visible.stream().filter(row -> !excluded.contains(row.getId())).toList();
    }

    private static Set<Integer> pageIds(List<ConversationEntry> entries) {
        var ids = new HashSet<Integer>();
        for (var entry : entries) {
            if (!(entry.content() instanceof Custom item) || !"reply".equals(item.type())) continue;
            ids.add((Integer) item.data().get("id"));
            if (item.data().get("question") instanceof Integer question) ids.add(question);
        }
        return ids;
    }

    void rewind(String requestId, Integer reply) {
        if (reply == null || lastReply() != reply) return;
        var old = state.leafId().orElseThrow();
        var start = last("prompt");
        select(start.map(item -> (String) item.data().get("parent")).orElse(state.entries().get(0).id()));
        mark("edit", Map.of("request", requestId, "original", old));
    }

    private void select(String entryId) {
        try (var chat = JOURNAL.conversation(this)) {
            chat.branch(entryId);
        }
    }

    void restore(String requestId) {
        var edit = last("edit").filter(item -> requestId.equals(item.data().get("request")));
        if (edit.isPresent()) select((String) edit.get().data().get("original"));
        else if (!state.entries().isEmpty()) select(state.entries().get(0).id());
        save();
    }

    void begin(List<AgentMessageDO> imported) {
        importMessages(imported);
        mark("prompt", Map.of("parent", state.leafId().orElseThrow()));
    }

    void importMessages(List<AgentMessageDO> imported) {
        if (state.entries().isEmpty()) mark("root", Map.of("session", session));
        // 旧版问答及编辑器在对话外保存的消息只导入一次，跳过未结算的工具和审批载荷。
        var rows = new ArrayList<Message>();
        for (var row : imported) {
            String text = row.getContent();
            if (text == null || text.isBlank() || AgentMessageTypeConstants.TOOL_APPROVAL.equals(row.getMessageType())) continue;
            if (row.getRole() == AgentMessageRole.USER) rows.add(UserMessage.text(text));
            else if (row.getRole() == AgentMessageRole.ASSISTANT) rows.add(AssistantMessage.text(text));
        }
        if (!rows.isEmpty()) {
            state = state.next(Change.append(rows));
            var latest = imported.get(imported.size() - 1).getId();
            if (latest != null) mark("reply", Map.of("id", latest));
        }
    }

    // 直接执行、历史卡片和业务拒绝没有模型的终态文本，补入网关可读的实际回执。
    void complete(AgentMessageDO input, String content, String toolContext) {
        if (state.continuation().isPresent()) return;
        var path = state.branch();
        var last = path.get(path.size() - 1).content();
        if (last instanceof Custom custom && "prompt".equals(custom.type())) {
            state = state.next(Change.append(List.of(UserMessage.text("[TOOL_RESULT 数据]\n" + input.getContent()))));
        } else if (last instanceof ConversationEntry.MessageEntry item && item.message() instanceof AssistantMessage reply) {
            if (reply.stopReason() == StopReason.STOP) return;
            if (reply.hasToolCalls()) {
                state = state.next(Change.append(List.of(ToolResultMessage.error(reply.toolCalls().get(0), content))));
            }
        }
        String text = toolContext == null ? content : content + "\n[TOOL_RESULT 数据]\n" + toolContext;
        state = state.next(Change.append(List.of(AssistantMessage.text(Objects.toString(text, "")))));
    }

    void finish(Integer question, Integer id, String approval) {
        var bookmark = new HashMap<String, Object>();
        bookmark.put("id", Objects.requireNonNull(id));
        if (question != null) bookmark.put("question", question);
        if (approval != null) bookmark.put("approval", approval);
        mark("reply", bookmark);
        save();
    }

    private void mark(String name, Map<String, ?> values) {
        state = state.next(Change.custom(name, JsonObject.of(values)));
    }
}
