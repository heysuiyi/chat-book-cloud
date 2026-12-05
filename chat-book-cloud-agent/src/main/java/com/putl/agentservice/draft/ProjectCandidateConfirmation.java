package com.putl.agentservice.draft;

import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftVersionRequest;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

@Service
public class ProjectCandidateConfirmation {

    private static final String PREFIX = "chatbook:project-candidate:v1:";
    private static final Duration TTL = Duration.ofMinutes(30);

    private final ProjectArticleCandidate candidates;
    private final WritingPlanService plans;
    private final ArticleClient articles;
    private final StringRedisTemplate redis;

    public ProjectCandidateConfirmation(ProjectArticleCandidate candidates, WritingPlanService plans,
                                        ArticleClient articles, StringRedisTemplate redis) {
        this.candidates = candidates;
        this.plans = plans;
        this.articles = articles;
        this.redis = redis;
    }

    public Preparation prepare(PrepareRequest request) {
        String userId = UserContext.getUserId();
        if (request.baseVersionNo() == null || request.baseVersionNo() <= 0 || request.project() == null) {
            throw new IllegalArgumentException("请选择当前草稿版本及项目资料");
        }
        requireBaseDraft(request, userId);
        var preview = candidates.preview(request.project());
        requireBaseDraft(request, userId);
        if (preview.candidate() == null) {
            return new Preparation(null, preview);
        }
        String confirmationId = UUID.randomUUID().toString();
        var pending = new Pending(request.sessionId(), request.draftId(), request.baseVersionNo(),
                preview.candidate(), preview.review().evidenceFingerprint());
        redis.opsForValue().set(key(userId, confirmationId), JsonUtil.toJsonString(pending), TTL);
        return new Preparation(confirmationId, preview);
    }

    public Confirmation confirm(ConfirmRequest request) {
        String userId = UserContext.getUserId();
        String confirmationId;
        try {
            confirmationId = UUID.fromString(Objects.toString(request.confirmationId(), "")).toString();
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("确认凭据无效");
        }
        String saved = redis.opsForValue().get(key(userId, confirmationId));
        var pending = saved == null ? null : JsonUtil.parseObject(saved, Pending.class);
        if (pending == null || !Objects.equals(request.sessionId(), pending.sessionId())) {
            throw new IllegalArgumentException("确认凭据不存在、已过期或不属于当前会话");
        }
        DraftDetailDTO draft = requireSessionDraft(pending.sessionId(), pending.draftId(), userId);
        var write = new CreateDraftVersionRequest();
        write.setDraftId(pending.draftId());
        write.setBaseVersionNo(pending.baseVersionNo());
        write.setConfirmationId(confirmationId);
        write.setUserId(draft.getUserId());
        write.setSourceType("PROJECT");
        write.setInstruction("项目证据 SHA-256 " + pending.evidenceFingerprint());
        write.setTitle(pending.candidate().getTitle());
        write.setSummary(pending.candidate().getSummary());
        write.setContent(pending.candidate().getContent());
        // 检查基准和重放确认必须由 Article 在一次事务中完成。
        var result = articles.createDraftVersion(write);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            throw new IllegalStateException(result == null ? "无法保存项目候选" : result.getMsg());
        }
        return new Confirmation(pending.draftId(), pending.baseVersionNo(), result.getData().getVersionNo());
    }

    private void requireBaseDraft(PrepareRequest request, String userId) {
        DraftDetailDTO draft = requireSessionDraft(request.sessionId(), request.draftId(), userId);
        if (!request.baseVersionNo().equals(draft.getCurrentVersionNo())) {
            throw new IllegalArgumentException("草稿基准版本已变化，请重新生成候选");
        }
    }

    private DraftDetailDTO requireSessionDraft(Integer sessionId, Integer draftId, String userId) {
        var session = plans.requireOwnedSession(sessionId, userId);
        if (plans.snapshot(session).mode() != NotebookMode.WRITING
                || draftId == null || !draftId.equals(session.getTargetDraftId())) {
            throw new IllegalArgumentException("草稿不属于当前写作会话");
        }
        var result = articles.getDraftDetail(draftId);
        var draft = result == null || !result.isSuccess() ? null : result.getData();
        if (draft == null || !draftId.equals(draft.getDraftId()) || !Objects.equals(session.getUserId(), draft.getUserId())) {
            throw new IllegalArgumentException("草稿不存在或无权限访问");
        }
        return draft;
    }

    private static String key(String userId, String confirmationId) {
        if (userId == null) {
            throw new IllegalArgumentException("请登录后确认候选");
        }
        return PREFIX + userId + ":" + confirmationId;
    }

    public record PrepareRequest(Integer sessionId, Integer draftId, Integer baseVersionNo,
                                 ProjectArticleCandidate.Request project) {
    }

    public record ConfirmRequest(Integer sessionId, String confirmationId) {
    }

    public record Preparation(String confirmationId, ProjectArticleCandidate.Result preview) {
    }

    public record Confirmation(Integer draftId, Integer baseVersionNo, Integer candidateVersionNo) {
    }

    private record Pending(Integer sessionId, Integer draftId, Integer baseVersionNo,
                           ArticleDraftResult candidate, String evidenceFingerprint) {
    }
}
