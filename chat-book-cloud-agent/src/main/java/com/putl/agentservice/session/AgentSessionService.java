package com.putl.agentservice.session;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.chat.ConversationTurns;
import com.putl.agentservice.chat.PublicChatMessages;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.constants.PromptTemplates;
import com.putl.agentservice.draft.DraftDetailRead;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.PlanDocuments;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.BranchAgentSessionRequest;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentSessionCreateResponse;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse;
import com.putl.agentservice.model.vo.AgentSessionListItemResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.WorkspaceContext;
import com.putl.agentservice.notebook.NotebookInitializer;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.workspace.WritingResources;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

import static com.putl.agentservice.session.SessionOwner.currentUserId;

@Service
@RequiredArgsConstructor
public class AgentSessionService {

    private final AgentSessionMapper agentSessionMapper;
    private final AgentMessageMapper agentMessageMapper;
    private final NotebookInitializer notebookInitializer;
    private final NotebookSummaryStore notebookSummaryStore;
    private final ArticleClient articleClient;
    private final WritingPlanService writingPlans;
    private final PlanDocuments documents;
    private final AgentWorkspaceService workspaces;
    private final ConversationTurns conversations;

    private DraftDetailDTO requireArticle(int userId, Integer articleId) {
        if (articleId == null || articleId <= 0) throw new IllegalArgumentException("请选择文章");
        CommonResult<DraftDetailDTO> result = articleClient.getWorkspaceArticle(userId, articleId);
        var data = result == null || !result.isSuccess() ? null : result.getData();
        if (data == null || !Objects.equals(userId, data.getUserId()) || !articleId.equals(data.getArticleId())
                || !WritingResources.DraftState.fromArticleStatus(data.getStatus()).isReadable()
                || (data.getDraftId() != null && (data.getDraftId() <= 0
                    || data.getCurrentVersionNo() == null || data.getCurrentVersionNo() <= 0))) {
            throw new IllegalArgumentException("文章不可用或无权访问");
        }
        return data;
    }

    // 历史记录在文章失效时仍可阅读，但不得显示其他稿件或恢复成可生成新稿的普通聊天。
    private DraftDetailDTO readBoundArticle(AgentSessionDO session) {
        if (session.getTargetArticleId() == null) return null;
        try {
            var article = requireArticle(session.getUserId(), session.getTargetArticleId());
            if (session.getTargetDraftId() == null) {
                if (article.getDraftId() == null) return article;
                // 旧文章可能刚在另一条对话里首次保存。仅补齐已核实的工作稿，保留原对话排序。
                if (agentSessionMapper.completeWorkspaceBinding(session.getId(), session.getUserId(),
                        article.getArticleId(), article.getDraftId()) == 0) {
                    var current = agentSessionMapper.selectById(session.getId());
                    if (current == null || current.getStatus() == AgentSessionStatus.DELETED
                            || !article.getArticleId().equals(current.getTargetArticleId())
                            || !DraftDetailRead.readable(current, article)) return null;
                }
                session.setTargetDraftId(article.getDraftId());
                session.setNotebookMode(NotebookMode.WRITING);
                session.setSceneType(AgentSceneType.EDIT);
            }
            return DraftDetailRead.readable(session, article) ? article : null;
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    public WorkspaceContext context(Integer sessionId, Integer articleId) {
        if (sessionId == null) {
            int userId = currentUserId();
            return WorkspaceContext.of(articleId, articleId == null ? null : requireArticle(userId, articleId), null);
        }
        var session = requireOwnedSession(sessionId);
        if (articleId != null && !articleId.equals(session.getTargetArticleId())) {
            throw new IllegalArgumentException("当前会话未选用这篇文章");
        }
        return workspace(session, readBoundArticle(session));
    }

    private WorkspaceContext workspace(AgentSessionDO session, DraftDetailDTO article) {
        if (session.getTargetArticleId() == null && session.getTargetDraftId() != null) {
            return new WorkspaceContext(null, null, "UNAVAILABLE", null, null, List.of());
        }
        return WorkspaceContext.of(session.getTargetArticleId(), article, documents.current(session.getId()));
    }

    @Transactional
    public WorkspaceContext bindArticle(Integer sessionId, Integer articleId) {
        int userId = currentUserId();
        if (sessionId == null || sessionId <= 0) throw new IllegalArgumentException("请选择对话");
        var article = requireArticle(userId, articleId);
        if (article.getDraftId() == null) throw new IllegalArgumentException("请先保存文章");
        // 与首稿生成共用同一把会话行锁。只允许首次绑定，重复提交同一目标是幂等的。
        var session = agentSessionMapper.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId)
                .eq(AgentSessionDO::getUserId, userId)
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .last("FOR UPDATE"));
        if (session == null) throw new IllegalArgumentException("会话不存在或无权限访问");
        if (DraftDetailRead.readable(session, article) && articleId.equals(session.getTargetArticleId())) {
            return workspace(session, article);
        }
        if (session.getTargetDraftId() != null || (session.getTargetArticleId() != null
                && !articleId.equals(session.getTargetArticleId()))) {
            throw new IllegalArgumentException("当前对话已有稿件，请新建对话编辑另一篇文章");
        }
        conversations.requireIdle(String.valueOf(userId), sessionId);
        var change = AgentSessionDO.builder().id(sessionId).targetArticleId(articleId)
                .targetDraftId(article.getDraftId()).notebookMode(NotebookMode.WRITING)
                .sceneType(AgentSceneType.EDIT).build();
        if (agentSessionMapper.updateById(change) != 1) throw new IllegalStateException("关联文章失败");
        return workspace(change, article);
    }

    public AgentSessionCreateResponse createSession(CreateAgentSessionRequest request) {
        return createSession(request, true);
    }

    private AgentSessionCreateResponse createSession(CreateAgentSessionRequest request, boolean cacheNotebook) {
        String sessionTitle = request != null && StringUtils.hasText(request.getTitle())
                ? request.getTitle().trim()
                : "新的 AI 创作会话";
        int userId = currentUserId();
        Integer articleId = request == null ? null : request.getArticleId();
        Integer workspaceId = request == null ? null : request.getWorkspaceId();
        if (workspaceId != null) workspaces.requireOwned(workspaceId);
        var article = articleId == null ? null : requireArticle(userId, articleId);
        AgentSceneType initialScene = article == null ? AgentSceneType.DISCUSS : AgentSceneType.EDIT;
        NotebookSummary notebook = notebookInitializer.initializeNotebook(
                sessionTitle,
                initialScene);
        AgentSessionDO session = AgentSessionDO.builder()
                .userId(userId)
                .workspaceId(workspaceId)
                .sceneType(initialScene)
                .targetArticleId(articleId)
                .targetDraftId(article == null ? null : article.getDraftId())
                .title(sessionTitle)
                .status(AgentSessionStatus.ACTIVE)
                .notebookMode(article == null ? NotebookMode.CHAT : NotebookMode.WRITING)
                .planVersion(0)
                .notebookSummary(JsonUtil.toJsonString(notebook))
                .model("")
                .promptVersion(PromptTemplates.VERSION)
                .build();
        agentSessionMapper.insert(session);
        if (cacheNotebook) notebookSummaryStore.cacheNotebook(session.getId(), notebook);
        return AgentSessionCreateResponse.builder()
                .sessionId(session.getId())
                .workspaceId(workspaceId)
                .articleId(articleId)
                .build();
    }

    @Transactional
    public AgentSessionCreateResponse branchSession(BranchAgentSessionRequest request) {
        if (request == null || request.sessionId() == null || request.sessionId() <= 0
                || request.anchorMessageId() == null || request.anchorMessageId() <= 0
                || !StringUtils.hasText(request.requestId()) || request.requestId().length() > 64) {
            throw new IllegalArgumentException("请选择已完成的助手回答");
        }
        int userId = currentUserId();
        // 同一源会话的重复点击先锁住源记录，再读取已提交的请求回执。
        var source = agentSessionMapper.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, request.sessionId())
                .eq(AgentSessionDO::getUserId, userId)
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .last("FOR UPDATE"));
        if (source == null) throw new IllegalArgumentException("会话不存在或无权限访问");

        var existing = agentSessionMapper.findBranchRequest(userId, request.requestId());
        if (existing != null) {
            if (existing.sourceSessionId() != request.sessionId() || existing.anchorMessageId() != request.anchorMessageId()) {
                throw new IllegalArgumentException("分支请求已用于其他回答");
            }
            var created = requireOwnedSession(existing.sessionId());
            return AgentSessionCreateResponse.builder().sessionId(existing.sessionId())
                    .workspaceId(created.getWorkspaceId()).articleId(created.getTargetArticleId()).build();
        }

        var anchor = agentMessageMapper.selectById(request.anchorMessageId());
        if (anchor == null || !Objects.equals(anchor.getSessionId(), source.getId())
                || anchor.getArchivedBy() != null || anchor.getRole() != AgentMessageRole.ASSISTANT || !isBranchText(anchor)) {
            throw new IllegalArgumentException("请选择已完成的助手回答");
        }
        var visible = agentMessageMapper.selectList(Wrappers.<AgentMessageDO>lambdaQuery()
                .eq(AgentMessageDO::getSessionId, source.getId())
                .le(AgentMessageDO::getId, anchor.getId())
                .isNull(AgentMessageDO::getArchivedBy)
                .in(AgentMessageDO::getRole, AgentMessageRole.USER, AgentMessageRole.ASSISTANT)
                .orderByAsc(AgentMessageDO::getId)).stream().filter(this::isBranchText).toList();
        var prefix = conversations.branchPrefix(String.valueOf(userId), source.getId(), anchor.getId(), visible);
        var creation = new CreateAgentSessionRequest();
        if (source.getTargetArticleId() == null && source.getTargetDraftId() != null) {
            throw new IllegalArgumentException("原会话缺少文章关联，暂时无法创建分支");
        }
        creation.setArticleId(source.getTargetArticleId());
        creation.setWorkspaceId(source.getWorkspaceId());
        String title = Objects.toString(source.getTitle(), "创作会话");
        creation.setTitle("分支 · " + title.substring(0, Math.min(title.length(), 120)));
        var branch = createSession(creation, false);
        // 复制可读文本。表单、审批、内部工具回执和私有摘要不进入新会话。
        var copied = prefix.stream().map(entry -> AgentMessageDO.builder().sessionId(branch.getSessionId())
                .role(entry.getRole()).messageType(AgentMessageTypeConstants.TEXT).content(entry.getContent())
                .createTime(entry.getCreateTime()).build()).toList();
        copied.forEach(agentMessageMapper::insert);
        conversations.seedBranch(branch.getSessionId(), copied);
        agentSessionMapper.insertBranch(branch.getSessionId(), source.getId(), anchor.getId(), userId, request.requestId());
        return branch;
    }

    private boolean isBranchText(AgentMessageDO message) {
        var publicMessage = PublicChatMessages.toResponse(message);
        return AgentMessageTypeConstants.TEXT.equals(publicMessage.getMessageType())
                && StringUtils.hasText(message.getContent())
                && (!(publicMessage.getPayload() instanceof JsonNode payload) || !payload.has("interactionResponse"));
    }

    public AgentSessionDetailResponse getSessionDetail(Integer sessionId) {
        return getSessionDetail(sessionId, null);
    }

    public AgentSessionDetailResponse getSessionDetail(Integer sessionId, String requestId) {
        AgentSessionDO session = requireOwnedSession(sessionId);
        NotebookSummary notebook = notebookSummaryStore.getNotebook(sessionId);
        AgentSessionListItemResponse sessionInfo = toSessionListItem(session);
        if (session.getTargetArticleId() != null) {
            sessionInfo.setSceneType(AgentSceneType.EDIT);
        } else if (notebook.getCurrentScene() != null) {
            sessionInfo.setSceneType(notebook.getCurrentScene());
        }
        var messages = agentMessageMapper.selectList(Wrappers.<AgentMessageDO>lambdaQuery()
                .eq(AgentMessageDO::getSessionId, sessionId)
                .isNull(AgentMessageDO::getArchivedBy)
                .in(AgentMessageDO::getRole, AgentMessageRole.USER, AgentMessageRole.ASSISTANT)
                .orderByAsc(AgentMessageDO::getId)).stream()
                .filter(PublicChatMessages::isPublic).toList();
        AgentSessionDetailResponse.Draft draft = null;
        var data = readBoundArticle(session);
        if (data != null && data.getDraftId() != null) {
            draft = new AgentSessionDetailResponse.Draft(data.getDraftId(), data.getArticleId(),
                    data.getTitle(), data.getSummary(), data.getContent(), data.getCurrentVersionNo());
        }
        var source = agentSessionMapper.findBranchSource(sessionId);
        return AgentSessionDetailResponse.builder()
                .pendingApproval(conversations.pending(session))
                .branchSource(source == null ? null : new AgentSessionDetailResponse.BranchSource(
                        source.sourceSessionId(), source.anchorMessageId()))
                .session(sessionInfo)
                .recoveredMessageId(recoveredMessageId(messages, requestId))
                .messages(messages.stream().map(PublicChatMessages::toResponse).toList())
                .draft(draft)
                .workspace(workspace(session, data))
                .writingNotebook(writingPlans.snapshot(session))
                .build();
    }

    private static Integer recoveredMessageId(List<AgentMessageDO> messages, String requestId) {
        if (!StringUtils.hasText(requestId)) return null;
        for (int index = messages.size() - 1; index >= 0; index--) {
            var row = messages.get(index);
            var payload = JsonUtil.parseTree(row.getPayload());
            if (payload != null && requestId.equals(payload.path("requestId").textValue())) return row.getId();
        }
        return null;
    }

    public AgentSessionPageResponse getSessionPage(Integer pageNo, Integer pageSize, String keyword,
                                                   Integer workspaceId, Integer articleId) {
        if (workspaceId != null) workspaces.requireOwned(workspaceId);
        if (articleId != null && articleId <= 0) throw new IllegalArgumentException("无效的文章");
        int normalizedPageNo = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int normalizedPageSize = pageSize == null || pageSize < 1 ? 12 : Math.min(pageSize, 50);
        String normalizedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;

        Page<AgentSessionDO> page = agentSessionMapper.selectPage(
                new Page<>(normalizedPageNo, normalizedPageSize),
                Wrappers.<AgentSessionDO>lambdaQuery()
                        .eq(AgentSessionDO::getUserId, currentUserId())
                        .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                        .eq(articleId != null, AgentSessionDO::getTargetArticleId, articleId)
                        .eq(workspaceId != null, AgentSessionDO::getWorkspaceId, workspaceId)
                        .isNull(workspaceId == null && articleId == null, AgentSessionDO::getWorkspaceId)
                        .like(StringUtils.hasText(normalizedKeyword), AgentSessionDO::getTitle, normalizedKeyword)
                        .orderByDesc(AgentSessionDO::getUpdateTime)
                        .orderByDesc(AgentSessionDO::getId));

        List<AgentSessionListItemResponse> list = page.getRecords().stream()
                .map(this::toSessionListItem)
                .toList();
        return AgentSessionPageResponse.builder()
                .list(list)
                .total(page.getTotal())
                .build();
    }

    public void deleteSession(Integer sessionId) {
        Integer userId = currentUserId();
        if (sessionId == null || sessionId <= 0 || userId <= 0) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        int updated = agentSessionMapper.update(
                AgentSessionDO.builder().status(AgentSessionStatus.DELETED).build(),
                Wrappers.<AgentSessionDO>lambdaUpdate()
                        .eq(AgentSessionDO::getId, sessionId)
                        .eq(AgentSessionDO::getUserId, userId)
                        .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED));
        if (updated == 0 && !agentSessionMapper.exists(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId)
                .eq(AgentSessionDO::getUserId, userId)
                .eq(AgentSessionDO::getStatus, AgentSessionStatus.DELETED))) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
    }

    private AgentSessionDO requireOwnedSession(Integer sessionId) {
        if (sessionId == null || sessionId <= 0) {
            throw new IllegalArgumentException("会话不存在或已失效");
        }
        AgentSessionDO session = agentSessionMapper.selectOne(Wrappers.<AgentSessionDO>lambdaQuery()
                .eq(AgentSessionDO::getId, sessionId)
                .eq(AgentSessionDO::getUserId, currentUserId())
                .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
                .last("limit 1"));
        if (session == null) {
            throw new IllegalArgumentException("会话不存在或无权限访问");
        }
        return session;
    }

    private AgentSessionListItemResponse toSessionListItem(AgentSessionDO session) {
        return AgentSessionListItemResponse.builder()
                .id(session.getId())
                .title(session.getTitle())
                .sceneType(session.getSceneType())
                .status(session.getStatus())
                .workspaceId(session.getWorkspaceId())
                .articleId(session.getTargetArticleId())
                .createTime(session.getCreateTime())
                .updateTime(session.getUpdateTime())
                .build();
    }
}
