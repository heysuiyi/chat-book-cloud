package com.putl.agentservice.chat;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.ConversationTurnMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse.PendingApproval;
import com.putl.agentservice.tool.ToolApprovalService;
import com.putl.agentservice.workspace.WritingTool;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ConversationTurns {
    private final AgentSessionMapper sessions;
    private final AgentMessageMapper messages;
    private final ConversationTurnMapper turns;
    private final ToolApprovalService approvals;
    private final Set<WritingHistory> running = ConcurrentHashMap.newKeySet();

    @Scheduled(fixedDelay = 30_000)
    public void renewWriters() {
        for (var history : running) if (!history.renew()) running.remove(history);
    }

    public void watch(Turn turn) { running.add(turn.history()); }

    public ConversationTurns(AgentSessionMapper sessions, AgentMessageMapper messages,
                             ConversationTurnMapper turns, ToolApprovalService approvals) {
        this.sessions = sessions;
        this.messages = messages;
        this.turns = turns;
        this.approvals = approvals;
    }

    @Transactional
    public Turn begin(String userId, AgentChatRequest request) {
        var session = lockOwnedSession(userId, request.getSessionId());
        boolean editing = request.replacesMessage();
        String originalRequest = request.getReplaceRequestId();
        if ((request.getExpectedReplyId() != null && request.getReplaceMessageId() == null)
                || (originalRequest != null && (request.getReplaceMessageId() != null || originalRequest.isBlank()))) {
            throw new IllegalArgumentException("请指定要替换的原消息");
        }
        var history = open(userId, session.getId(), request.getToolResultApprovalId());
        String requestId = request.getRequestId();
        if (requestId == null || requestId.isBlank()) requestId = UUID.randomUUID().toString();
        if (requestId.length() > 64 || !requestId.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException("消息请求编号无效");
        }
        if (turns.countRequest(session.getId(), requestId) != 0) {
            throw new IllegalArgumentException("此消息已提交，请刷新会话查看");
        }
        AgentMessageDO replacement = editing ? replaceTail(session, request, requestId) : null;
        if (editing) history.rewind(requestId, request.getExpectedReplyId());
        turns.start(session.getId(), requestId, replacement == null ? null : replacement.getId(), history.claim());
        return new Turn(session.getId(), requestId, replacement, history);
    }

    @Transactional
    public boolean finish(Turn turn, boolean completed) {
        running.remove(turn.history());
        if (!turn.history().renew()) return false;
        return close(turn.sessionId(), turn.requestId(), turn.replacement() == null ? null : turn.replacement().getId(), completed);
    }

    private boolean close(int session, String request, Integer replacement, boolean completed) {
        if (replacement == null) {
            turns.completeChat(session, request);
            return false;
        }
        boolean restored = false;
        if (!completed) {
            // 若模型未写回新回答，原尾轮仍可恢复。已有新回答时保留它，防止误撤销审批提议。
            var latest = messages.selectRecentMessages(session, 1);
            if (latest.size() == 1 && Objects.equals(latest.get(0).getId(), replacement)) {
                messages.restoreTail(session, request);
                messages.archiveMessage(session, request, replacement);
                restored = true;
            }
        }
        turns.completeEdit(session, request);
        return restored;
    }

    @Transactional
    public void restore(String userId, AgentChatRequest request) {
        var session = lockOwnedSession(userId, request.getSessionId());
        var history = open(userId, session.getId(), null);
        var tail = messages.selectRecentMessages(session.getId(), 2);
        if (request.getExpectedReplyId() == null || !matchesPlainTail(session, tail, request)) {
            throw new IllegalArgumentException("当前消息已变化，请刷新后重试");
        }
        String editRequestId = turns.findCompletedEdit(session.getId(), tail.get(0).getId());
        if (editRequestId == null || messages.restoreTail(session.getId(), editRequestId) != 2
                || messages.archiveTail(session.getId(), UUID.randomUUID().toString(), tail.get(0).getId(), tail.get(1).getId()) != 2) {
            throw new IllegalArgumentException("上一版消息无法恢复");
        }
        history.restore(editRequestId);
    }

    public PendingApproval pending(AgentSessionDO session) {
        var history = new WritingHistory(turns, session.getId());
        String id = history.pending();
        if (id == null) return null;
        if (history.load().continuation().orElseThrow().turn().calls().isEmpty()) return new PendingApproval(id, true);
        try {
            var record = approvals.read(session.getUserId().toString(), session.getId(), id);
            if (record.status() == ToolApprovalService.Status.DECLINED) return null;
            boolean ready = record.status() == ToolApprovalService.Status.COMPLETED
                    || (record.status() == ToolApprovalService.Status.APPROVED && session.getTargetDraftId() != null
                    && WritingTool.START_ARTICLE_DRAFT.matches(record.tool()));
            return new PendingApproval(id, ready);
        } catch (IllegalArgumentException expired) {
            return null;
        }
    }

    // 调用者已在事务内持有本人会话行锁。跨进程的生成互斥范围包括恢复和编辑。
    public List<AgentMessageDO> branchPrefix(String userId, int sessionId, int anchor, List<AgentMessageDO> visible) {
        return open(userId, sessionId, null).branch(anchor, visible);
    }

    public void seedBranch(int sessionId, List<AgentMessageDO> copied) {
        var history = new WritingHistory(turns, sessionId);
        history.importMessages(copied);
        history.save();
    }

    public void requireIdle(String userId, int sessionId) {
        open(userId, sessionId, null);
    }

    private WritingHistory open(String userId, int sessionId, String approval) {
        int active = turns.countConflictingTurns(sessionId);
        if (active > 0) {
            var expired = turns.expired(sessionId);
            if (expired.size() != active) throw new IllegalArgumentException("请等待当前回复结束后再试");
            for (var old : expired) close(sessionId, old.requestId(), old.editMessageId(), false);
        }
        var history = new WritingHistory(turns, sessionId);
        history.requireReady(userId, approval, approvals);
        return history;
    }

    private AgentMessageDO replaceTail(AgentSessionDO session, AgentChatRequest request, String requestId) {
        String content = request.getContent();
        if (content == null || content.isBlank() || content.length() > 2000
                || request.getInteractionResponse() != null || request.getToolResultApprovalId() != null) {
            throw new IllegalArgumentException("请输入有效的文本消息");
        }

        boolean answered = request.getExpectedReplyId() != null;
        int count = answered ? 2 : 1;
        var tail = messages.selectRecentMessages(session.getId(), count);
        if (!matchesPlainTail(session, tail, request)) {
            throw new IllegalArgumentException("原消息未保存或会话已更新，请刷新后重试");
        }
        int archived = answered
                ? messages.archiveTail(session.getId(), requestId, tail.get(0).getId(), tail.get(1).getId())
                : messages.archiveMessage(session.getId(), requestId, tail.get(0).getId());
        if (archived != count) {
            throw new IllegalArgumentException("消息已变化，请刷新后重试");
        }
        // 只有完整的旧问答可通过“恢复上一版”找回。两种编辑在生成失败时都由 finish 回退。
        var replacement = AgentMessageDO.builder().sessionId(session.getId()).role(AgentMessageRole.USER)
                .messageType(AgentMessageTypeConstants.TEXT).content(content.strip())
                .payload(answered ? "{\"edited\":true}" : null).build();
        messages.insert(replacement);
        return replacement;
    }

    private boolean matchesQuestion(AgentMessageDO user, AgentChatRequest request) {
        if (user.getRole() != AgentMessageRole.USER || !AgentMessageTypeConstants.TEXT.equals(user.getMessageType())) {
            return false;
        }
        var data = JsonUtil.parseTree(user.getPayload());
        if (data != null && data.has("interactionResponse")) return false;
        if (request.getReplaceMessageId() != null) return Objects.equals(user.getId(), request.getReplaceMessageId());
        return data != null && data.path("requestId").isTextual()
                && data.path("requestId").textValue().equals(request.getReplaceRequestId());
    }

    private boolean matchesPlainTail(AgentSessionDO session, List<AgentMessageDO> tail, AgentChatRequest request) {
        if (tail.isEmpty() || !matchesQuestion(tail.get(0), request)) return false;
        // 没有回答编号时只能替换尚未获答的最后一条提问。迟到的回答或工具记录都使本次编辑失效。
        if (request.getExpectedReplyId() == null) return tail.size() == 1;
        if (tail.size() != 2 || request.getReplaceMessageId() == null) return false;

        // 关联稿件时必须有明确的问答关联，旧版无关联编号的回答仅在独立讨论中可改。
        boolean linked = session.getTargetArticleId() != null || session.getTargetDraftId() != null
                || session.getSceneType() == AgentSceneType.EDIT;
        var reply = tail.get(1);
        var replyPayload = PublicChatMessages.toResponse(reply).getPayload();
        return Objects.equals(reply.getId(), request.getExpectedReplyId())
                && reply.getRole() == AgentMessageRole.ASSISTANT
                && AgentMessageTypeConstants.TEXT.equals(reply.getMessageType())
                && replyPayload instanceof JsonNode replyData && replyData.path("directReply").asBoolean(false)
                && (replyData.has("replyToMessageId")
                    ? Objects.equals(replyData.path("replyToMessageId").asInt(), request.getReplaceMessageId()) : !linked);
    }

    private AgentSessionDO lockOwnedSession(String userId, Integer sessionId) {
        if (sessionId == null || userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        var session = sessions.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId)
                .eq(AgentSessionDO::getUserId, userId)
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .last("FOR UPDATE"));
        if (session == null) throw new IllegalArgumentException("会话不存在或无权限访问");
        return session;
    }

    public record Turn(int sessionId, String requestId, AgentMessageDO replacement, WritingHistory history) {
    }
}
