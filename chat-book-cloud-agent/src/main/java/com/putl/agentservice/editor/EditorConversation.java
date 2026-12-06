package com.putl.agentservice.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.putl.agentservice.chat.ConversationWindow;
import com.putl.agentservice.chat.PublicChatMessages;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.EditorAssistResponse;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.session.AgentSessionService;
import com.putl.articleservice.api.ArticleClient;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

/** 通过已授权的文章关联定位创作会话，编辑器与创作页共用该会话的消息。 */
@Service
public class EditorConversation {

    private final WritingPlanService plans;
    private final AgentSessionMapper sessions;
    private final AgentMessageMapper messages;
    private final ConversationWindow window;
    private final ArticleClient articles;
    private final AgentSessionService sessionService;

    public EditorConversation(WritingPlanService plans, AgentSessionMapper sessions, AgentMessageMapper messages,
                              ConversationWindow window, ArticleClient articles, AgentSessionService sessionService) {
        this.plans = plans;
        this.sessions = sessions;
        this.messages = messages;
        this.window = window;
        this.articles = articles;
        this.sessionService = sessionService;
    }

    public AgentSessionDO resolve(String userId, Integer articleId, Integer sessionId) {
        if (sessionId == null) {
            if (articleId == null || articleId <= 0 || !StringUtils.hasText(userId)) {
                return null;
            }
            return sessions.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                    .eq(AgentSessionDO::getUserId, userId)
                    .eq(AgentSessionDO::getTargetArticleId, articleId)
                    .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                    .orderByDesc(AgentSessionDO::getId).last("LIMIT 1"));
        }

        var session = plans.requireOwnedSession(sessionId, userId);
        if (isUnboundEditorSession(session)) {
            if (articleId != null) requireOwnedArticle(userId, articleId);
            return session;
        }
        if (articleId == null || articleId <= 0 || !matchesArticle(session, articleId)) {
            throw new IllegalArgumentException("当前文章与创作会话不匹配");
        }
        return session;
    }

    public AgentSessionDO openTurn(String userId, Integer articleId, Integer sessionId, String title) {
        if (!StringUtils.hasText(userId)) {
            throw new IllegalArgumentException("请登录后使用编辑助手");
        }
        var session = resolve(userId, articleId, sessionId);
        if (session == null) {
            if (articleId != null) requireOwnedArticle(userId, articleId);
            var request = new CreateAgentSessionRequest();
            request.setSceneType(AgentSceneType.EDIT);
            request.setTitle(StringUtils.hasText(title) ? title : "编辑对话");
            request.setTargetArticleId(articleId);
            return plans.requireOwnedSession(sessionService.createSession(request).getSessionId(), userId);
        }
        if (articleId != null && isUnboundEditorSession(session)) {
            // 新文章首次保存时延续原编辑对话，条件更新防止并发请求把会话绑定到另一篇文章。
            sessions.update(null, Wrappers.<AgentSessionDO>lambdaUpdate()
                    .eq(AgentSessionDO::getId, session.getId())
                    .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                    .isNull(AgentSessionDO::getTargetArticleId)
                    .isNull(AgentSessionDO::getTargetDraftId)
                    .set(AgentSessionDO::getTargetArticleId, articleId));
            session = plans.requireOwnedSession(session.getId(), userId);
            if (!matchesArticle(session, articleId)) {
                throw new IllegalArgumentException("当前文章与创作会话不匹配");
            }
        }
        return session;
    }

    private boolean isUnboundEditorSession(AgentSessionDO session) {
        return session.getSceneType() == AgentSceneType.EDIT
                && session.getTargetDraftId() == null && session.getTargetArticleId() == null;
    }

    private void requireOwnedArticle(String userId, Integer articleId) {
        var result = articles.queryArticle(articleId);
        var article = result != null && result.isSuccess() ? result.getData() : null;
        if (article == null || !Objects.equals(article.getId(), articleId)
                || !Objects.equals(userId, Objects.toString(article.getUserId(), ""))) {
            throw new IllegalArgumentException("文章不存在或无权限访问");
        }
    }

    private boolean matchesArticle(AgentSessionDO session, Integer articleId) {
        if (session.getTargetArticleId() != null) {
            return Objects.equals(session.getTargetArticleId(), articleId);
        }
        if (session.getTargetDraftId() == null) {
            return false;
        }
        // 旧会话只保存草稿 ID，通过草稿核对文章和作者归属。
        var result = articles.getDraftDetail(session.getTargetDraftId());
        var draft = result != null && result.isSuccess() ? result.getData() : null;
        return draft != null && Objects.equals(draft.getDraftId(), session.getTargetDraftId())
                && Objects.equals(draft.getArticleId(), articleId) && Objects.equals(draft.getUserId(), session.getUserId());
    }

    public List<AgentMessageDO> recent(Integer sessionId) {
        return window.getRecentMessages(sessionId);
    }

    public History history(String userId, Integer articleId, Integer sessionId) {
        var session = resolve(userId, articleId, sessionId);
        if (session == null) {
            return new History(null, List.of());
        }
        var visible = messages.selectList(Wrappers.<AgentMessageDO>lambdaQuery()
                        .eq(AgentMessageDO::getSessionId, session.getId())
                        .isNull(AgentMessageDO::getArchivedBy)
                .in(AgentMessageDO::getRole, AgentMessageRole.USER, AgentMessageRole.ASSISTANT)
                        .orderByAsc(AgentMessageDO::getId)).stream()
                .filter(PublicChatMessages::isPublic)
                .filter(message -> StringUtils.hasText(message.getContent()))
                .map(message -> new HistoryMessage(message.getId(), message.getRole(), message.getContent()))
                .toList();
        return new History(session.getId(), visible);
    }

    @Transactional
    public void saveTurn(Integer sessionId, String instruction, EditorAssistResponse response,
                         AiInvocationResult<EditorAssistResponse> invocation) {
        var userMessage = AgentMessageDO.builder().sessionId(sessionId).role(AgentMessageRole.USER)
                .messageType(AgentMessageTypeConstants.TEXT).content(instruction).build();
        boolean hasCandidate = StringUtils.hasText(response.getResult());
        var assistantMessage = AgentMessageDO.builder().sessionId(sessionId).role(AgentMessageRole.ASSISTANT)
                .messageType(hasCandidate ? AgentMessageTypeConstants.EDITOR_SUGGESTION : AgentMessageTypeConstants.TEXT)
                .content(response.getReply()).payload(hasCandidate ? JsonUtil.toJsonString(response.getResult()) : null)
                .tokenInput(invocation.getTokenInput()).tokenOutput(invocation.getTokenOutput())
                .latencyMs(invocation.getLatencyMs()).build();
        messages.insert(userMessage);
        messages.insert(assistantMessage);
        // 只有两条消息一起提交后才失效缓存，下一轮从同一数据库会话重新加载历史。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                window.invalidate(sessionId);
            }
        });
    }

    public record History(Integer sessionId, List<HistoryMessage> messages) {
    }

    public record HistoryMessage(Integer id, AgentMessageRole role, String content) {
    }
}
