package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest.GenerationMode;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.agentservice.notebook.ChatSceneRouter;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class FirstDraftService {
    private static final int TOOL_DRAFT_SOURCE_VERSION = 0;

    private final WritingPlanService writingPlans;
    private final FirstDraftAuthorization authorization;
    private final ArticleClient articleClient;
    private final NotebookSummaryStore notebookSummaryStore;
    private final ChatSceneRouter scenes;
    private final ManuscriptWriter writer;
    private final SectionalFirstDraft sections;

    public record Events(Consumer<String> chunk, Consumer<SectionalFirstDraft.SectionProgress> section,
                         Runnable saving) {}

    private record Material(WritingPlan plan, Integer version, boolean confirmed, Integer approvedVersion) {}

    public DraftGenerateResponse generateDraft(GenerateDraftRequest request) {
        return generate(UserContext.getUserId(), request, null, StreamingControl.noop(), null);
    }

    public DraftGenerateResponse generateChapterDraft(GenerateDraftRequest request, WritingPlan chapter) {
        return generate(UserContext.getUserId(), request, Objects.requireNonNull(chapter), StreamingControl.noop(), null);
    }

    public DraftGenerateResponse stream(String user, GenerateDraftRequest request, StreamingControl control, Events events) {
        return generate(user, request, null, control, events);
    }

    private DraftGenerateResponse generate(String user, GenerateDraftRequest request, WritingPlan chapter,
                                            StreamingControl control, Events events) {
        control.throwIfCancelled();
        var session = writingPlans.requireOwnedSession(request == null ? null : request.getSessionId(), user);
        var material = material(user, request, session, chapter);
        return generate(user, session, request, material, control, events);
    }

    /** 只接受执行前已授权的服务端命令。外部生成接口仍要求原有的首稿凭据。 */
    public DraftGenerateResponse generateDirect(String user, int sessionId, WritingPlan plan, int sourceVersion,
                                                AgentModelSelection selection, StreamingControl control) {
        control.throwIfCancelled();
        var session = writingPlans.requireOwnedSession(sessionId, user);
        var request = new GenerateDraftRequest();
        request.setSessionId(sessionId);
        request.setModelSelection(selection);
        var material = new Material(plan, documentVersion(sourceVersion), false, sourceVersion);
        return generate(user, session, request, material, control, null);
    }

    private DraftGenerateResponse generate(String user, AgentSessionDO session, GenerateDraftRequest request,
                                            Material material, StreamingControl control, Events events) {
        if (material.approvedVersion() != null && events != null) {
            authorization.updateDraftActivity(user, request, "running", null);
        }
        int id = session.getId();
        if (session.getTargetDraftId() != null) return existingDraft(session, material);
        if (session.getTargetArticleId() != null) {
            throw new IllegalArgumentException("当前会话已有文章，请在新会话中生成首稿");
        }

        boolean sectional = request.getGenerationMode() == GenerationMode.SECTIONAL;
        var chunks = events == null ? null : events.chunk();
        var selection = request.getModelSelection();
        var result = sectional
                ? sections.generate(id, material.version(), material.plan(), selection, control,
                        events == null ? null : events.section(), chunks)
                : writer.write(material.plan(), selection, chunks, control);
        control.throwIfCancelled();
        var draft = requireDraftResult(result, id);
        if (events != null) events.saving().run();
        control.throwIfCancelled();
        Supplier<CreateDraftResponse> create = () -> {
            control.throwIfCancelled();
            // 计划版本必须在提交会话的行锁内复核。
            if (material.approvedVersion() != null) {
                authorization.requireCurrentDraftPlan(user, id, material.approvedVersion());
            }
            return createDraft(session, material.version(), draft, sectional);
        };
        var committed = material.confirmed()
                ? writingPlans.commitFirstDraft(id, user, material.version(), create)
                : writingPlans.commitToolFirstDraft(id, user, create);
        var created = committed.created();
        if (created == null || created.isReused()) {
            // 并发生成或幂等重试时，以提交后的会话归属复核，不能沿用生成前的空快照。
            var current = writingPlans.requireOwnedSession(id, user);
            if (!Objects.equals(committed.draftId(), current.getTargetDraftId())) {
                throw new IllegalStateException("会话关联稿件已变化，请重新读取");
            }
            return existingDraft(current, material);
        }
        var scene = updateNotebookAfterDraftGeneration(id);
        return DraftGenerateResponse.builder().draftId(committed.draftId()).articleId(created.getArticleId())
                .versionNo(created.getVersionNo()).planVersion(material.version()).title(draft.getTitle())
                .summary(draft.getSummary()).content(draft.getContent()).currentScene(scene.getCurrentScene())
                .nextScene(scene.getNextScene()).assistantAction(scene.getAssistantAction())
                .draftReadiness(scene.getDraftReadiness()).build();
    }

    private Material material(String user, GenerateDraftRequest request, AgentSessionDO session, WritingPlan chapter) {
        if (request.getApprovalId() != null) {
            var approved = authorization.approvedDraftMaterial(user, request);
            return new Material(approved.plan(), documentVersion(approved.sourcePlanVersion()), false, approved.sourcePlanVersion());
        }
        var version = request.getPlanVersion();
        if (chapter != null) return new Material(chapter, version, false, null);
        return new Material(writingPlans.requireConfirmedPlan(session, version), version, true, null);
    }

    private DraftGenerateResponse existingDraft(AgentSessionDO session, Material material) {
        Integer draftId = session.getTargetDraftId();
        CommonResult<DraftDetailDTO> result = articleClient.getDraftDetail(draftId);
        if (result == null || !result.isSuccess() || !DraftDetailRead.readable(session, result.getData())) {
            throw new IllegalStateException("无法读取已生成的草稿，请稍后重试");
        }
        DraftDetailDTO draft = result.getData();
        if (material.approvedVersion() != null) {
            requireApprovedSource(draft, session.getId(), material.approvedVersion());
        }
        Integer sourceVersion = draft.getSourcePlanVersion();
        SceneDecision scene = scenes.draftGeneratedDecision(notebookSummaryStore.getNotebook(session.getId()));
        return DraftGenerateResponse.builder()
                .draftId(draftId)
                .articleId(draft.getArticleId())
                .versionNo(draft.getCurrentVersionNo())
                .planVersion(sourceVersion == null ? material.version() : documentVersion(sourceVersion))
                .title(draft.getTitle())
                .summary(draft.getSummary())
                .content(draft.getContent())
                .currentScene(scene.getCurrentScene())
                .nextScene(scene.getNextScene())
                .assistantAction(scene.getAssistantAction())
                .draftReadiness(scene.getDraftReadiness())
                .build();
    }

    /** 首稿审批重放必须命中创建时的来源会话和计划版本。直接使用对话素材时版本为 0，手工稿为 null。 */
    public static void requireApprovedSource(DraftDetailDTO draft, int sessionId, int sourcePlanVersion) {
        if (!Objects.equals(draft.getSourceSessionId(), sessionId)
                || !Objects.equals(draft.getSourcePlanVersion(), sourcePlanVersion)) {
            throw new IllegalArgumentException("当前文章并非本次审批生成的首稿");
        }
    }

    private static Integer documentVersion(int sourceVersion) {
        return sourceVersion > 0 ? sourceVersion : null;
    }

    private CreateDraftResponse createDraft(AgentSessionDO session, Integer planVersion, ArticleDraftResult result,
                                           boolean sectional) {
        CreateDraftRequest createDraftRequest = new CreateDraftRequest();
        createDraftRequest.setUserId(session.getUserId());
        createDraftRequest.setSourceSessionId(session.getId());
        createDraftRequest.setSourcePlanVersion(planVersion == null ? TOOL_DRAFT_SOURCE_VERSION : planVersion);
        createDraftRequest.setTitle(result.getTitle());
        createDraftRequest.setSummary(result.getSummary());
        createDraftRequest.setContent(result.getContent());
        createDraftRequest.setSourceType("CREATE");
        createDraftRequest.setInstruction(planVersion == null ? "通过创作工具生成首稿"
                : "根据已确认的计划书 v" + planVersion + (sectional ? " 按节生成首稿" : " 生成首稿"));

        CommonResult<CreateDraftResponse> createDraftResult = articleClient.createDraft(createDraftRequest);
        if (createDraftResult == null) {
            throw new IllegalStateException("文章草稿服务未返回结果");
        }
        if (!createDraftResult.isSuccess() || createDraftResult.getData() == null) {
            throw new IllegalStateException(fallback(createDraftResult.getMsg(), "文章草稿保存失败"));
        }
        CreateDraftResponse response = createDraftResult.getData();
        if (response.getDraftId() == null || response.getVersionNo() == null) {
            throw new IllegalStateException("文章草稿服务返回了不完整的保存结果");
        }
        return response;
    }

    private ArticleDraftResult requireDraftResult(AiInvocationResult<ArticleDraftResult> result, Integer sessionId) {
        if (result == null || result.getData() == null) {
            throw new IllegalStateException("AI 未返回可用的草稿内容");
        }
        ArticleDraftResult draftResult = result.getData();
        if (!StringUtils.hasText(draftResult.getTitle())
                && !StringUtils.hasText(draftResult.getSummary())
                && !StringUtils.hasText(draftResult.getContent())) {
            throw new IllegalStateException("AI 返回的草稿内容为空");
        }
        log.info("AI draft generated. sessionId={}, model={}, tokenInput={}, tokenOutput={}, latencyMs={}",
                sessionId,
                fallback(result.getModel(), "unknown"),
                Objects.requireNonNullElse(result.getTokenInput(), 0),
                Objects.requireNonNullElse(result.getTokenOutput(), 0),
                Objects.requireNonNullElse(result.getLatencyMs(), 0));
        return draftResult;
    }

    private SceneDecision updateNotebookAfterDraftGeneration(Integer sessionId) {
        try {
            NotebookSummary currentNotebook = notebookSummaryStore.getNotebook(sessionId);
            SceneDecision sceneDecision = scenes.draftGeneratedDecision(currentNotebook);
            NotebookSummary updatedNotebook = scenes.applyDecision(currentNotebook, sceneDecision, true);
            notebookSummaryStore.saveNotebook(sessionId, updatedNotebook);
            return scenes.finalizeDecision(sceneDecision, updatedNotebook, true);
        } catch (Exception ex) {
            log.warn("Failed to update notebook after draft generation. sessionId={}, reason={}", sessionId, ex.getMessage(), ex);
            return scenes.draftGeneratedDecision(NotebookSummary.builder().build());
        }
    }

    private static String fallback(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }
}
