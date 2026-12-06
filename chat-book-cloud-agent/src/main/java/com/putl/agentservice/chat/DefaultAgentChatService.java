package com.putl.agentservice.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchException;
import com.putl.agentservice.client.engine.dispatch.ModelDispatchPayloads;
import com.putl.agentservice.client.engine.stream.AgentRunControl;
import com.putl.agentservice.client.engine.stream.DistributedRunCancellation;
import java.util.concurrent.RejectedExecutionException;

import com.putl.agentservice.tool.ToolExecutor;
import com.putl.agentservice.tool.DraftTools;
import com.putl.agentservice.tool.ToolRegistry;

import com.putl.agentservice.notebook.WritingPlanService;
import com.putl.agentservice.draft.DraftDetailRead;
import com.putl.agentservice.client.engine.response.ChatResponseEnvelope;
import com.putl.agentservice.client.engine.stream.StreamingCancelledException;
import com.putl.agentservice.client.engine.stream.StreamingControl;
import com.putl.agentservice.config.AgentChatProperties;
import com.putl.agentservice.constants.AgentMessageTypeConstants;
import com.putl.agentservice.constants.AgentStreamEventConstants;
import com.putl.agentservice.enums.AgentMessageRole;
import com.putl.agentservice.mapper.AgentMessageMapper;
import com.putl.agentservice.mapper.entity.AgentMessageDO;
import com.putl.agentservice.mapper.entity.AgentSessionDO;
import com.putl.agentservice.model.dto.AgentChatRequest;
import com.putl.agentservice.model.dto.AgentModelSelection;
import com.putl.agentservice.model.dto.InteractionAnswerRequest;
import com.putl.agentservice.model.dto.InteractionResponseRequest;
import com.putl.agentservice.model.vo.AgentAssistantMessage;
import com.putl.agentservice.model.vo.AiInvocationResult;
import com.putl.agentservice.model.vo.AgentChatResponse;
import com.putl.agentservice.model.vo.InteractiveQuestion;
import com.putl.agentservice.model.vo.NotebookSummary;
import com.putl.agentservice.model.vo.SceneDecision;
import com.putl.agentservice.runtime.WritingAgentRuntime;
import com.putl.agentservice.chat.AgentChatService;
import com.putl.agentservice.enums.NotebookMode;
import com.putl.agentservice.model.vo.WritingNotebook;
import fun.amireux.chat.book.framework.common.context.UserContext;
import com.putl.agentservice.chat.ConversationWindow;
import com.putl.agentservice.notebook.NotebookSummaryStore;
import com.putl.articleservice.api.ArticleClient;
import com.putl.articleservice.api.dto.DraftDetailDTO;
import fun.amireux.chat.book.framework.common.pojo.CommonResult;
import fun.amireux.chat.book.framework.common.utils.JsonUtil;
import fun.amireux.chat.book.framework.websocket.domain.WebSocketResult;
import fun.amireux.chat.book.framework.websocket.server.MessagePublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class DefaultAgentChatService implements AgentChatService {

    private final AgentMessageMapper agentMessageMapper;
    private final WritingPlanService writingPlans;
    private final WritingAgentRuntime runtime;
    private final ConversationWindow agentConversationWindowService;
    private final NotebookSummaryStore notebookSummaryStore;
    private final ArticleClient articleClient;
    private final AgentChatProperties agentChatProperties;
    private final Executor agentChatStreamExecutor;
    private final MessagePublisher messagePublisher;
    private final ChatStreamRegistry activeChatStreamingRegistry;
    private final ToolExecutor tools;
    private final DistributedRunCancellation cancellations;
    private final ConversationTurns conversationTurns;

    public DefaultAgentChatService(AgentMessageMapper agentMessageMapper,
                                        WritingPlanService writingPlans,
                                        WritingAgentRuntime runtime,
                                        ConversationWindow agentConversationWindowService,
                                        NotebookSummaryStore notebookSummaryStore,
                                        ArticleClient articleClient,
                                        AgentChatProperties agentChatProperties,
                                        ChatStreamRegistry activeChatStreamingRegistry,
                                        MessagePublisher messagePublisher,
                                        ToolExecutor tools,
                                        @Qualifier("agentChatStreamExecutor") Executor agentChatStreamExecutor,
                                        DistributedRunCancellation cancellations, ConversationTurns conversationTurns) {
        this.agentMessageMapper = agentMessageMapper;
        this.writingPlans = writingPlans;
        this.runtime = runtime;
        this.agentConversationWindowService = agentConversationWindowService;
        this.notebookSummaryStore = notebookSummaryStore;
        this.articleClient = articleClient;
        this.agentChatProperties = agentChatProperties;
        this.activeChatStreamingRegistry = activeChatStreamingRegistry;
        this.messagePublisher = messagePublisher;
        this.tools = tools;
        this.agentChatStreamExecutor = agentChatStreamExecutor;
        this.cancellations = cancellations;
        this.conversationTurns = conversationTurns;
    }

    @Override
    public AgentChatResponse chat(AgentChatRequest request) {
        ChatExecutionResult result = executeChat(UserContext.getUserId(), request, ignored -> { }, StreamingControl.noop(), new StreamingChatPreviewState());
        return AgentChatResponse.builder()
                .reply(result.assistantMessage().getContent())
                .message(PublicChatMessages.toResponse(result.assistantMessage()))
                .currentScene(result.sceneDecision().getCurrentScene())
                .nextScene(result.sceneDecision().getNextScene())
                .switchReason(result.sceneDecision().getSwitchReason())
                .assistantAction(result.sceneDecision().getAssistantAction())
                .draftReadiness(result.sceneDecision().getDraftReadiness())
                .writingNotebook(result.writingNotebook())
                .directReply(result.directReply())
                .build();
    }

    @Override
    public SseEmitter chatStream(AgentChatRequest request) {
        SseEmitter emitter = new SseEmitter(Math.max(1000L, agentChatProperties.getStreamTimeoutMs()));
        String userId = UserContext.getUserId();
        var control = new AgentRunControl(userId, request == null ? null : request.getSessionId(),
                request == null ? null : request.getRequestId());
        emitter.onCompletion(() -> control.cancel("SSE closed"));
        emitter.onTimeout(() -> control.cancel("SSE timed out"));
        emitter.onError(error -> control.cancel("SSE failed"));
        control.observeDispatch(status -> sendEvent(emitter, AgentStreamEventConstants.MESSAGE_STATUS,
                ModelDispatchPayloads.correlate(ModelDispatchPayloads.status(control.getSessionId(), status), control.getRequestId())));
        try {
            agentChatStreamExecutor.execute(() -> doChatStream(userId, request, emitter, control));
        } catch (RejectedExecutionException ex) {
            throw new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_FULL);
        }
        return emitter;
    }

    @Override
    public void chatByWebSocket(String userId, AgentChatRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        ChatStreamRegistry.ChatStreamingHandle handle;
        try {
            handle = activeChatStreamingRegistry.register(userId, sessionId, requestId,
                    request != null && request.getReplaceMessageId() != null);
        } catch (IllegalStateException error) {
            sendChatEvent(userId, AgentStreamEventConstants.MESSAGE_FAILED, errorPayload(request, error), requestId);
            return;
        }
        if (handle == null) return;
        handle.observeDispatch(status -> sendActive(handle, AgentStreamEventConstants.MESSAGE_STATUS,
                ModelDispatchPayloads.status(sessionId, status)));
        try {
            agentChatStreamExecutor.execute(() -> doChatWebSocket(handle, request));
        } catch (RejectedExecutionException ex) {
            try {
                sendActive(handle, AgentStreamEventConstants.MESSAGE_FAILED,
                        errorPayload(request, new ModelDispatchException(ModelDispatchException.Code.MODEL_QUEUE_FULL)));
            } finally {
                activeChatStreamingRegistry.complete(handle);
            }
        } catch (RuntimeException ex) {
            activeChatStreamingRegistry.complete(handle);
            throw ex;
        }
    }

    @Override
    public void cancelChatByWebSocket(String userId, AgentChatRequest request) {
        Integer sessionId = request == null ? null : request.getSessionId();
        String requestId = request == null ? null : request.getRequestId();
        boolean delivered = true;
        try {
            cancellations.stop(DistributedRunCancellation.Kind.CHAT, userId, sessionId, requestId);
        } catch (ModelDispatchException ex) {
            delivered = false;
        }
        ChatStreamRegistry.ChatStreamingHandle handle = activeChatStreamingRegistry.cancel(
                userId,
                sessionId,
                requestId,
                "User requested stop");
        log.info("Agent chat stop requested. sessionId={}, userId={}, activeTaskFound={}",
                sessionId, userId, handle != null);
        if (requestId == null) return;
        if (delivered || handle != null) sendStopped(userId, sessionId, requestId);
        else sendChatEvent(userId, AgentStreamEventConstants.MESSAGE_STOP_FAILED,
                payload(sessionId, "message", "暂时无法确认停止回复，请重试"), requestId);
    }

    private ChatExecutionResult executeChat(String userId, AgentChatRequest request,
                                            java.util.function.Consumer<String> previewConsumer,
                                            StreamingControl streamingControl,
                                            StreamingChatPreviewState previewState) {
        streamingControl.throwIfCancelled();
        var turn = conversationTurns.begin(userId, request);
        boolean completed = false;
        try {
            if (turn.replacement() != null) agentConversationWindowService.invalidate(request.getSessionId());
            var result = executeAcceptedChat(userId, request, previewConsumer, streamingControl, previewState, turn.replacement());
            completed = true;
            return result;
        } finally {
            conversationTurns.finish(turn, completed);
        }
    }

    private ChatExecutionResult executeAcceptedChat(String userId, AgentChatRequest request,
                                                    java.util.function.Consumer<String> previewConsumer,
                                                    StreamingControl streamingControl, StreamingChatPreviewState previewState,
                                                    AgentMessageDO replacement) {
        var measurements = new ChatMeasurements();
        streamingControl.throwIfCancelled();
        AgentSessionDO session = writingPlans.requireOwnedSession(request == null ? null : request.getSessionId(), userId);
        boolean continuingTool = StringUtils.hasText(request.getToolResultApprovalId());
        var toolResult = continuingTool
                ? tools.resultForModel(userId, session.getId(), request.getToolResultApprovalId(), measurements.toolResult::record)
                : null;
        PreparedUserMessage preparedUserMessage = toolResult == null
                ? prepareUserMessage(request)
                : new PreparedUserMessage(toolResult.content(), null);
        WritingNotebook writingNotebook = writingPlans.snapshot(session);
        NotebookSummary currentNotebook = notebookSummaryStore.getNotebook(session.getId());
        List<AgentMessageDO> recentMessages = agentConversationWindowService.getRecentMessages(request.getSessionId());
        streamingControl.throwIfCancelled();
        AgentMessageDO userMessage = replacement != null ? replacement : saveMessage(
                request.getSessionId(),
                continuingTool ? AgentMessageRole.SYSTEM : AgentMessageRole.USER,
                continuingTool ? AgentMessageTypeConstants.TOOL_RESULT : AgentMessageTypeConstants.TEXT,
                preparedUserMessage.content(),
                preparedUserMessage.payload(),
                0,
                0,
                0);
        List<AgentMessageDO> messages = replacement == null
                ? agentConversationWindowService.appendMessage(request.getSessionId(), recentMessages, userMessage)
                : recentMessages;
        ChatActivity activity = previewState.activity;
        var preflight = tools.preflight(userId, session, toolResult == null ? null : toolResult.draft(),
                measurements.preflight::record);
        measurements.preflightReusedToolResult = preflight.reusedToolResultDraft();
        WritingAgentRuntime.ChatTurn turn = runtime.chat(session, messages, currentNotebook, writingNotebook,
                () -> readDraftForChat(session, preflight.draft(), measurements, activity), request.getModelSelection(), () -> {
                    // 第一段可能是内部读取动作，续轮的可见增量独立解析。
                    previewState.rawBuffer.setLength(0);
                    if (streamingControl instanceof AgentRunControl run) {
                        int callNumber = ++previewState.modelCallNumber;
                        run.observeReasoningSummary((id, delta) -> activity.appendSummary(
                                "summary:" + callNumber + ":" + id, delta));
                        String thinkingId = "thinking:" + callNumber;
                        run.observeReasoningState(active -> activity.setThinking(thinkingId, active));
                        run.observeReasoningContent(delta -> activity.appendThinking(thinkingId, delta));
                    }
                    return chunk -> handleStreamingChunk(chunk, previewConsumer, previewState);
                }, preflight.resources(), streamingControl);
        if (streamingControl instanceof AgentRunControl run) {
            run.observeReasoningSummary(null);
            run.observeReasoningState(null);
            run.observeReasoningContent(null);
        }
        activity.finishThinking();
        measurements.chatModelCalls = turn.draftRead() ? 2 : 1;
        SceneDecision routedScene = turn.scene();
        AiInvocationResult<AgentAssistantMessage> aiReply = turn.reply();
        AgentAssistantMessage reply = aiReply.getData();
        boolean updateNotebook = request.getInteractionResponse() != null || (reply != null && reply.isUpdateNotebook());
        boolean unexpectedForm = writingNotebook.mode() == NotebookMode.CHAT && reply != null
                && AgentMessageTypeConstants.INTERACTIVE_FORM.equalsIgnoreCase(defaultText(reply.getMessageType()).trim());
        if (unexpectedForm) {
            String content = defaultText(reply.getContent()).trim();
            if (reply.getPayload() != null && !CollectionUtils.isEmpty(reply.getPayload().getQuestions())) {
                InteractiveQuestion firstQuestion = reply.getPayload().getQuestions().get(0);
                String question = firstQuestion == null ? "" : defaultText(firstQuestion.getLabel()).trim();
                if (!question.isEmpty() && !content.contains(question)) {
                    content = content.isEmpty() ? question : content + "\n\n" + question;
                }
            }
            reply = AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TEXT).content(content).build();
        }
        ToolExecutor.DraftProposal toolProposal = null;
        var call = resolveToolCall(reply, preparedUserMessage.content());
        if (call != null) {
            streamingControl.throwIfCancelled();
            try {
                if (request.getInteractionResponse() != null) {
                    throw new IllegalArgumentException("工具请求缺少必要参数");
                }
                toolProposal = tools.propose(call, userId, session.getId(), measurements.proposal::record);
                activity.update(new ChatActivity.Item(toolProposal.approvalId(), "tool", toolProposal.title(),
                        "awaiting_approval", null, toolProposal.approvalId()));
                reply = AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TOOL_APPROVAL)
                        .content(reply.getContent()).build();
            } catch (IllegalArgumentException ex) {
                reply = AgentAssistantMessage.builder().messageType(AgentMessageTypeConstants.TEXT)
                        .content(ex.getMessage()).build();
            }
        }
        AssistantMessageResolution resolution = reconcileAssistantMessage(reply, previewState);
        publishCompletionPreviewFallbackIfNeeded(resolution.message(), previewConsumer, previewState);
        AgentAssistantMessage assistant = resolution.message();
        aiReply.setData(assistant);
        // 仅模型显式请求或实际接受的结构化动作推进相应业务。
        boolean directReply = !updateNotebook && AgentMessageTypeConstants.TEXT.equals(assistant.getMessageType());
        Object assistantPayload = toolProposal != null ? toolProposal : assistant.getPayload();
        if (directReply) {
            var simpleReply = new LinkedHashMap<String, Object>();
            simpleReply.put("directReply", true);
            if (userMessage.getId() != null) simpleReply.put("replyToMessageId", userMessage.getId());
            assistantPayload = simpleReply;
        }
        streamingControl.throwIfCancelled();
        AgentMessageDO assistantMessage = saveMessage(
                request.getSessionId(),
                AgentMessageRole.ASSISTANT,
                assistant.getMessageType(),
                assistant.getContent(),
                JsonUtil.toJsonString(attachContextUsage(
                        activity.attachTo(assistantPayload, elapsedMillis(previewState.startedAtNanos)), aiReply.getContextUsage())),
                aiReply.getTokenInput(),
                aiReply.getTokenOutput(),
                aiReply.getLatencyMs());
        List<AgentMessageDO> completedMessages = agentConversationWindowService.appendMessage(
                request.getSessionId(), messages, assistantMessage);
        SceneDecision finalizedScene = routedScene;
        if (updateNotebook) {
            boolean hasDraft = turn.draftRead() ? turn.draft() != null
                    : session.getTargetDraftId() != null && session.getTargetDraftId() > 0;
            measurements.notebookSummaryCalls++;
            NotebookSummary refreshed = refreshNotebook(session, writingNotebook, completedMessages,
                    currentNotebook, routedScene, hasDraft, request.getModelSelection(), streamingControl);
            finalizedScene = runtime.completeTurn(routedScene, refreshed, hasDraft);
        }
        StreamingChatSummary streamSummary = buildStreamSummary(previewState, resolution);
        WritingNotebook latest = writingPlans.snapshot(writingPlans.requireOwnedSession(session.getId(), userId));
        measurements.turnLatencyMs = elapsedMillis(measurements.startedAtNanos);
        logChatStreamTelemetry(session.getId(), aiReply, assistant, streamSummary, measurements);
        return new ChatExecutionResult(aiReply, userMessage, assistantMessage, finalizedScene, latest, streamSummary, directReply);
    }

    private AgentMessageDO saveMessage(Integer sessionId,
                                       AgentMessageRole role,
                                       String messageType,
                                       String content,
                                       String payload,
                                       Integer tokenInput,
                                       Integer tokenOutput,
                                       Integer latencyMs) {
        AgentMessageDO message = AgentMessageDO.builder()
                .sessionId(sessionId)
                .role(role)
                .messageType(defaultText(messageType))
                .content(content)
                .payload(payload)
                .tokenInput(tokenInput)
                .tokenOutput(tokenOutput)
                .latencyMs(latencyMs)
                .build();
        agentMessageMapper.insert(message);
        return message;
    }

    private void doChatStream(String userId, AgentChatRequest request, SseEmitter emitter, AgentRunControl control) {
        try (var watch = cancellations.watch(DistributedRunCancellation.Kind.CHAT, control)) {
            control.throwIfCancelled();
            sendEvent(emitter, AgentStreamEventConstants.MESSAGE_STARTED,
                    ModelDispatchPayloads.correlate(startPayload(control.getSessionId()), control.getRequestId()));
            StreamingChatPreviewState previewState = new StreamingChatPreviewState();
            previewState.activity.observe(change -> sendEvent(emitter, AgentStreamEventConstants.MESSAGE_ACTIVITY,
                    ModelDispatchPayloads.correlate(payload(control.getSessionId(), "change", change), control.getRequestId())));
            ChatExecutionResult result = executeChat(userId, request, preview ->
                    sendEvent(emitter, AgentStreamEventConstants.MESSAGE_DELTA, ModelDispatchPayloads.correlate(
                            payload(control.getSessionId(), "delta", preview), control.getRequestId())),
                    control,
                    previewState);
            sendEvent(emitter, AgentStreamEventConstants.MESSAGE_COMPLETED, donePayload(request, result));
            emitter.complete();
        } catch (Exception ex) {
            try {
                sendEvent(emitter, AgentStreamEventConstants.MESSAGE_FAILED, errorPayload(request, ex));
                emitter.complete();
            } catch (Exception ignored) {
                emitter.completeWithError(ex);
            }
        }
    }

    private void doChatWebSocket(ChatStreamRegistry.ChatStreamingHandle handle, AgentChatRequest request) {
        Integer sessionId = handle.getSessionId();
        String userId = handle.getUserId();
        try (var watch = cancellations.watch(DistributedRunCancellation.Kind.CHAT, handle)) {
            handle.throwIfCancelled();
            sendActive(handle, AgentStreamEventConstants.MESSAGE_STARTED, startPayload(sessionId));
            StreamingChatPreviewState previewState = new StreamingChatPreviewState();
            previewState.activity.observe(change -> sendActive(handle, AgentStreamEventConstants.MESSAGE_ACTIVITY,
                    payload(sessionId, "change", change)));
            ChatExecutionResult result = executeChat(userId, request, preview ->
                    sendActive(handle, AgentStreamEventConstants.MESSAGE_DELTA, payload(sessionId, "delta", preview)),
                    handle, previewState);
            sendActive(handle, AgentStreamEventConstants.MESSAGE_COMPLETED, donePayload(request, result));
        } catch (StreamingCancelledException ex) {
            log.info("Agent chat cancelled. sessionId={}, userId={}, reason={}",
                    sessionId, userId, defaultText(handle.getCancelReason(), "cancelled"));
            if (handle.getRequestId() == null || activeChatStreamingRegistry.isCurrent(handle)) {
                sendStopped(userId, sessionId, handle.getRequestId());
            }
        } catch (Exception ex) {
            sendActive(handle, AgentStreamEventConstants.MESSAGE_FAILED, errorPayload(request, ex));
        } finally {
            activeChatStreamingRegistry.complete(handle);
        }
    }

    private void handleStreamingChunk(String chunk,
                                      java.util.function.Consumer<String> previewConsumer,
                                      StreamingChatPreviewState previewState) {
        if (previewState == null || chunk == null || chunk.isEmpty()) {
            return;
        }
        previewState.rawBuffer.append(chunk);
        String rawBuffer = previewState.rawBuffer.toString();
        String previewContent = ChatResponseEnvelope.extractPreview(rawBuffer);
        if (StringUtils.hasText(previewContent)) {
            previewState.previewMode = "tagged_preview";
            publishPreviewDelta(previewContent, previewConsumer, previewState);
            return;
        }

        String rawTextPreview = extractRawTextPreview(rawBuffer);
        if (StringUtils.hasText(rawTextPreview)) {
            previewState.previewMode = "raw_text";
            publishPreviewDelta(rawTextPreview, previewConsumer, previewState);
            return;
        }

        StructuredContentPreview structuredContentPreview = extractStructuredContentPreview(rawBuffer);
        if (structuredContentPreview.hasContent()) {
            previewState.previewMode = structuredContentPreview.previewMode();
            publishPreviewDelta(structuredContentPreview.content(), previewConsumer, previewState);
        }
    }

    private String extractRawTextPreview(String rawBuffer) {
        String candidate = defaultText(rawBuffer);
        int firstEnvelopeTagIndex = firstEnvelopeTagIndex(candidate);
        if (firstEnvelopeTagIndex >= 0) {
            candidate = candidate.substring(0, firstEnvelopeTagIndex);
        }

        String normalized = candidate.trim();
        if (!StringUtils.hasText(normalized) || looksLikeStructuredPayload(normalized)) {
            return "";
        }
        return candidate;
    }

    private int firstEnvelopeTagIndex(String rawText) {
        int previewIndex = rawText.indexOf(ChatResponseEnvelope.PREVIEW_OPEN_TAG);
        int finalIndex = rawText.indexOf(ChatResponseEnvelope.FINAL_OPEN_TAG);
        if (previewIndex < 0) {
            return finalIndex;
        }
        if (finalIndex < 0) {
            return previewIndex;
        }
        return Math.min(previewIndex, finalIndex);
    }

    private boolean looksLikeStructuredPayload(String content) {
        return content.startsWith("{")
                || content.startsWith("[")
                || content.startsWith("```")
                || content.startsWith("<");
    }

    private StructuredContentPreview extractStructuredContentPreview(String rawBuffer) {
        String partialFinalPayload = ChatResponseEnvelope.extractPartialFinalPayload(rawBuffer);
        if (StringUtils.hasText(partialFinalPayload)) {
            String contentPreview = extractJsonStringField(partialFinalPayload, "content");
            if (StringUtils.hasText(contentPreview)) {
                return new StructuredContentPreview(contentPreview, "final_content");
            }
        }

        String normalized = stripCodeFence(defaultText(rawBuffer)).trim();
        if (!normalized.startsWith("{")) {
            return StructuredContentPreview.empty();
        }

        String contentPreview = extractJsonStringField(normalized, "content");
        if (!StringUtils.hasText(contentPreview)) {
            return StructuredContentPreview.empty();
        }
        return new StructuredContentPreview(contentPreview, "json_content");
    }

    private String extractJsonStringField(String jsonText, String fieldName) {
        if (!StringUtils.hasText(jsonText) || !StringUtils.hasText(fieldName)) {
            return "";
        }

        String fieldPattern = "\"" + fieldName + "\"";
        int keyIndex = jsonText.indexOf(fieldPattern);
        if (keyIndex < 0) {
            return "";
        }

        int colonIndex = jsonText.indexOf(':', keyIndex + fieldPattern.length());
        if (colonIndex < 0) {
            return "";
        }

        int valueStart = colonIndex + 1;
        while (valueStart < jsonText.length() && Character.isWhitespace(jsonText.charAt(valueStart))) {
            valueStart += 1;
        }
        if (valueStart >= jsonText.length() || jsonText.charAt(valueStart) != '"') {
            return "";
        }

        return readPartialJsonString(jsonText, valueStart + 1);
    }

    private String readPartialJsonString(String jsonText, int startIndex) {
        StringBuilder builder = new StringBuilder();
        boolean escaping = false;

        for (int index = startIndex; index < jsonText.length(); index++) {
            char current = jsonText.charAt(index);
            if (escaping) {
                if (current == 'u' && index + 4 < jsonText.length()) {
                    String hex = jsonText.substring(index + 1, index + 5);
                    if (hex.chars().allMatch(ch -> Character.digit(ch, 16) >= 0)) {
                        builder.append((char) Integer.parseInt(hex, 16));
                        index += 4;
                        escaping = false;
                        continue;
                    }
                }
                builder.append(switch (current) {
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case '"', '\\', '/' -> current;
                    default -> current;
                });
                escaping = false;
                continue;
            }

            if (current == '\\') {
                escaping = true;
                continue;
            }
            if (current == '"') {
                return builder.toString();
            }
            builder.append(current);
        }
        return builder.toString();
    }

    private String stripCodeFence(String text) {
        String trimmed = defaultText(text).trim();
        if (trimmed.startsWith("```")) {
            int firstLineEnd = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstLineEnd >= 0 && lastFence > firstLineEnd) {
                return trimmed.substring(firstLineEnd + 1, lastFence).trim();
            }
        }
        return trimmed;
    }

    private void sendActive(ChatStreamRegistry.ChatStreamingHandle handle, String event, Map<String, Object> payload) {
        if (!handle.isCancelled() && activeChatStreamingRegistry.isCurrent(handle)) {
            sendChatEvent(handle.getUserId(), event, payload, handle.getRequestId());
        }
    }

    private void sendChatEvent(String userId, String event, Map<String, Object> payload, String requestId) {
        messagePublisher.sendToUser(userId, WebSocketResult.of(event, ModelDispatchPayloads.correlate(payload, requestId)));
    }

    private void sendStopped(String userId, Integer sessionId, String requestId) {
        sendChatEvent(userId, AgentStreamEventConstants.MESSAGE_STOPPED,
                payload(sessionId, "statusText", "已停止回复，你可以修改后重新发送"), requestId);
    }

    private Map<String, Object> donePayload(AgentChatRequest request, ChatExecutionResult result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", request.getSessionId());
        if (result.assistantMessage().getId() != null) payload.put("assistantMessageId", result.assistantMessage().getId());
        if (result.userMessage().getRole() == AgentMessageRole.USER && result.userMessage().getId() != null) {
            payload.put("userMessageId", result.userMessage().getId());
        }
        if (request.getReplaceMessageId() != null) {
            payload.put("replacedMessageId", request.getReplaceMessageId());
            payload.put("replacedReplyId", request.getExpectedReplyId());
            payload.put("userMessage", PublicChatMessages.toResponse(result.userMessage()));
        }
        if (request.getReplaceMessageId() != null || result.directReply() || requiresCompletionMessagePayload(result.assistantMessage())
                || result.streamSummary().previewMismatch()) {
            payload.put("finalMessage", PublicChatMessages.toResponse(result.assistantMessage()));
        }
        payload.put("currentScene", result.sceneDecision().getCurrentScene());
        payload.put("nextScene", result.sceneDecision().getNextScene());
        payload.put("switchReason", defaultText(result.sceneDecision().getSwitchReason()));
        payload.put("assistantAction", result.sceneDecision().getAssistantAction());
        payload.put("draftReadiness", result.sceneDecision().getDraftReadiness());
        payload.put("writingNotebook", result.writingNotebook());
        payload.put("directReply", result.directReply());
        payload.put("contextUsage", PublicChatMessages.ContextUsage.from(result.aiReply().getContextUsage()));
        payload.put("telemetry", Map.of("previewFallbackApplied", result.streamSummary().previewFallbackApplied()));
        return ModelDispatchPayloads.correlate(payload, request.getRequestId());
    }

    private boolean requiresCompletionMessagePayload(AgentMessageDO assistantMessage) {
        if (assistantMessage == null) {
            return false;
        }
        String messageType = defaultText(assistantMessage.getMessageType()).trim().toLowerCase(Locale.ROOT);
        return !AgentMessageTypeConstants.TEXT.equals(messageType);
    }

    private Map<String, Object> errorPayload(AgentChatRequest request, Exception ex) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", request == null ? null : request.getSessionId());
        if (ex.getCause() != null) {
            log.warn("Agent chat failed. sessionId={}", request == null ? null : request.getSessionId(), ex);
        }
        payload.put("message", defaultText(ex.getMessage()));
        ModelDispatchPayloads.describeFailure(payload, ex);
        return ModelDispatchPayloads.correlate(payload, request == null ? null : request.getRequestId());
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload));
        } catch (IOException ex) {
            throw new IllegalStateException("SSE 发送失败", ex);
        }
    }

    private Map<String, Object> startPayload(Integer sessionId) {
        return payload(sessionId, "statusText", "正在准备回复...", "renderHint", "text_preview");
    }

    private Map<String, Object> payload(Integer sessionId, Object... values) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", sessionId);
        if (values == null) {
            return payload;
        }
        for (int index = 0; index + 1 < values.length; index += 2) {
            payload.put(String.valueOf(values[index]), values[index + 1]);
        }
        return payload;
    }

    private String defaultText(String value) {
        return value == null ? "" : value;
    }

    private String defaultText(String value, String fallback) {
        return StringUtils.hasText(value) ? value : defaultText(fallback);
    }

    private DraftDetailDTO readDraftForChat(AgentSessionDO session, DraftDetailDTO preflight,
                                            ChatMeasurements measurements, ChatActivity activity) {
        activity.finishThinking();
        activity.update(new ChatActivity.Item("read-draft", "tool", "读取当前稿件", "running", null, null));
        DraftDetailDTO draft = readDraftForModel(session, preflight, measurements);
        activity.update(new ChatActivity.Item("read-draft", "tool", "读取当前稿件",
                draft == null ? "failed" : "completed", draft == null ? "未能读取关联稿件" : draft.getTitle(), null));
        return draft;
    }

    private DraftDetailDTO readDraftForModel(AgentSessionDO session, DraftDetailDTO preflight, ChatMeasurements measurements) {
        if (isReadableDraft(session, preflight)) {
            // 本轮复用同一份已授权稿件，下一轮对话或工具审批重新解析资源。
            measurements.modelReadReusedPreflight = true;
            return preflight;
        }
        return loadDraftDetail(session, measurements);
    }

    private DraftDetailDTO loadDraftDetail(AgentSessionDO session, ChatMeasurements measurements) {
        if (session == null || session.getTargetDraftId() == null || session.getTargetDraftId() <= 0) {
            return null;
        }
        CommonResult<DraftDetailDTO> draftResult;
        try {
            draftResult = DraftDetailRead.fetch(articleClient, session.getTargetDraftId(), measurements.modelRead::record);
        } catch (RuntimeException ex) {
            log.warn("Unable to read chat draft. sessionId={}, errorType={}", session.getId(), ex.getClass().getSimpleName());
            return null;
        }
        if (draftResult == null || !draftResult.isSuccess()) {
            return null;
        }
        DraftDetailDTO draft = draftResult.getData();
        return isReadableDraft(session, draft) ? draft : null;
    }

    private boolean isReadableDraft(AgentSessionDO session, DraftDetailDTO draft) {
        return draft != null && Objects.equals(draft.getDraftId(), session.getTargetDraftId())
                && session.getUserId() != null && Objects.equals(draft.getUserId(), session.getUserId())
                && draft.getCurrentVersionNo() != null && draft.getCurrentVersionNo() > 0
                && ToolRegistry.DraftState.fromArticleStatus(draft.getStatus()).isReadable();
    }

    private NotebookSummary refreshNotebook(AgentSessionDO session, WritingNotebook writingNotebook,
                                            List<AgentMessageDO> messages, NotebookSummary previous,
                                            SceneDecision scene, boolean hasDraft, AgentModelSelection modelSelection,
                                            StreamingControl control) {
        NotebookSummary summary = previous;
        try {
            NotebookSummary candidate = runtime.summarize(messages, previous, writingNotebook, modelSelection, control);
            if (candidate != null) {
                summary = candidate;
            }
        } catch (StreamingCancelledException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Failed to refresh notebook after chat. sessionId={}", session.getId(), ex);
        }
        control.throwIfCancelled();
        NotebookSummary stabilized = runtime.updateNotebook(summary, scene, hasDraft);
        notebookSummaryStore.saveNotebook(session.getId(), stabilized);
        return stabilized;
    }

    private AgentAssistantMessage.DraftToolCall resolveToolCall(AgentAssistantMessage reply, String instruction) {
        if (reply == null) return null;
        return switch (defaultText(reply.getMessageType())) {
            case AgentMessageTypeConstants.TOOL_CALL -> reply.getToolCall();
            case AgentMessageTypeConstants.PROJECT_CANDIDATE -> new AgentAssistantMessage.DraftToolCall(
                    DraftTools.PROJECT_REVISION, instruction);
            default -> null;
        };
    }

    private AgentAssistantMessage normalizeAssistantMessage(AgentAssistantMessage message) {
        if (message == null) {
            return AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content("")
                    .payload(null)
                    .build();
        }
        String messageType = defaultText(message.getMessageType()).trim().toLowerCase(Locale.ROOT);
        if (!StringUtils.hasText(messageType)) {
            messageType = AgentMessageTypeConstants.TEXT;
        }
        if (AgentMessageTypeConstants.TOOL_APPROVAL.equals(messageType)) {
            return AgentAssistantMessage.builder().messageType(messageType)
                    .content(defaultText(message.getContent()).trim()).build();
        }
        if (!AgentMessageTypeConstants.INTERACTIVE_FORM.equals(messageType)) {
            return AgentAssistantMessage.builder()
                    .messageType(AgentMessageTypeConstants.TEXT)
                    .content(defaultText(message.getContent()).trim())
                    .payload(null)
                    .build();
        }
        return AgentAssistantMessage.builder()
                .messageType(AgentMessageTypeConstants.INTERACTIVE_FORM)
                .content(defaultText(message.getContent()).trim())
                .payload(message.getPayload())
                .build();
    }

    private AssistantMessageResolution reconcileAssistantMessage(AgentAssistantMessage message,
                                                                StreamingChatPreviewState previewState) {
        AgentAssistantMessage normalized = normalizeAssistantMessage(message);
        String previewText = previewState == null ? "" : defaultText(previewState.lastPreview).trim();
        if (!StringUtils.hasText(previewText)) {
            return new AssistantMessageResolution(normalized, false, false);
        }

        String messageType = defaultText(normalized.getMessageType()).trim().toLowerCase(Locale.ROOT);
        String finalContent = defaultText(normalized.getContent()).trim();
        boolean previewMismatch = StringUtils.hasText(finalContent) && !previewText.equals(finalContent);

        if (!StringUtils.hasText(finalContent)) {
            return new AssistantMessageResolution(
                    AgentAssistantMessage.builder()
                            .messageType(StringUtils.hasText(messageType) ? messageType : AgentMessageTypeConstants.TEXT)
                            .content(previewText)
                            .payload(normalized.getPayload())
                            .build(),
                    true,
                    true);
        }

        if (previewText.startsWith(finalContent) && previewText.length() > finalContent.length()) {
            return new AssistantMessageResolution(
                    AgentAssistantMessage.builder()
                            .messageType(StringUtils.hasText(messageType) ? messageType : AgentMessageTypeConstants.TEXT)
                            .content(previewText)
                            .payload(normalized.getPayload())
                            .build(),
                    true,
                    true);
        }

        return new AssistantMessageResolution(normalized, previewMismatch, false);
    }

    private void publishPreviewDelta(String previewContent,
                                     java.util.function.Consumer<String> previewConsumer,
                                     StreamingChatPreviewState previewState) {
        if (!StringUtils.hasText(previewContent) || previewContent.equals(previewState.lastPreview)) {
            return;
        }

        String delta = previewContent.startsWith(previewState.lastPreview)
                ? previewContent.substring(previewState.lastPreview.length())
                : previewContent;
        previewState.lastPreview = previewContent;
        if (delta.isEmpty()) {
            return;
        }
        previewState.deltaCount += 1;
        if (previewState.firstDeltaLatencyMs == null) {
            previewState.firstDeltaLatencyMs = elapsedMillis(previewState.startedAtNanos);
        }
        previewConsumer.accept(delta);
    }

    private void publishCompletionPreviewFallbackIfNeeded(AgentAssistantMessage assistant,
                                                          java.util.function.Consumer<String> previewConsumer,
                                                          StreamingChatPreviewState previewState) {
        if (previewState == null || previewState.deltaCount > 0 || assistant == null) {
            return;
        }

        String messageType = defaultText(assistant.getMessageType()).trim().toLowerCase(Locale.ROOT);
        if (!AgentMessageTypeConstants.TEXT.equals(messageType)) {
            return;
        }

        String content = defaultText(assistant.getContent());
        if (!StringUtils.hasText(content)) {
            return;
        }

        previewState.previewMode = "completion_fallback";
        publishPreviewDelta(content, previewConsumer, previewState);
    }

    private StreamingChatSummary buildStreamSummary(StreamingChatPreviewState previewState,
                                                   AssistantMessageResolution resolution) {
        return new StreamingChatSummary(
                previewState == null ? "" : defaultText(previewState.lastPreview),
                previewState == null ? "none" : defaultText(previewState.previewMode),
                previewState == null || previewState.firstDeltaLatencyMs == null
                        ? null
                        : Math.toIntExact(Math.min(Integer.MAX_VALUE, previewState.firstDeltaLatencyMs)),
                previewState == null ? 0 : previewState.deltaCount,
                resolution.previewMismatch(),
                resolution.previewFallbackApplied());
    }

    private Object attachContextUsage(Object payload, AiInvocationResult.ContextUsage usage) {
        if (usage == null) return payload;
        var mapper = JsonUtil.getObjectMapper();
        var result = payload == null ? mapper.createObjectNode() : mapper.valueToTree(payload);
        if (result instanceof ObjectNode object) {
            object.set("contextUsage", mapper.valueToTree(usage));
        }
        return result;
    }

    private void logChatStreamTelemetry(Integer sessionId,
                                        AiInvocationResult<AgentAssistantMessage> aiReply,
                                        AgentAssistantMessage assistant,
                                        StreamingChatSummary streamSummary,
                                        ChatMeasurements measurements) {
        log.info("Agent chat stream completed. sessionId={}, previewMode={}, deltaCount={}, firstDeltaLatencyMs={}, completionLatencyMs={}, previewChars={}, previewMismatch={}, previewFallbackApplied={}, messageType={}, model={}, inputTokens={}, outputTokens={}, chatModelCalls={}, notebookSummaryCalls={}, draftReadCalls={}, draftReadLatencyMs={}, turnLatencyMs={}, articleDraftDetails={}",
                sessionId,
                defaultText(streamSummary.previewMode()),
                streamSummary.deltaCount(),
                streamSummary.firstDeltaLatencyMs(),
                aiReply == null ? null : aiReply.getLatencyMs(),
                defaultText(streamSummary.previewText()).length(),
                streamSummary.previewMismatch(),
                streamSummary.previewFallbackApplied(),
                assistant == null ? null : assistant.getMessageType(),
                aiReply == null ? null : aiReply.getModel(),
                aiReply == null ? null : aiReply.getTokenInput(),
                aiReply == null ? null : aiReply.getTokenOutput(),
                measurements.chatModelCalls,
                measurements.notebookSummaryCalls,
                measurements.modelRead.calls,
                measurements.modelRead.latencyMs(),
                measurements.turnLatencyMs,
                measurements.articleDraftDetails());
    }

    private static long elapsedMillis(long startedAtNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos);
    }

    private PreparedUserMessage prepareUserMessage(AgentChatRequest request) {
        InteractionResponseRequest interactionResponse = request.getInteractionResponse();
        if (interactionResponse != null && !CollectionUtils.isEmpty(interactionResponse.getAnswers())) {
            return new PreparedUserMessage(
                    buildInteractionResponseContent(interactionResponse),
                    JsonUtil.toJsonString(Map.of("interactionResponse", interactionResponse)));
        }

        String content = defaultText(request.getContent()).trim();
        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException("消息内容不能为空");
        }
        return new PreparedUserMessage(content, null);
    }

    private String buildInteractionResponseContent(InteractionResponseRequest response) {
        StringBuilder builder = new StringBuilder("[STRUCTURED_FORM_RESPONSE]");
        if (StringUtils.hasText(response.getTitle())) {
            builder.append('\n').append("表单标题: ").append(response.getTitle().trim());
        }
        if (StringUtils.hasText(response.getDescription())) {
            builder.append('\n').append("表单说明: ").append(response.getDescription().trim());
        }
        if (StringUtils.hasText(response.getFormId())) {
            builder.append('\n').append("表单ID: ").append(response.getFormId().trim());
        }
        for (InteractionAnswerRequest answer : response.getAnswers()) {
            if (answer == null) {
                continue;
            }
            String label = StringUtils.hasText(answer.getQuestionLabel())
                    ? answer.getQuestionLabel().trim()
                    : defaultText(answer.getQuestionId()).trim();
            String renderedValue = renderAnswerValue(answer.getValue());
            if (!StringUtils.hasText(label) || !StringUtils.hasText(renderedValue)) {
                continue;
            }
            builder.append('\n').append("- ").append(label).append(": ").append(renderedValue);
        }
        return builder.toString();
    }

    private String renderAnswerValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Iterable<?> iterable) {
            StringJoiner joiner = new StringJoiner("、");
            for (Object item : iterable) {
                if (item != null && StringUtils.hasText(item.toString())) {
                    joiner.add(item.toString().trim());
                }
            }
            return joiner.toString();
        }
        if (value.getClass().isArray()) {
            Object[] array = (Object[]) value;
            StringJoiner joiner = new StringJoiner("、");
            for (Object item : array) {
                if (item != null && StringUtils.hasText(item.toString())) {
                    joiner.add(item.toString().trim());
                }
            }
            return joiner.toString();
        }
        if (value instanceof Map<?, ?> mapValue) {
            return defaultText(JsonUtil.toJsonString(mapValue));
        }
        return value.toString().trim();
    }

    private record PreparedUserMessage(String content, String payload) {
    }

    private record ChatExecutionResult(AiInvocationResult<AgentAssistantMessage> aiReply,
                                       AgentMessageDO userMessage,
                                       AgentMessageDO assistantMessage,
                                       SceneDecision sceneDecision,
                                       WritingNotebook writingNotebook,
                                       StreamingChatSummary streamSummary,
                                       boolean directReply) {
    }

    private record AssistantMessageResolution(AgentAssistantMessage message,
                                              boolean previewMismatch,
                                              boolean previewFallbackApplied) {
    }

    private record StreamingChatSummary(String previewText,
                                        String previewMode,
                                        Integer firstDeltaLatencyMs,
                                        int deltaCount,
                                        boolean previewMismatch,
                                        boolean previewFallbackApplied) {
    }

    private record StructuredContentPreview(String content, String previewMode) {

        private static StructuredContentPreview empty() {
            return new StructuredContentPreview("", "none");
        }

        private boolean hasContent() {
            return StringUtils.hasText(content);
        }
    }

    /** 按一个聊天回合记录调用，不跨到审批执行请求。 */
    private static final class ChatMeasurements {
        private final long startedAtNanos = System.nanoTime();
        private int chatModelCalls;
        private int notebookSummaryCalls;
        private final ReadMeasurement preflight = new ReadMeasurement();
        private boolean preflightReusedToolResult;
        private final ReadMeasurement modelRead = new ReadMeasurement();
        private boolean modelReadReusedPreflight;
        private final ReadMeasurement proposal = new ReadMeasurement();
        private final ReadMeasurement toolResult = new ReadMeasurement();
        private long turnLatencyMs;

        private Map<String, Object> articleDraftDetails() {
            int calls = preflight.calls + modelRead.calls + proposal.calls + toolResult.calls;
            long nanos = preflight.nanos + modelRead.nanos + proposal.nanos + toolResult.nanos;
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("calls", calls);
            payload.put("latencyMs", readLatencyMs(calls, nanos));
            payload.put("preflight", preflight.payload());
            payload.put("preflightReusedToolResult", preflightReusedToolResult);
            payload.put("modelRead", modelRead.payload());
            payload.put("modelReadReusedPreflight", modelReadReusedPreflight);
            payload.put("proposal", proposal.payload());
            payload.put("toolResult", toolResult.payload());
            return payload;
        }
    }

    private static final class ReadMeasurement {
        private int calls;
        private long nanos;

        private void record(long elapsedNanos) {
            calls++;
            nanos += elapsedNanos;
        }

        private Long latencyMs() {
            return readLatencyMs(calls, nanos);
        }

        private Map<String, Object> payload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("calls", calls);
            payload.put("latencyMs", latencyMs());
            return payload;
        }
    }

    private static Long readLatencyMs(int calls, long nanos) {
        return calls == 0 ? null : TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    private static final class StreamingChatPreviewState {
        private final ChatActivity activity = new ChatActivity();
        private int modelCallNumber;

        private final long startedAtNanos = System.nanoTime();
        private final StringBuilder rawBuffer = new StringBuilder();
        private String lastPreview = "";
        private String previewMode = "none";
        private Long firstDeltaLatencyMs;
        private int deltaCount;
    }
}
