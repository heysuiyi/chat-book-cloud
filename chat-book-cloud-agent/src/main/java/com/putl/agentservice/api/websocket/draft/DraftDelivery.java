package com.putl.agentservice.api.websocket.draft;

import com.putl.agentservice.api.ActiveStreams;
import com.putl.agentservice.api.ActiveStreams.Handle;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchPayloads;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.draft.FirstDraftAuthorization;
import com.putl.agentservice.draft.FirstDraftService;
import com.putl.agentservice.draft.SectionalFirstDraft;
import com.putl.agentservice.model.dto.GenerateDraftRequest;
import com.putl.agentservice.model.vo.DraftGenerateResponse;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.putl.agentservice.client.engine.stream.DistributedRunCancellation.Kind.DRAFT;
import static com.putl.agentservice.constants.AgentStreamEventConstants.*;

@Slf4j
@Component
@RequiredArgsConstructor
public class DraftDelivery {
    private final FirstDraftService drafts;
    private final FirstDraftAuthorization tools;
    private final MessagePublisher publisher;
    private final ActiveStreams streams;

    public void generateDraftByWebSocket(String userId, GenerateDraftRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        var handle = streams.draft(userId, sessionId, requestId, request != null && request.getApprovalId() != null);
        if (handle == null) {
            if (requestId != null) {
                send(userId, ARTIFACT_FAILED, ModelDispatchPayloads.correlate(
                        payload(sessionId, "message", "本次会话已有首稿任务正在处理"), requestId));
            }
            return;
        }
        handle.observeDispatch(status -> sendIfActive(handle, ARTIFACT_STATUS,
                ModelDispatchPayloads.status(sessionId, status)));
        streams.submit(handle, () -> generate(handle, request),
                error -> sendIfActive(handle, ARTIFACT_FAILED, failure(sessionId, error)));
    }

    public void cancelDraftGenerationByWebSocket(String userId, GenerateDraftRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        if (streams.stop(DRAFT, userId, sessionId, requestId)) sendStopped(userId, sessionId, requestId);
        else send(userId, ARTIFACT_STOP_FAILED, ModelDispatchPayloads.correlate(
                payload(sessionId, "message", "暂时无法确认停止生成，请重试"), requestId));
    }

    private void generate(Handle handle, GenerateDraftRequest request) {
        var session = handle.getSessionId();
        var user = handle.getUserId();
        try (var interrupt = handle.subscribeCancellation(Thread.currentThread()::interrupt);
             var watch = streams.watch(DRAFT, handle)) {
            handle.throwIfCancelled();
            sendIfActive(handle, ARTIFACT_STARTED, payload(session, "statusText", "正在准备写作素材..."));
            sendIfActive(handle, ARTIFACT_STATUS, payload(session, "statusText", "正在生成首稿内容..."));
            var response = drafts.stream(user, request, handle, events(handle));
            tools.updateDraftActivity(user, request, "completed", response.getTitle());
            handle.throwIfCancelled();
            sendIfActive(handle, ARTIFACT_COMPLETED, completed(session, response));
        } catch (Exception failure) {
            if (handle.isCancelled() || failure instanceof StreamingCancelledException) {
                stopped(handle, request);
            } else {
                tools.updateDraftActivity(user, request, "failed", "生成草稿失败");
                log.error("Draft generation failed. sessionId={}, userId={}", session, user, failure);
                sendIfActive(handle, ARTIFACT_FAILED, failure(session, failure));
            }
        } finally {
            Thread.interrupted();
        }
    }

    private FirstDraftService.Events events(Handle handle) {
        var session = handle.getSessionId();
        return new FirstDraftService.Events(chunk -> {
            handle.throwIfCancelled();
            sendIfActive(handle, ARTIFACT_DELTA, payload(session, "chunk", chunk));
        }, progress -> sendIfActive(handle, ARTIFACT_STATUS, sectionStatus(session, progress)), () -> {
            handle.throwIfCancelled();
            sendIfActive(handle, ARTIFACT_STATUS, payload(session, "statusText", "正在保存草稿..."));
        });
    }

    private static Map<String, Object> sectionStatus(int session, SectionalFirstDraft.SectionProgress progress) {
        var section = progress.section();
        String action = progress.reused() ? "正在恢复" : "正在生成";
        var data = payload(session, "statusText", "%s第 %d/%d 节…".formatted(action, section.position(), section.total()));
        data.put("sectionId", section.id());
        data.put("sectionPosition", section.position());
        data.put("sectionTotal", section.total());
        data.put("sectionReused", progress.reused());
        return data;
    }

    private void stopped(Handle handle, GenerateDraftRequest request) {
        // 清除工作线程的中断标志后，才可以保存停止状态。
        Thread.interrupted();
        tools.updateDraftActivity(handle.getUserId(), request, "stopped", null);
        if (handle.getRequestId() != null && streams.isCurrent(handle)) {
            sendStopped(handle.getUserId(), handle.getSessionId(), handle.getRequestId());
        }
    }

    private static Map<String, Object> failure(Integer session, Exception error) {
        String message = StringUtils.hasText(error.getMessage()) ? error.getMessage() : "生成草稿失败，请稍后重试";
        var data = payload(session, "message", message);
        ModelDispatchPayloads.describeFailure(data, error);
        if (error instanceof SectionalFirstDraft.QualityFailure quality) {
            data.put("sectionId", quality.sectionId());
            data.put("sectionIssues", quality.issues());
        }
        return data;
    }

    private void send(String userId, String type, Map<String, Object> payload) {
        if (!StringUtils.hasText(userId)) {
            log.warn("Skipped draft event without a recipient. type={}", type);
            return;
        }
        publisher.sendToUser(userId, WebSocketResult.of(type, payload));
    }

    private void sendStopped(String userId, Integer sessionId, String requestId) {
        send(userId, ARTIFACT_STOPPED, ModelDispatchPayloads.correlate(
                payload(sessionId, "statusText", "已停止生成，你可以直接接管正文"), requestId));
    }

    private void sendIfActive(Handle handle, String type, Map<String, Object> payload) {
        if (handle.isCancelled() || !streams.isCurrent(handle)) return;
        send(handle.getUserId(), type, ModelDispatchPayloads.correlate(payload, handle.getRequestId()));
    }

    private static Map<String, Object> payload(Integer sessionId, String key, Object value) {
        var data = new LinkedHashMap<String, Object>();
        data.put("sessionId", sessionId);
        data.put(key, value);
        return data;
    }

    private static Map<String, Object> completed(Integer session, DraftGenerateResponse response) {
        var artifact = new LinkedHashMap<String, Object>();
        artifact.put("draftId", response.getDraftId());
        artifact.put("articleId", response.getArticleId());
        artifact.put("versionNo", response.getVersionNo());
        artifact.put("title", text(response.getTitle()));
        artifact.put("summary", text(response.getSummary()));
        artifact.put("content", text(response.getContent()));
        var data = payload(session, "finalArtifact", artifact);
        data.put("planVersion", response.getPlanVersion());
        data.put("currentScene", response.getCurrentScene());
        data.put("nextScene", response.getNextScene());
        data.put("assistantAction", response.getAssistantAction());
        data.put("draftReadiness", response.getDraftReadiness());
        return data;
    }

    private static String text(String value) {
        return StringUtils.hasText(value) ? value : "";
    }
}
