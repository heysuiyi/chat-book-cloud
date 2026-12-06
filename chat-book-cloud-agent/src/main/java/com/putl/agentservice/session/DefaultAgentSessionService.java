package com.putl.agentservice.session;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.putl.agentservice.config.AgentModelProperties;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.chat.PublicChatMessages;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.enums.AgentSceneType;
import com.putl.agentservice.enums.AgentSessionStatus;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.AgentSessionMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.BranchAgentSessionRequest;
import com.putl.agentservice.model.dto.CreateAgentSessionRequest;
import com.putl.agentservice.model.vo.AgentSessionCreateResponse;
import com.putl.agentservice.model.vo.AgentSessionDetailResponse;
import com.putl.agentservice.model.vo.AgentSessionListItemResponse;
import com.putl.agentservice.model.vo.AgentSessionPageResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.NotebookInitializer;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.session.AgentSessionService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

@Service
public class DefaultAgentSessionService implements AgentSessionService {

    private final AgentSessionMapper agentSessionMapper;
    private final AgentMessageMapper agentMessageMapper;
    private final NotebookInitializer notebookInitializer;
    private final NotebookSummaryStore notebookSummaryStore;
    private final AgentModelProperties anthropicProperties;
    private final ArticleClient articleClient;
    private final WritingPlanService writingPlans;

    public DefaultAgentSessionService(AgentSessionMapper agentSessionMapper,
                                   AgentMessageMapper agentMessageMapper,
                                   NotebookInitializer notebookInitializer,
                                   NotebookSummaryStore notebookSummaryStore,
                                   AgentModelProperties anthropicProperties,
                                   ArticleClient articleClient,
                                   WritingPlanService writingPlans) {
        this.agentSessionMapper = agentSessionMapper;
        this.agentMessageMapper = agentMessageMapper;
        this.notebookInitializer = notebookInitializer;
        this.notebookSummaryStore = notebookSummaryStore;
        this.anthropicProperties = anthropicProperties;
        this.articleClient = articleClient;
        this.writingPlans = writingPlans;
    }

    @Override
    public AgentSessionCreateResponse createSession(CreateAgentSessionRequest request) {
        return createSession(request, true);
    }

    private AgentSessionCreateResponse createSession(CreateAgentSessionRequest request, boolean cacheNotebook) {
        String sessionTitle = request != null && StringUtils.hasText(request.getTitle())
                ? request.getTitle().trim()
                : "新的 AI 创作会话";
        AgentSceneType initialScene = AgentSceneType.initialScene(
                request == null ? null : request.getSceneType(),
                request == null ? null : request.getTargetDraftId());
        NotebookSummary notebook = notebookInitializer.initializeNotebook(
                sessionTitle,
                initialScene);
        AgentSessionDO session = AgentSessionDO.builder()
                .userId(currentUserId())
                .sceneType(initialScene)
                .targetArticleId(request == null ? null : request.getTargetArticleId())
                .targetDraftId(request == null ? null : request.getTargetDraftId())
                .title(sessionTitle)
                .status(AgentSessionStatus.ACTIVE)
                .notebookMode(request != null && request.getTargetDraftId() != null ? NotebookMode.WRITING : NotebookMode.CHAT)
                .planVersion(0)
                .notebookSummary(JsonUtil.toJsonString(notebook))
                .model(anthropicProperties.activeModel().getChat())
                .promptVersion("v1")
                .build();
        agentSessionMapper.insert(session);
        if (cacheNotebook) notebookSummaryStore.cacheNotebook(session.getId(), notebook);
        return AgentSessionCreateResponse.builder()
                .sessionId(session.getId())
                .build();
    }

    @Override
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
            requireOwnedSession(existing.sessionId());
            return AgentSessionCreateResponse.builder().sessionId(existing.sessionId()).build();
        }

        var anchor = agentMessageMapper.selectById(request.anchorMessageId());
        if (anchor == null || !Objects.equals(anchor.getSessionId(), source.getId())
                || anchor.getArchivedBy() != null || anchor.getRole() != AgentMessageRole.ASSISTANT || !isBranchText(anchor)) {
            throw new IllegalArgumentException("请选择已完成的助手回答");
        }
        var prefix = agentMessageMapper.selectList(Wrappers.<AgentMessageDO>lambdaQuery()
                .eq(AgentMessageDO::getSessionId, source.getId())
                .le(AgentMessageDO::getId, anchor.getId())
                .isNull(AgentMessageDO::getArchivedBy)
                .in(AgentMessageDO::getRole, AgentMessageRole.USER, AgentMessageRole.ASSISTANT)
                .orderByAsc(AgentMessageDO::getId));
        var creation = new CreateAgentSessionRequest();
        String title = Objects.toString(source.getTitle(), "创作会话");
        creation.setTitle("分支 · " + title.substring(0, Math.min(title.length(), 120)));
        var branch = createSession(creation, false);
        // 复制可读文本。表单、审批、内部工具回执和私有摘要不进入新会话。
        for (var entry : prefix) {
            if (!isBranchText(entry)) continue;
            agentMessageMapper.insert(AgentMessageDO.builder().sessionId(branch.getSessionId())
                    .role(entry.getRole()).messageType(AgentMessageTypeConstants.TEXT).content(entry.getContent())
                    .createTime(entry.getCreateTime()).build());
        }
        agentSessionMapper.insertBranch(branch.getSessionId(), source.getId(), anchor.getId(), userId, request.requestId());
        return branch;
    }

    private boolean isBranchText(AgentMessageDO message) {
        var publicMessage = PublicChatMessages.toResponse(message);
        return AgentMessageTypeConstants.TEXT.equals(publicMessage.getMessageType())
                && StringUtils.hasText(message.getContent())
                && (!(publicMessage.getPayload() instanceof JsonNode payload) || !payload.has("interactionResponse"));
    }

    @Override
    public AgentSessionDetailResponse getSessionDetail(Integer sessionId) {
        AgentSessionDO session = requireOwnedSession(sessionId);
        NotebookSummary notebook = notebookSummaryStore.getNotebook(sessionId);
        AgentSessionListItemResponse sessionInfo = toSessionListItem(session);
        if (notebook.getCurrentScene() != null) {
            sessionInfo.setSceneType(notebook.getCurrentScene());
        }
        var messages = agentMessageMapper.selectList(Wrappers.<AgentMessageDO>lambdaQuery()
                .eq(AgentMessageDO::getSessionId, sessionId)
                .isNull(AgentMessageDO::getArchivedBy)
                .in(AgentMessageDO::getRole, AgentMessageRole.USER, AgentMessageRole.ASSISTANT)
                .orderByAsc(AgentMessageDO::getId)).stream()
                .filter(PublicChatMessages::isPublic)
                .map(PublicChatMessages::toResponse)
                .toList();
        AgentSessionDetailResponse.Draft draft = null;
        if (session.getTargetDraftId() != null) {
            CommonResult<DraftDetailDTO> draftResult = articleClient.getDraftDetail(session.getTargetDraftId());
            DraftDetailDTO data = draftResult != null && draftResult.isSuccess() ? draftResult.getData() : null;
            if (data != null && Objects.equals(session.getUserId(), data.getUserId())) {
                draft = new AgentSessionDetailResponse.Draft(data.getDraftId(), data.getArticleId(),
                        data.getTitle(), data.getSummary(), data.getContent(), data.getCurrentVersionNo());
            }
        }
        var source = agentSessionMapper.findBranchSource(sessionId);
        return AgentSessionDetailResponse.builder()
                .branchSource(source == null ? null : new AgentSessionDetailResponse.BranchSource(
                        source.sourceSessionId(), source.anchorMessageId()))
                .session(sessionInfo)
                .messages(messages)
                .draft(draft)
                .writingNotebook(writingPlans.snapshot(session))
                .build();
    }

    @Override
    public AgentSessionPageResponse getSessionPage(Integer pageNo, Integer pageSize, String keyword) {
        int normalizedPageNo = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int normalizedPageSize = pageSize == null || pageSize < 1 ? 12 : Math.min(pageSize, 50);
        String normalizedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;

        Page<AgentSessionDO> page = agentSessionMapper.selectPage(
                new Page<>(normalizedPageNo, normalizedPageSize),
                Wrappers.<AgentSessionDO>lambdaQuery()
                        .eq(AgentSessionDO::getUserId, currentUserId())
                        .ne(AgentSessionDO::getStatus, AgentSessionStatus.DELETED)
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

    @Override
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

    private Integer currentUserId() {
        String userId = UserContext.getUserId();
        return (userId == null || userId.isBlank()) ? 0 : Integer.parseInt(userId);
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
                .targetDraftId(session.getTargetDraftId())
                .createTime(session.getCreateTime())
                .updateTime(session.getUpdateTime())
                .build();
    }
}
