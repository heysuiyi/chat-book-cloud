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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class ConversationTurns {
    private final AgentSessionMapper sessions;
    private final AgentMessageMapper messages;
    private final ConversationTurnMapper turns;
    private final ConversationWindow window;

    public ConversationTurns(AgentSessionMapper sessions, AgentMessageMapper messages, ConversationTurnMapper turns, ConversationWindow window) {
        this.sessions = sessions;
        this.messages = messages;
        this.turns = turns;
        this.window = window;
    }

    @Transactional
    public Turn begin(String userId, AgentChatRequest request) {
        var session = lockOwnedSession(userId, request.getSessionId());
        boolean editing = request.getReplaceMessageId() != null;
        if (turns.countConflictingTurns(session.getId(), editing) != 0) {
            throw new IllegalArgumentException("请等待当前回复结束后再试");
        }
        String requestId = request.getRequestId();
        if (requestId == null || requestId.isBlank()) requestId = UUID.randomUUID().toString();
        if (requestId.length() > 64 || !requestId.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException("消息请求编号无效");
        }
        if (turns.countRequest(session.getId(), requestId) != 0) {
            throw new IllegalArgumentException("此消息已提交，请刷新会话查看");
        }
        AgentMessageDO replacement = editing ? replaceTail(session, request, requestId) : null;
        turns.start(session.getId(), requestId, replacement == null ? null : replacement.getId());
        return new Turn(session.getId(), requestId, replacement);
    }

    @Transactional
    public boolean finish(Turn turn, boolean completed) {
        if (turn.replacement() == null) {
            turns.completeChat(turn.sessionId(), turn.requestId());
            return false;
        }
        boolean restored = false;
        if (!completed) {
            // 若模型未写回新回答，原尾轮仍可恢复。已有新回答时保留它，防止误撤销审批提议。
            var latest = messages.selectRecentMessages(turn.sessionId(), 1);
            if (latest.size() == 1 && Objects.equals(latest.get(0).getId(), turn.replacement().getId())) {
                messages.restoreTail(turn.sessionId(), turn.requestId());
                messages.archiveMessage(turn.sessionId(), turn.requestId(), turn.replacement().getId());
                window.invalidate(turn.sessionId());
                restored = true;
            }
        }
        turns.completeEdit(turn.sessionId(), turn.requestId());
        return restored;
    }

    @Transactional
    public void restore(String userId, AgentChatRequest request) {
        var session = lockOwnedSession(userId, request.getSessionId());
        requireEditableSession(session);
        if (turns.countConflictingTurns(session.getId(), true) != 0) {
            throw new IllegalArgumentException("请等待当前回复结束后再试");
        }
        var tail = messages.selectRecentMessages(session.getId(), 2);
        if (tail.size() != 2 || !matchesPlainTail(tail.get(0), tail.get(1), request)) {
            throw new IllegalArgumentException("当前消息已变化，请刷新后重试");
        }
        String editRequestId = turns.findCompletedEdit(session.getId(), tail.get(0).getId());
        if (editRequestId == null || messages.restoreTail(session.getId(), editRequestId) != 2
                || messages.archiveTail(session.getId(), UUID.randomUUID().toString(), tail.get(0).getId(), tail.get(1).getId()) != 2) {
            throw new IllegalArgumentException("上一版消息无法恢复");
        }
        // 新请求须先通过同一会话行锁，缓存需在释放锁之前失效。
        window.invalidate(session.getId());
    }

    private AgentMessageDO replaceTail(AgentSessionDO session, AgentChatRequest request, String requestId) {
        String content = request.getContent();
        if (content == null || content.isBlank() || content.length() > 1200
                || request.getInteractionResponse() != null || request.getToolResultApprovalId() != null) {
            throw new IllegalArgumentException("请输入有效的文本消息");
        }

        requireEditableSession(session);
        var tail = messages.selectRecentMessages(session.getId(), 2);
        if (tail.size() != 2 || !matchesPlainTail(tail.get(0), tail.get(1), request)) {
            throw new IllegalArgumentException("当前尾轮已有其他操作或已更新，请刷新会话或新建分支");
        }
        if (messages.archiveTail(session.getId(), requestId, tail.get(0).getId(), tail.get(1).getId()) != 2) {
            throw new IllegalArgumentException("消息已变化，请刷新后重试");
        }
        var replacement = AgentMessageDO.builder().sessionId(session.getId()).role(AgentMessageRole.USER)
                .messageType(AgentMessageTypeConstants.TEXT).content(content.strip()).payload("{\"edited\":true}").build();
        messages.insert(replacement);
        return replacement;
    }

    private void requireEditableSession(AgentSessionDO session) {
        // 编辑器与稿件操作有各自的写入链路，独立讨论会话先启用原地编辑。
        if (session.getTargetArticleId() != null || session.getTargetDraftId() != null || session.getSceneType() == AgentSceneType.EDIT) {
            throw new IllegalArgumentException("请从上一条回答新建分支后继续");
        }
    }

    private boolean matchesPlainTail(AgentMessageDO user, AgentMessageDO reply, AgentChatRequest request) {
        var userPayload = PublicChatMessages.toResponse(user).getPayload();
        var replyPayload = PublicChatMessages.toResponse(reply).getPayload();
        return Objects.equals(user.getId(), request.getReplaceMessageId())
                && Objects.equals(reply.getId(), request.getExpectedReplyId())
                && user.getRole() == AgentMessageRole.USER && reply.getRole() == AgentMessageRole.ASSISTANT
                && AgentMessageTypeConstants.TEXT.equals(user.getMessageType())
                && AgentMessageTypeConstants.TEXT.equals(reply.getMessageType())
                && (!(userPayload instanceof JsonNode userData) || !userData.has("interactionResponse"))
                && replyPayload instanceof JsonNode replyData && replyData.path("directReply").asBoolean(false)
                && (!replyData.has("replyToMessageId") || Objects.equals(replyData.path("replyToMessageId").asInt(), user.getId()));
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

    public record Turn(int sessionId, String requestId, AgentMessageDO replacement) {
    }
}
