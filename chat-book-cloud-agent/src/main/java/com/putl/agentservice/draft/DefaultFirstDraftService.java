package com.putl.agentservice.draft;

import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchPayloads;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import java.util.concurrent.RejectedExecutionException;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.vo.WritingPlan;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.context.UserContext;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.dto.GenerateDraftRequest.GenerationMode;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.ArticleDraftResult;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.CreateDraftRequest;
import com.putl.articleservice.api.dto.CreateDraftResponse;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Slf4j
@Service
public class DefaultFirstDraftService implements FirstDraftService {

    // 文章服务用来源会话和版本去重。工具首稿使用固定的 0，重试不会因计划文档改变而创建副本。
    private static final int TOOL_DRAFT_SOURCE_VERSION = 0;

    private final WritingPlanService writingPlans;
    private final ToolExecutor tools;
    private final WritingAgentRuntime runtime;
    private final ArticleClient articleClient;
    private final NotebookSummaryStore notebookSummaryStore;
    private final MessagePublisher messagePublisher;
    private final DraftGenerationRegistry activeDraftGenerationRegistry;
    private final SectionalFirstDraft sectionalFirstDraft;
    private final Executor agentChatStreamExecutor;
    private final DistributedRunCancellation cancellations;

    public DefaultFirstDraftService(WritingPlanService writingPlans,
                                      WritingAgentRuntime runtime,
                                      ArticleClient articleClient,
                                      NotebookSummaryStore notebookSummaryStore,
                                      MessagePublisher messagePublisher,
                                      DraftGenerationRegistry activeDraftGenerationRegistry,
                                      SectionalFirstDraft sectionalFirstDraft,
                                      ToolExecutor tools,
                                      @Qualifier("agentChatStreamExecutor") Executor agentChatStreamExecutor,
                                      DistributedRunCancellation cancellations) {
        this.writingPlans = writingPlans;
        this.tools = tools;
        this.runtime = runtime;
        this.articleClient = articleClient;
        this.notebookSummaryStore = notebookSummaryStore;
        this.messagePublisher = messagePublisher;
        this.activeDraftGenerationRegistry = activeDraftGenerationRegistry;
        this.sectionalFirstDraft = sectionalFirstDraft;
        this.agentChatStreamExecutor = agentChatStreamExecutor;
        this.cancellations = cancellations;
    }

    @Override
    public DraftGenerateResponse generateDraft(GenerateDraftRequest request) {
        return doGenerateDraft(UserContext.getUserId(), request, null, StreamingControl.noop(), null, null, null);
    }

    @Override
    public DraftGenerateResponse generateChapterDraft(GenerateDraftRequest request, WritingPlan chapterMaterial) {
        return doGenerateDraft(UserContext.getUserId(), request, Objects.requireNonNull(chapterMaterial),
                StreamingControl.noop(), null, null, null);
    }

    @Override
    public void generateDraftByWebSocket(String userId, GenerateDraftRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        DraftGenerationRegistry.DraftGenerationHandle handle = request != null && request.getApprovalId() != null
                ? activeDraftGenerationRegistry.registerIfIdle(userId, sessionId, requestId)
                : activeDraftGenerationRegistry.register(userId, sessionId, requestId);
        if (handle == null) {
            if (requestId != null) {
                send(userId, AgentStreamEventConstants.ARTIFACT_FAILED, ModelDispatchPayloads.correlate(
                        payload(sessionId, "message", "本次会话已有首稿任务正在处理"), requestId));
            }
            return;
        }
        handle.observeDispatch(status -> sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_STATUS,
                ModelDispatchPayloads.status(sessionId, status)));
        try {
            agentChatStreamExecutor.execute(() -> doGenerateDraftByWebSocket(handle, request));
        } catch (RejectedExecutionException ex) {
            var failure = new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_FULL);
            try {
                sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_FAILED,
                        payload(sessionId, "message", failure.getMessage(), "code", failure.code().name()));
            } finally {
                activeDraftGenerationRegistry.complete(handle);
            }
        } catch (RuntimeException ex) {
            activeDraftGenerationRegistry.complete(handle);
            throw ex;
        }
    }

    @Override
    public void cancelDraftGenerationByWebSocket(String userId, GenerateDraftRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        boolean delivered = true;
        try {
            cancellations.stop(DistributedRunCancellation.Kind.DRAFT, userId, sessionId, requestId);
        } catch (ModelDispatchException ex) {
            delivered = false;
        }
        DraftGenerationRegistry.DraftGenerationHandle handle = activeDraftGenerationRegistry.cancel(
                userId,
                sessionId,
                requestId,
                "User requested stop");
        log.info("Agent draft generation stop requested. sessionId={}, userId={}, activeTaskFound={}",
                sessionId, userId, handle != null);
        if (delivered || handle != null) sendStopped(userId, sessionId, requestId);
        else send(userId, AgentStreamEventConstants.ARTIFACT_STOP_FAILED, ModelDispatchPayloads.correlate(
                payload(sessionId, "message", "暂时无法确认停止生成，请重试"), requestId));
    }

    private void doGenerateDraftByWebSocket(DraftGenerationRegistry.DraftGenerationHandle handle,
                                            GenerateDraftRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        Thread executionThread = Thread.currentThread();
        try (var registration = handle.subscribeCancellation(executionThread::interrupt);
             var watch = cancellations.watch(DistributedRunCancellation.Kind.DRAFT, handle)) {
            handle.throwIfCancelled();
            log.info("Starting agent draft generation. sessionId={}, userId={}", sessionId, handle.getUserId());
            sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_STARTED, payload(sessionId, "statusText", "正在准备写作素材..."));
            sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_STATUS, payload(sessionId, "statusText", "正在生成首稿内容..."));
            DraftGenerateResponse response = doGenerateDraft(
                    handle.getUserId(),
                    request,
                    null,
                    handle,
                    chunk -> {
                        handle.throwIfCancelled();
                        sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_DELTA, payload(sessionId, "chunk", chunk));
                    },
                    progress -> {
                        var section = progress.section();
                        sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_STATUS, payload(sessionId,
                                "sectionId", section.id(), "sectionPosition", section.position(), "sectionTotal", section.total(),
                                "sectionReused", progress.reused(),
                                "statusText", (progress.reused() ? "正在恢复第 " : "正在生成第 ")
                                        + section.position() + "/" + section.total() + " 节…"));
                    },
                    () -> {
                        handle.throwIfCancelled();
                        sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_STATUS, payload(sessionId, "statusText", "正在保存草稿..."));
                    });
            tools.updateDraftActivity(handle.getUserId(), request, "completed", response.getTitle());
            handle.throwIfCancelled();
            sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_COMPLETED, payload(sessionId,
                    "finalArtifact", finalArtifactPayload(response),
                    "planVersion", response.getPlanVersion(),
                    "currentScene", response.getCurrentScene(),
                    "nextScene", response.getNextScene(),
                    "assistantAction", response.getAssistantAction(),
                    "draftReadiness", response.getDraftReadiness()));
            log.info("Completed agent draft generation. sessionId={}, userId={}, draftId={}, versionNo={}",
                    sessionId, handle.getUserId(), response.getDraftId(), response.getVersionNo());
        } catch (StreamingCancelledException ex) {
            Thread.interrupted(); // 取消生成后仍需保存工具的停止状态。
            tools.updateDraftActivity(handle.getUserId(), request, "stopped", null);
            log.info("Agent draft generation cancelled. sessionId={}, userId={}, reason={}",
                    sessionId, handle.getUserId(), defaultText(handle.getCancelReason(), "cancelled"));
            if (handle.getRequestId() != null && activeDraftGenerationRegistry.isCurrent(handle)) {
                sendStopped(handle.getUserId(), sessionId, handle.getRequestId());
            }
        } catch (Exception ex) {
            if (handle.isCancelled()) {
                Thread.interrupted();
                tools.updateDraftActivity(handle.getUserId(), request, "stopped", null);
                log.info("Agent draft generation finished after cancellation. sessionId={}, userId={}, reason={}",
                        sessionId, handle.getUserId(), defaultText(handle.getCancelReason(), ex.getMessage()));
                return;
            }
            tools.updateDraftActivity(handle.getUserId(), request, "failed", "生成草稿失败");
            log.error("Agent draft generation failed. sessionId={}, userId={}, reason={}",
                    sessionId, handle.getUserId(), ex.getMessage(), ex);
            var failure = payload(sessionId, "message", defaultText(ex.getMessage(), "生成草稿失败，请稍后重试"));
            ModelDispatchPayloads.describeFailure(failure, ex);
            if (ex instanceof SectionalFirstDraft.QualityFailure quality) {
                failure.put("sectionId", quality.sectionId);
                failure.put("sectionIssues", quality.issues);
            }
            sendIfActive(handle, AgentStreamEventConstants.ARTIFACT_FAILED, failure);
        } finally {
            activeDraftGenerationRegistry.complete(handle);
            Thread.interrupted();
        }
    }

    private DraftGenerateResponse doGenerateDraft(String userId, GenerateDraftRequest request,
                                                  WritingPlan chapterMaterial,
                                                  StreamingControl streamingControl,
                                                  Consumer<String> chunkConsumer,
                                                  Consumer<SectionalFirstDraft.SectionProgress> onSection,
                                                  Runnable beforePersistHook) {
        StreamingControl safeStreamingControl = streamingControl == null ? StreamingControl.noop() : streamingControl;
        safeStreamingControl.throwIfCancelled();
        AgentSessionDO session = writingPlans.requireOwnedSession(request == null ? null : request.getSessionId(), userId);
        boolean toolRun = request.getApprovalId() != null;
        var approved = toolRun ? tools.approvedDraftMaterial(userId, request) : null;
        if (toolRun && streamingControl instanceof DraftGenerationRegistry.DraftGenerationHandle) {
            tools.updateDraftActivity(userId, request, "running", null);
        }
        Integer planVersion = toolRun ? documentVersion(approved.sourcePlanVersion()) : request.getPlanVersion();
        WritingPlan plan = toolRun ? approved.plan() : chapterMaterial;
        if (plan == null) plan = writingPlans.requireConfirmedPlan(session, planVersion);
        if (session.getTargetDraftId() != null) {
            return existingDraft(session.getId(), session.getTargetDraftId(), planVersion);
        }
        boolean sectional = request.getGenerationMode() == GenerationMode.SECTIONAL;
        var selection = request.getModelSelection();
        AiInvocationResult<ArticleDraftResult> result;
        if (sectional) {
            result = selection == null
                    ? sectionalFirstDraft.generate(session.getId(), planVersion, plan, safeStreamingControl, onSection, chunkConsumer)
                    : sectionalFirstDraft.generate(session.getId(), planVersion, plan, selection, safeStreamingControl, onSection, chunkConsumer);
        } else {
            result = selection == null ? runtime.generateDraft(plan, chunkConsumer, safeStreamingControl)
                    : runtime.generateDraft(plan, selection, chunkConsumer, safeStreamingControl);
        }
        safeStreamingControl.throwIfCancelled();
        ArticleDraftResult draftResult = requireDraftResult(result, request.getSessionId());

        if (beforePersistHook != null) {
            safeStreamingControl.throwIfCancelled();
            beforePersistHook.run();
        }

        safeStreamingControl.throwIfCancelled();
        Supplier<CreateDraftResponse> create = () -> {
            safeStreamingControl.throwIfCancelled();
            // 回调在会话行锁内执行。生成期间如果计划已更新，就丢弃本次成文而不绑定错误版本。
            if (toolRun) {
                tools.requireCurrentDraftPlan(userId, session.getId(), approved.sourcePlanVersion());
            }
            return createDraft(session, planVersion, draftResult, sectional);
        };
        WritingPlanService.DraftCommit committed = toolRun || chapterMaterial != null
                ? writingPlans.commitToolFirstDraft(session.getId(), userId, create)
                : writingPlans.commitFirstDraft(session.getId(), userId, planVersion, create);
        if (committed.created() == null || committed.created().isReused()) {
            return existingDraft(session.getId(), committed.draftId(), planVersion);
        }
        SceneDecision sceneDecision = updateNotebookAfterDraftGeneration(session.getId());
        return DraftGenerateResponse.builder()
                .draftId(committed.draftId())
                .articleId(committed.created().getArticleId())
                .versionNo(committed.created().getVersionNo())
                .planVersion(planVersion)
                .title(draftResult.getTitle())
                .summary(draftResult.getSummary())
                .content(draftResult.getContent())
                .currentScene(sceneDecision.getCurrentScene())
                .nextScene(sceneDecision.getNextScene())
                .assistantAction(sceneDecision.getAssistantAction())
                .draftReadiness(sceneDecision.getDraftReadiness())
                .build();
    }

    private DraftGenerateResponse existingDraft(Integer sessionId, Integer draftId, Integer planVersion) {
        CommonResult<DraftDetailDTO> result = articleClient.getDraftDetail(draftId);
        if (result == null || !result.isSuccess() || result.getData() == null) {
            throw new IllegalStateException("无法读取已生成的草稿，请稍后重试");
        }
        DraftDetailDTO draft = result.getData();
        Integer sourceVersion = draft.getSourcePlanVersion();
        SceneDecision scene = runtime.draftSaved(notebookSummaryStore.getNotebook(sessionId));
        return DraftGenerateResponse.builder()
                .draftId(draftId)
                .articleId(draft.getArticleId())
                .versionNo(draft.getCurrentVersionNo())
                .planVersion(sourceVersion == null ? planVersion : documentVersion(sourceVersion))
                .title(draft.getTitle())
                .summary(draft.getSummary())
                .content(draft.getContent())
                .currentScene(scene.getCurrentScene())
                .nextScene(scene.getNextScene())
                .assistantAction(scene.getAssistantAction())
                .draftReadiness(scene.getDraftReadiness())
                .build();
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
            throw new IllegalStateException(defaultText(createDraftResult.getMsg(), "文章草稿保存失败"));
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
                defaultText(result.getModel(), "unknown"),
                Objects.requireNonNullElse(result.getTokenInput(), 0),
                Objects.requireNonNullElse(result.getTokenOutput(), 0),
                Objects.requireNonNullElse(result.getLatencyMs(), 0));
        return draftResult;
    }

    private SceneDecision updateNotebookAfterDraftGeneration(Integer sessionId) {
        try {
            NotebookSummary currentNotebook = notebookSummaryStore.getNotebook(sessionId);
            SceneDecision sceneDecision = runtime.draftSaved(currentNotebook);
            NotebookSummary updatedNotebook = runtime.updateNotebook(currentNotebook, sceneDecision, true);
            notebookSummaryStore.saveNotebook(sessionId, updatedNotebook);
            return runtime.completeTurn(sceneDecision, updatedNotebook, true);
        } catch (Exception ex) {
            log.warn("Failed to update notebook after draft generation. sessionId={}, reason={}", sessionId, ex.getMessage(), ex);
            return runtime.draftSaved(NotebookSummary.builder().build());
        }
    }

    private void send(String userId, String type, Map<String, Object> payload) {
        if (!StringUtils.hasText(userId)) {
            log.warn("Skipping WebSocket send because userId is blank. type={}, payload={}", type, payload);
            return;
        }
        messagePublisher.sendToUser(userId, WebSocketResult.of(type, payload));
    }

    private void sendStopped(String userId, Integer sessionId, String requestId) {
        send(userId, AgentStreamEventConstants.ARTIFACT_STOPPED, ModelDispatchPayloads.correlate(
                payload(sessionId, "statusText", "已停止生成，你可以直接接管正文"), requestId));
    }

    private void sendIfActive(DraftGenerationRegistry.DraftGenerationHandle handle,
                              String type,
                              Map<String, Object> payload) {
        if (handle == null || handle.isCancelled() || !activeDraftGenerationRegistry.isCurrent(handle)) {
            return;
        }
            send(handle.getUserId(), type, ModelDispatchPayloads.correlate(payload, handle.getRequestId()));
    }

    private Map<String, Object> payload(Integer sessionId, Object... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("payload keyValues length must be even");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        for (int i = 0; i < keyValues.length; i += 2) {
            payload.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return payload;
    }

    private String defaultText(String value, String fallback) {
        if (StringUtils.hasText(value)) {
            return value;
        }
        return fallback;
    }

    private Map<String, Object> finalArtifactPayload(DraftGenerateResponse response) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draftId", response == null ? null : response.getDraftId());
        payload.put("articleId", response == null ? null : response.getArticleId());
        payload.put("versionNo", response == null ? null : response.getVersionNo());
        payload.put("title", response == null ? "" : defaultText(response.getTitle(), ""));
        payload.put("summary", response == null ? "" : defaultText(response.getSummary(), ""));
        payload.put("content", response == null ? "" : defaultText(response.getContent(), ""));
        return payload;
    }
}
