import { useAgentModelsStore } from '@/store/agentModels.js';
import { defineStore } from 'pinia';
import { computed, reactive, ref } from 'vue';
import { notify } from '@/utils/feedback.js';

import { API_CONFIG } from '@/config/index.js';
import { getAccessToken } from '@/utils/token.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';
import {
    AGENT_ASSISTANT_ACTION,
    AGENT_DRAFT_READINESS,
    AGENT_SCENE_TYPE,
    adoptAgentDraftVersion,
    buildStreamingDraftPreview,
    confirmProjectCandidate as confirmProjectCandidateRequest,
    createAgentSession,
    decideAgentTool,
    deleteAgentSession,
    getAgentSessionDetail,
    getAgentSessionPage,
    normalizeAssistantAction,
    normalizeAgentDraft,
    normalizeDraftReadiness,
    normalizeSceneType,
    optimizeAgentDraft,
    prepareProjectCandidate as prepareProjectCandidateRequest,
    proposeAgentDraftFacts,
    repairAgentDraft,
    reviewAgentDraft
} from '@/views/creator/_domain/agent.js';
import {
    AGENT_MESSAGE_TYPE,
    buildInteractionResponsePayload,
    buildInteractionResponseSummary,
    extractInteractionResponse,
    isInteractionResponseMessage
} from '@/views/creator/_domain/agent-interaction.js';
import {
    normalizeMessage,
    resolveCompletedStreamingMessage
} from '@/views/creator/_domain/agent-message.js';
import {
    AGENT_RUNTIME_COMMAND
} from '@/views/creator/_domain/stream-constants.js';
import {
    PREVIEW_PLAYBACK_INTERVAL_MS,
    consumePreviewPlaybackTokens,
    tokenizePreviewDelta
} from '@/views/creator/_domain/preview-playback.js';
import {
    AGENT_RUN_KIND,
    AGENT_RUN_STATUS,
    AGENT_RUNTIME_EVENT,
    applyModelDispatch,
    appendArtifactDelta,
    appendMessagePreviewDelta,
    completeArtifactRun,
    completeMessageRun,
    createRunRuntime,
    failArtifactRun,
    failMessageRun,
    isActiveRun,
    matchesRunRequest,
    resetRunRuntime,
    startArtifactRun,
    startMessageRun,
    stopMessageRun,
    stopArtifactRun,
    updateArtifactStatus
} from '@/views/creator/_domain/run-runtime.js';
import router from '@/router/index.js';

const DEFAULT_SESSION_TITLE = '新的 AI 创作会话';
const DEFAULT_HISTORY_PAGE_SIZE = 12;
const CHAT_PREVIEW_SETTLE_DELAY_MS = 360;

function createRequestId() {
    return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

const SCENE_LABELS = Object.freeze({
    [AGENT_SCENE_TYPE.DISCUSS]: '讨论共创',
    [AGENT_SCENE_TYPE.LEARN]: '学习整理',
    [AGENT_SCENE_TYPE.DRAFT]: '首稿生成',
    [AGENT_SCENE_TYPE.EDIT]: '智能编辑'
});

const SCENE_SUBTITLES = Object.freeze({
    [AGENT_SCENE_TYPE.DISCUSS]: '围绕主题、论点和事实边界展开讨论，逐步收敛写作方向。',
    [AGENT_SCENE_TYPE.LEARN]: '聚焦概念解释、知识点梳理和例子拆解，把知识转成可写素材。',
    [AGENT_SCENE_TYPE.DRAFT]: '当前材料已接近成稿条件，可以进入首稿生成并开始搭建正文。',
    [AGENT_SCENE_TYPE.EDIT]: '已有草稿后，继续围绕润色、改写、扩写和补全推进。'
});

function normalizeNotebook(notebook = {}) {
    return {
        ...notebook,
        currentScene: normalizeSceneType(notebook.currentScene, AGENT_SCENE_TYPE.DISCUSS),
        draftReadiness: normalizeDraftReadiness(notebook.draftReadiness, AGENT_DRAFT_READINESS.NOT_READY),
        nextSuggestedAction: normalizeAssistantAction(notebook.nextSuggestedAction, AGENT_ASSISTANT_ACTION.ASK)
    };
}

function normalizeSessionSummary(sessionRecord = {}) {
    return {
        id: sessionRecord.id ? Number(sessionRecord.id) : null,
        title: sessionRecord.title ?? DEFAULT_SESSION_TITLE,
        sceneType: normalizeSceneType(sessionRecord.sceneType, AGENT_SCENE_TYPE.DISCUSS),
        status: sessionRecord.status ?? 'ACTIVE',
        targetDraftId: sessionRecord.targetDraftId ?? null,
        createTime: sessionRecord.createTime ?? '',
        updateTime: sessionRecord.updateTime ?? sessionRecord.createTime ?? ''
    };
}

function toSessionTimestamp(value) {
    if (!value) {
        return 0;
    }
    const parsed = new Date(value).getTime();
    return Number.isFinite(parsed) ? parsed : 0;
}

function sortSessionHistory(list = []) {
    return [...list].sort((left, right) =>
        toSessionTimestamp(right.updateTime) - toSessionTimestamp(left.updateTime)
        || (Number(right.id) || 0) - (Number(left.id) || 0));
}

function mergeSessionHistory(existingList = [], incomingList = []) {
    const mergedMap = new Map();
    [...existingList, ...incomingList].forEach((item) => {
        if (item?.id) {
            mergedMap.set(item.id, item);
        }
    });
    return sortSessionHistory([...mergedMap.values()]);
}

function matchesSessionKeyword(title, keyword = '') {
    const normalizedKeyword = String(keyword || '').trim().toLowerCase();
    if (!normalizedKeyword) {
        return true;
    }
    return String(title || '').toLowerCase().includes(normalizedKeyword);
}

export const useAgentStudioStore = defineStore('agentStudio', () => {
    const modelPreferences = useAgentModelsStore();
    // Basic States
    const loadingSession = ref(false);
    const creatingSession = ref(false);
    const optimizingDraft = ref(false);
    const adoptingCandidate = ref(false);
    const interruptingChat = ref(false);

    // Context
    const session = ref(null);
    const sessionId = ref(null);
    let sessionRequest = 0;
    const messageDrafts = reactive(new Map());
    const activeMessageDraft = computed(() => messageDrafts.get(sessionId.value));
    const messageDraft = computed({
        get: () => activeMessageDraft.value?.text ?? '',
        set(text) {
            const draft = activeMessageDraft.value;
            if (draft) draft.text = text;
            else if (text) messageDrafts.set(sessionId.value, { text, sending: false });
        }
    });
    const sendingMessageDraft = computed(() => activeMessageDraft.value?.sending ?? false);
    const sessionTitle = ref(DEFAULT_SESSION_TITLE);
    const sessionHeading = computed(() => {
        const title = sessionTitle.value.trim();
        return loadingSession.value || title === DEFAULT_SESSION_TITLE ? '' : title;
    });
    const messages = ref([]);
    const notebook = ref(null);
    const writingNotebook = ref(null);
    const openPlanDocument = ref(null);
    const currentScene = ref(AGENT_SCENE_TYPE.DISCUSS);
    const nextScene = ref(AGENT_SCENE_TYPE.DISCUSS);
    const draftReadiness = ref(AGENT_DRAFT_READINESS.NOT_READY);
    const assistantAction = ref(AGENT_ASSISTANT_ACTION.ASK);
    const switchReason = ref('');

    const sessionHistory = ref([]);
    const sessionHistoryLoading = ref(false);
    const sessionHistoryLoadingMore = ref(false);
    const sessionHistoryTotal = ref(0);
    const sessionHistoryKeyword = ref('');
    const sessionHistoryPageNo = ref(0);
    const sessionHistoryPageSize = ref(DEFAULT_HISTORY_PAGE_SIZE);
    const deletingSessionId = ref(null);
    
    // Draft states
    const draft = ref(null);
    const candidateDraft = ref(null);
    const projectCandidate = ref(null);
    const projectCandidatePhase = ref(null);
    const projectCandidateError = ref('');
    const draftReview = ref(null);
    const draftRepair = ref(null);
    const draftReviewPhase = ref(null);
    const draftReviewError = ref('');
    const draftFactProposal = ref(null);
    const draftFactProposalLoading = ref(false);
    const draftFactProposalError = ref('');
    const revisingDraft = computed(() => optimizingDraft.value || adoptingCandidate.value || !!draftReviewPhase.value
        || draftFactProposalLoading.value || !!projectCandidatePhase.value);
    const chatRun = ref(createRunRuntime({ runKind: AGENT_RUN_KIND.CHAT }));
    const draftRun = ref(createRunRuntime({ runKind: AGENT_RUN_KIND.DRAFT }));
    let activeDraftApproval;
    const chatPreviewSettled = ref(false);

    // WebSocket Internals (not reactive)
    let socketService = null;
    let socketReadyPromise = null;
    let closingSocket = false;
    let sessionHistoryRequestSerial = 0;
    let queuedPreviewTokens = [];
    let previewPlaybackTimer = null;
    let pendingCompletionPayload = null;
    let completionPlaybackBudget = 0;
    let previewSettleTimer = null;
    let draftRevisionRequest = null;

    // Computed
    const interactionResponseMap = computed(() => {
        const map = new Map();
        messages.value.forEach((message) => {
            const interactionResponse = extractInteractionResponse(message);
            if (interactionResponse?.formId) {
                map.set(interactionResponse.formId, interactionResponse);
            }
        });
        return map;
    });

    const visibleMessages = computed(() => messages.value
        .filter((message) => message.messageType !== AGENT_MESSAGE_TYPE.TOOL_RESULT && !isInteractionResponseMessage(message))
        .map((message) => {
            const projectedMessage = projectVisibleMessage(message);
            if (projectedMessage.role === 'assistant' && projectedMessage.messageType === AGENT_MESSAGE_TYPE.INTERACTIVE_FORM) {
                const formId = projectedMessage.payload?.formId;
                return {
                    ...projectedMessage,
                    interactionResponse: formId ? (interactionResponseMap.value.get(formId) ?? null) : null
                };
            }
            return projectedMessage;
        }));

    const hasMessages = computed(() => visibleMessages.value.length > 0);
    const hasDraft = computed(() => Boolean(draft.value?.draftId));
    const hasCandidateDraft = computed(() => Boolean(candidateDraft.value?.versionNo));
    const isDraftReady = computed(() => draftReadiness.value === AGENT_DRAFT_READINESS.READY);
    const hasPendingInteractiveForm = computed(() => writingNotebook.value?.mode !== 'CHAT' && visibleMessages.value.some((message) =>
        message.role === 'assistant'
        && message.messageType === AGENT_MESSAGE_TYPE.INTERACTIVE_FORM
        && !message.interactionResponse
    ));
    const latestUserEditableMessage = computed(() => {
        for (let index = messages.value.length - 1; index >= 0; index -= 1) {
            const message = messages.value[index];
            if (message?.role !== 'user' || message?.messageType !== AGENT_MESSAGE_TYPE.TEXT) {
                continue;
            }
            if (extractInteractionResponse(message)) {
                continue;
            }
            const content = String(message.content || '').trim();
            if (content) {
                return content;
            }
        }
        return '';
    });
    const currentSceneLabel = computed(() => SCENE_LABELS[currentScene.value] || '讨论共创');
    const nextSceneLabel = computed(() => SCENE_LABELS[nextScene.value] || currentSceneLabel.value);
    const currentSceneSubtitle = computed(() => SCENE_SUBTITLES[currentScene.value] || SCENE_SUBTITLES[AGENT_SCENE_TYPE.DISCUSS]);
    const sceneFooterHint = computed(() => {
        if (hasPendingInteractiveForm.value) {
            return '请先完成上方问题卡片，Agent 会在收到完整答案后继续推进当前场景。';
        }
        if (currentScene.value === AGENT_SCENE_TYPE.LEARN) {
            return isDraftReady.value
                ? '知识点已逐步沉淀，可在写作计划中整理和确认。'
                : '当前以知识解释和梳理为主，先把关键概念讲透。';
        }
        if (currentScene.value === AGENT_SCENE_TYPE.EDIT) {
            return '当前已进入编辑语境，可以继续描述你想润色、改写或补全的目标。';
        }
        if (currentScene.value === AGENT_SCENE_TYPE.DRAFT) {
            return '材料已接近成稿条件，可以检查并确认写作计划。';
        }
        if (isDraftReady.value) {
            return '讨论信息已经比较完整，可以检查并确认写作计划。';
        }
        return '讨论中的主题、事实和结构会整理到写作计划。';
    });
    
    // Core Status Enum computed for the Middle Canvas UI (DraftCanvas)
    // Values: 'empty' | 'generating' | 'completed' | 'optimizing'
    const draftStatus = computed(() => {
        if (generatingDraft.value) return 'generating';
        if (optimizingDraft.value) return 'optimizing';
        if (hasCandidateDraft.value || hasDraft.value) return 'completed';
        return 'empty';
    });
    
    const displayDraft = computed(() => {
        // Return candidate if exists to do "seamless overlay" display
        return candidateDraft.value || draft.value || null;
    });
    const streamingDraftPreview = computed(() => {
        if (!generatingDraft.value) {
            return null;
        }
        return draftRun.value.artifactPreview;
    });

    const activeDraftVersion = computed(() => draft.value?.versionNo ?? null);
    const pendingDraftVersion = computed(() => candidateDraft.value?.versionNo ?? null);
    const hasSessionHistory = computed(() => sessionHistory.value.length > 0);
    const hasMoreSessionHistory = computed(() => sessionHistory.value.length < sessionHistoryTotal.value);
    const chatting = computed(() => isActiveRun(chatRun.value));
    const generatingDraft = computed(() => isActiveRun(draftRun.value));
    const interruptingDraft = ref(false);
    const chatStreamingStatusText = computed(() => chatRun.value.statusText || '');
    const draftStreamingStatusText = computed(() => draftRun.value.statusText || '');

    const sessionStatusLabel = computed(() => {
        if (loadingSession.value) return '正在恢复';
        if (interruptingChat.value) return '正在停止回复';
        if (chatRun.value.status === AGENT_RUN_STATUS.QUEUED) return chatStreamingStatusText.value;
        if (draftRun.value.status === AGENT_RUN_STATUS.QUEUED) return draftStreamingStatusText.value;
        if (chatting.value && chatPreviewSettled.value) return '正在同步结果';
        if (chatting.value) return `${currentSceneLabel.value}中`;
        if (chatRun.value.status === AGENT_RUN_STATUS.STOPPED) return '已停止回复';
        if (generatingDraft.value) return '正在跳转编辑器';
        if (optimizingDraft.value) return '优化重写中';
        if (sessionId.value) return `${currentSceneLabel.value}已激活`;
        return '尚未开始讨论';
    });

    // Message Utilities
    const findMessageIndex = (messageId) => messages.value.findIndex((item) => item.id === messageId);

    const cancelPreviewPlayback = () => {
        if (previewPlaybackTimer == null) {
            return;
        }
        clearTimeout(previewPlaybackTimer);
        previewPlaybackTimer = null;
    };

    const cancelPreviewSettle = () => {
        if (previewSettleTimer == null) {
            return;
        }
        clearTimeout(previewSettleTimer);
        previewSettleTimer = null;
    };

    const markChatPreviewActive = () => {
        cancelPreviewSettle();
        chatPreviewSettled.value = false;
    };

    const resetPreviewPlayback = () => {
        cancelPreviewPlayback();
        cancelPreviewSettle();
        queuedPreviewTokens = [];
        pendingCompletionPayload = null;
        completionPlaybackBudget = 0;
    };

    const schedulePreviewPlayback = () => {
        if (previewPlaybackTimer != null || queuedPreviewTokens.length === 0) {
            return;
        }
        previewPlaybackTimer = setTimeout(() => {
            previewPlaybackTimer = null;
            flushPreviewPlayback();
        }, PREVIEW_PLAYBACK_INTERVAL_MS);
    };

    const flushPreviewPlayback = () => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId();
        if (!streamingAssistantMessageId || findMessageIndex(streamingAssistantMessageId) < 0) {
            resetPreviewPlayback();
            return;
        }

        const catchUp = Math.ceil(queuedPreviewTokens.length / 10);
        const acceleratedBudget = catchUp > 12 ? { maxTokens: catchUp, maxChars: catchUp * 12 } : undefined;
        const budget = pendingCompletionPayload
            ? { maxTokens: completionPlaybackBudget, maxChars: Infinity }
            : acceleratedBudget;
        const delta = consumePreviewPlaybackTokens(queuedPreviewTokens, budget);
        if (delta) {
            chatRun.value = appendMessagePreviewDelta(chatRun.value, delta);
        }

        if (queuedPreviewTokens.length > 0) {
            schedulePreviewPlayback();
            return;
        }

        if (pendingCompletionPayload) {
            const completionPayload = pendingCompletionPayload;
            pendingCompletionPayload = null;
            finishStreamingMessage(completionPayload);
            return;
        }

        schedulePreviewSettle();
    };

    const enqueuePreviewDelta = (delta = '') => {
        const nextTokens = tokenizePreviewDelta(delta);
        if (!nextTokens.length) {
            return;
        }
        markChatPreviewActive();
        queuedPreviewTokens = queuedPreviewTokens.concat(nextTokens);
        if (!getStreamingPreviewText() && previewPlaybackTimer == null) {
            flushPreviewPlayback();
        } else {
            schedulePreviewPlayback();
        }
    };

    const hasPendingPreviewPlayback = () => queuedPreviewTokens.length > 0 || previewPlaybackTimer != null;

    const schedulePreviewSettle = () => {
        if (!chatting.value || hasPendingPreviewPlayback() || !getStreamingPreviewText()) {
            return;
        }
        cancelPreviewSettle();
        previewSettleTimer = setTimeout(() => {
            previewSettleTimer = null;
            if (!chatting.value || hasPendingPreviewPlayback() || !getStreamingPreviewText()) {
                return;
            }
            chatPreviewSettled.value = true;
        }, CHAT_PREVIEW_SETTLE_DELAY_MS);
    };

    const clearStreamingState = ({ resetRuntime = false } = {}) => {
        resetPreviewPlayback();
        chatPreviewSettled.value = false;
        if (resetRuntime) {
            chatRun.value = resetRunRuntime(chatRun.value);
            return;
        }
        chatRun.value = createRunRuntime({
            ...chatRun.value,
            previewText: '',
            previewParts: [],
            meta: {
                ...(chatRun.value.meta || {}),
                messageId: null,
                deltaCount: 0
            }
        });
    };

    const upsertSessionHistory = (source = {}, options = {}) => {
        const normalized = normalizeSessionSummary(source);
        if (!normalized.id) {
            return;
        }

        const {
            ignoreFilter = false,
            removeWhenFiltered = false
        } = options;

        const matchesKeyword = ignoreFilter || matchesSessionKeyword(normalized.title, sessionHistoryKeyword.value);
        if (!matchesKeyword) {
            if (removeWhenFiltered) {
                sessionHistory.value = sessionHistory.value.filter((item) => item.id !== normalized.id);
            }
            return;
        }

        const existing = sessionHistory.value.find((item) => item.id === normalized.id) ?? {};
        sessionHistory.value = sortSessionHistory([
            {
                ...existing,
                ...normalized
            },
            ...sessionHistory.value.filter((item) => item.id !== normalized.id)
        ]);
    };

    const syncActiveSessionHistory = (overrides = {}, options = {}) => {
        if (!sessionId.value) {
            return;
        }
        upsertSessionHistory({
            id: sessionId.value,
            title: overrides.title ?? sessionTitle.value ?? session.value?.title ?? DEFAULT_SESSION_TITLE,
            sceneType: overrides.sceneType ?? currentScene.value ?? session.value?.sceneType,
            status: overrides.status ?? session.value?.status ?? 'ACTIVE',
            targetDraftId: overrides.targetDraftId ?? session.value?.targetDraftId ?? null,
            createTime: overrides.createTime ?? session.value?.createTime ?? '',
            updateTime: overrides.updateTime ?? new Date().toISOString()
        }, options);
    };

    const applyScenePayload = (payload = {}, sourceNotebook = null) => {
        const normalizedNotebook = sourceNotebook ? normalizeNotebook(sourceNotebook) : null;
        notebook.value = normalizedNotebook ?? notebook.value;
        currentScene.value = normalizeSceneType(
            payload.currentScene ?? normalizedNotebook?.currentScene ?? session.value?.sceneType,
            AGENT_SCENE_TYPE.DISCUSS
        );
        nextScene.value = normalizeSceneType(
            payload.nextScene ?? currentScene.value,
            currentScene.value
        );
        draftReadiness.value = normalizeDraftReadiness(
            payload.draftReadiness ?? normalizedNotebook?.draftReadiness,
            draftReadiness.value
        );
        assistantAction.value = normalizeAssistantAction(
            payload.assistantAction ?? normalizedNotebook?.nextSuggestedAction,
            assistantAction.value
        );
        switchReason.value = payload.switchReason ?? switchReason.value ?? '';

        if (session.value) {
            session.value.sceneType = currentScene.value;
        }
        if (notebook.value) {
            notebook.value.currentScene = currentScene.value;
            notebook.value.draftReadiness = draftReadiness.value;
            notebook.value.nextSuggestedAction = assistantAction.value;
        }
    };

    const resetDraftStreamingState = ({ resetRuntime = true } = {}) => {
        if (resetRuntime) {
            draftRun.value = resetRunRuntime(draftRun.value);
            return;
        }
        draftRun.value = createRunRuntime({
            ...draftRun.value,
            artifactBuffer: '',
            artifactPreview: null
        });
    };

    const getStreamingAssistantMessageId = () => chatRun.value.meta?.messageId ?? null;
    const getStreamingPreviewText = () => String(chatRun.value.previewText || '');

    const projectVisibleMessage = (message) => {
        if (!message?.streaming || message.id !== getStreamingAssistantMessageId()) {
            return message;
        }
        return {
            ...message,
            content: getStreamingPreviewText(),
            previewText: getStreamingPreviewText(),
            previewParts: chatRun.value.previewParts
        };
    };

    const beginStreamingAssistantMessage = (messageId, activeSessionId) => {
        resetPreviewPlayback();
        chatPreviewSettled.value = false;
        chatRun.value = startMessageRun(chatRun.value, {
            runId: messageId,
            messageId,
            sessionId: activeSessionId ?? sessionId.value,
            statusText: '正在思考...'
        });
    };

    const finishStreamingMessage = (completionPayload = {}) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId();
        const finalMessage = completionPayload?.finalMessage
            ? normalizeMessage(completionPayload.finalMessage)
            : null;
        if (!streamingAssistantMessageId) {
            chatRun.value = completeMessageRun(chatRun.value, {
                sessionId: completionPayload.sessionId ?? sessionId.value,
                finalMessage,
                statusText: '回复已完成'
            });
            clearStreamingState();
            return;
        }

        const messageIndex = findMessageIndex(streamingAssistantMessageId);
        if (messageIndex >= 0) {
            const current = messages.value[messageIndex];
            const normalized = resolveCompletedStreamingMessage(
                current,
                completionPayload,
                getStreamingPreviewText()
            );

            messages.value[messageIndex] = {
                ...current,
                ...normalized,
                streaming: false
            };
        }
        chatRun.value = completeMessageRun(chatRun.value, {
            sessionId: sessionId.value,
            finalMessage,
            statusText: '回复已完成'
        });
        clearStreamingState();
    };

    const discardStreamingMessage = (errorMessage = '') => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId();
        if (!streamingAssistantMessageId) {
            chatRun.value = failMessageRun(chatRun.value, errorMessage);
            clearStreamingState();
            return;
        }

        const messageIndex = findMessageIndex(streamingAssistantMessageId);
        if (messageIndex >= 0) {
            const current = messages.value[messageIndex];
            const previewText = getStreamingPreviewText();
            if (!current.content && !previewText) {
                messages.value.splice(messageIndex, 1);
            } else {
                messages.value[messageIndex] = {
                    ...current,
                    content: current.content || previewText,
                    streaming: false
                };
            }
        }
        chatRun.value = failMessageRun(chatRun.value, errorMessage);
        clearStreamingState();
    };

    const stopStreamingMessage = (statusText = '已停止回复，你可以修改后重新发送') => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId();
        if (streamingAssistantMessageId) {
            const messageIndex = findMessageIndex(streamingAssistantMessageId);
            if (messageIndex >= 0) {
                messages.value.splice(messageIndex, 1);
            }
        }
        chatRun.value = stopMessageRun(chatRun.value, statusText);
        clearStreamingState();
    };

    // WebSocket setup
    const applyWritingNotebook = (next) => {
        if (!next || next.planVersion < (writingNotebook.value?.planVersion ?? 0)) return;
        if (writingNotebook.value?.mode === 'WRITING' && next.mode !== 'WRITING') return;
        writingNotebook.value = next;
    };


    const resolveAgentSocketUrl = () => {
        const wsUrl = formatWsUrl(API_CONFIG.baseURL);
        return `${wsUrl}/api/agent/ws`;
    };

    const connectWebSocket = () => {
        if (socketService) return socketService;

        closingSocket = false;
        socketService = new SocketService(resolveAgentSocketUrl(), getAccessToken());
        const chatEventMatches = (payload) => (payload.sessionId == null || payload.sessionId === sessionId.value)
            && matchesRunRequest(chatRun.value, payload);
        const draftEventMatches = (payload) => payload.sessionId === sessionId.value
            && matchesRunRequest(draftRun.value, payload);
        const providerLabel = (payload) => modelPreferences.providers.find(provider => provider.id === payload.providerId)?.label
            || payload.providerId;

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_STARTED, (payload = {}) => {
            if (!chatEventMatches(payload)) return;
            console.log('[Agent Studio] Message started:', payload);
            chatRun.value = startMessageRun(chatRun.value, {
                runId: chatRun.value.runId ?? getStreamingAssistantMessageId(),
                messageId: getStreamingAssistantMessageId(),
                sessionId: payload.sessionId ?? sessionId.value,
                statusText: payload.statusText || '正在思考...'
            });
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_STATUS, (payload = {}) => {
            if (!chatEventMatches(payload) || interruptingChat.value) return;
            chatRun.value = applyModelDispatch(chatRun.value, payload, providerLabel(payload));
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_DELTA, (payload = {}) => {
            if (!chatEventMatches(payload)) return;
            const streamingAssistantMessageId = getStreamingAssistantMessageId();
            if (!streamingAssistantMessageId || typeof payload.delta !== 'string') return;
            const messageIndex = findMessageIndex(streamingAssistantMessageId);
            if (messageIndex < 0) return;

            enqueuePreviewDelta(payload.delta);
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_COMPLETED, (payload = {}) => {
            if (!chatEventMatches(payload)) return;
            console.log('[Agent Studio] Message completed:', {
                newTime: new Date().toISOString(),
                currentScene: payload.currentScene,
                nextScene: payload.nextScene,
                previewMode: payload.telemetry?.previewMode,
                deltaCount: payload.telemetry?.deltaCount,
                firstDeltaLatencyMs: payload.telemetry?.firstDeltaLatencyMs,
                previewLength: payload.previewText?.length || 0
            });
            interruptingChat.value = false;
            if (payload.sessionId === sessionId.value) applyWritingNotebook(payload.writingNotebook);
            if (!payload.directReply) applyScenePayload(payload);
            if (hasPendingPreviewPlayback()) {
                pendingCompletionPayload = payload;
                completionPlaybackBudget = Math.max(2, Math.ceil(queuedPreviewTokens.length / 6));
                schedulePreviewPlayback();
            } else {
                finishStreamingMessage(payload);
            }
            syncActiveSessionHistory({
                sceneType: payload.directReply ? currentScene.value : payload.currentScene ?? currentScene.value,
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_FAILED, (payload = {}) => {
            if (!chatEventMatches(payload)) return;
            console.error('[Agent Studio] Message failed:', payload.message);
            interruptingChat.value = false;
            discardStreamingMessage(payload.message || '发送失败,请稍后重试');
            notify.error(payload.message || '发送失败,请稍后重试');
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_STOPPED, (payload = {}) => {
            if (!chatEventMatches(payload) || !chatting.value) return;
            console.log('[Agent Studio] Message stopped:', payload.statusText);
            interruptingChat.value = false;
            stopStreamingMessage(payload.statusText || '已停止回复，你可以修改后重新发送');
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_STOP_FAILED, (payload = {}) => {
            if (!chatEventMatches(payload) || !chatting.value) return;
            interruptingChat.value = false;
            notify.error(payload.message || '暂时无法确认停止回复，请重试');
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_STARTED, (payload = {}) => {
            if (!draftEventMatches(payload) || interruptingDraft.value) return;
            console.log('[Agent Studio] Artifact generation started:', payload);
            draftRun.value = startArtifactRun(draftRun.value, {
                runId: draftRun.value.runId ?? payload.sessionId ?? sessionId.value,
                sessionId: payload.sessionId ?? sessionId.value,
                source: 'agent-studio',
                statusText: payload.statusText || '正在整理会话上下文...'
            });
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_STATUS, (payload = {}) => {
            if (!draftEventMatches(payload) || interruptingDraft.value) return;
            if (payload.phase) {
                draftRun.value = applyModelDispatch(draftRun.value, payload, providerLabel(payload));
                return;
            }
            console.log('[Agent Studio] Artifact status update:', payload.statusText);
            draftRun.value = updateArtifactStatus(
                generatingDraft.value
                    ? draftRun.value
                    : startArtifactRun(draftRun.value, {
                        runId: payload.sessionId ?? sessionId.value,
                        sessionId: payload.sessionId ?? sessionId.value,
                        source: 'agent-studio'
                    }),
                payload.statusText || draftStreamingStatusText.value || '正在生成首稿内容...'
            );
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_DELTA, (payload = {}) => {
            if (!draftEventMatches(payload) || typeof payload.chunk !== 'string' || !payload.chunk) {
                return;
            }
            console.log('[Agent Studio] Artifact delta received:', { 
                chunkLength: payload.chunk.length,
                preview: payload.chunk.substring(0, 50),
                totalBufferLength: draftRun.value.artifactBuffer?.length || 0
            });
            draftRun.value = appendArtifactDelta(draftRun.value, {
                chunk: payload.chunk,
                statusText: draftStreamingStatusText.value || '正在生成首稿内容...',
                buildPreview: buildStreamingDraftPreview
            });
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_COMPLETED, (payload = {}) => {
            if (!draftEventMatches(payload)) return;
            interruptingDraft.value = false;
            console.log('[Agent Studio] Artifact generation completed:', { draftId: payload.finalArtifact?.draftId, versionNo: payload.finalArtifact?.versionNo });
            draft.value = normalizeAgentDraft(payload.finalArtifact || {});
            resetDraftRevision();
            draftRun.value = completeArtifactRun(draftRun.value, {
                sessionId: payload.sessionId ?? sessionId.value,
                artifactPreview: draftRun.value.artifactPreview,
                finalArtifact: draft.value,
                statusText: '首稿已生成'
            });
            resetDraftStreamingState({ resetRuntime: false });
        
            if (session.value) {
                session.value.targetDraftId = draft.value?.draftId ?? null;
            }
            if (draft.value?.draftId) {
                applyWritingNotebook({ ...writingNotebook.value, mode: 'WRITING' });
            }
            applyScenePayload(payload, notebook.value ? {
                ...notebook.value,
                currentScene: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                draftReadiness: payload.draftReadiness ?? AGENT_DRAFT_READINESS.READY,
                nextSuggestedAction: payload.assistantAction ?? AGENT_ASSISTANT_ACTION.EDIT_DRAFT
            } : {
                currentScene: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                draftReadiness: payload.draftReadiness ?? AGENT_DRAFT_READINESS.READY,
                nextSuggestedAction: payload.assistantAction ?? AGENT_ASSISTANT_ACTION.EDIT_DRAFT
            });
        
            if (activeDraftApproval?.sessionId === sessionId.value) {
                const { approvalId } = activeDraftApproval;
                activeDraftApproval = null;
                void sendMessage('', approvalId);
            }
        
            syncActiveSessionHistory({
                sceneType: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                targetDraftId: draft.value?.draftId ?? null,
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });
        
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_FAILED, (payload = {}) => {
            if (!draftEventMatches(payload)) return;
            interruptingDraft.value = false;
            console.error('[Agent Studio] Artifact generation failed:', payload.message);
            draftRun.value = failArtifactRun(draftRun.value, payload.message || '生成草稿失败,请稍后重试');
            resetDraftStreamingState({ resetRuntime: false });
            notify.error(payload.message || '生成草稿失败,请稍后重试');
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_STOPPED, (payload = {}) => {
            if (!draftEventMatches(payload) || !generatingDraft.value) return;
            interruptingDraft.value = false;
            draftRun.value = stopArtifactRun(draftRun.value, payload.statusText || '已停止生成');
            resetDraftStreamingState({ resetRuntime: false });
        });

        socketService.on(AGENT_RUNTIME_EVENT.ARTIFACT_STOP_FAILED, (payload = {}) => {
            if (!draftEventMatches(payload) || !generatingDraft.value) return;
            interruptingDraft.value = false;
            notify.error(payload.message || '暂时无法确认停止生成，请重试');
        });

        socketService.onClose(() => {
            console.log('[Agent Studio] WebSocket connection closed');
            interruptingChat.value = false;
            interruptingDraft.value = false;
            if (closingSocket) return;
            if (chatting.value) {
                discardStreamingMessage();
                notify.error('Agent 连接已断开,请重试');
            }
            if (generatingDraft.value) {
                draftRun.value = failArtifactRun(draftRun.value, 'Agent 连接已断开,首稿生成已中断');
                resetDraftStreamingState({ resetRuntime: false });
                notify.error('Agent 连接已断开,首稿生成已中断');
            }
        });

        socketService.onError((error) => {
            console.error('Agent WebSocket error:', error);
        });

        socketService.connect();
        return socketService;
    };

    const ensureSocketReady = async (timeoutMs = 5000) => {
        const service = connectWebSocket();
        if (service.isConnected()) return service;
        if (socketReadyPromise) return socketReadyPromise;

        socketReadyPromise = new Promise((resolve, reject) => {
            const startedAt = Date.now();
            const timer = setInterval(() => {
                if (service.isConnected()) {
                    clearInterval(timer);
                    socketReadyPromise = null;
                    resolve(service);
                    return;
                }

                const readyState = service?.socket?.readyState;
                if (readyState === WebSocket.CLOSING || readyState === WebSocket.CLOSED) {
                    clearInterval(timer);
                    socketReadyPromise = null;
                    reject(new Error('Agent WebSocket handshake failed'));
                    return;
                }

                if (Date.now() - startedAt >= timeoutMs) {
                    clearInterval(timer);
                    socketReadyPromise = null;
                    reject(new Error('Agent WebSocket connect timeout'));
                }
            }, 100);
        });
        return socketReadyPromise;
    };

    const disconnectWebSocket = () => {
        sessionRequest += 1;
        loadingSession.value = false;
        messageDrafts.delete(null);
        closingSocket = true;
        socketReadyPromise = null;
        clearStreamingState({ resetRuntime: true });
        if (socketService) {
            socketService.close();
            socketService = null;
        }
        resetDraftStreamingState();
    };

    const resetDraftRevision = () => {
        draftRevisionRequest = null;
        optimizingDraft.value = false;
        adoptingCandidate.value = false;
        candidateDraft.value = null;
        projectCandidate.value = null;
        projectCandidatePhase.value = null;
        projectCandidateError.value = '';
        draftReview.value = null;
        draftRepair.value = null;
        draftReviewPhase.value = null;
        draftReviewError.value = '';
        draftFactProposal.value = null;
        draftFactProposalLoading.value = false;
        draftFactProposalError.value = '';
    };

    // Actions
    const resetStudioState = () => {
        sessionRequest += 1;
        loadingSession.value = false;
        session.value = null;
        sessionId.value = null;
        sessionTitle.value = DEFAULT_SESSION_TITLE;
        messages.value = [];
        notebook.value = null;
        writingNotebook.value = null;
        currentScene.value = AGENT_SCENE_TYPE.DISCUSS;
        nextScene.value = AGENT_SCENE_TYPE.DISCUSS;
        draftReadiness.value = AGENT_DRAFT_READINESS.NOT_READY;
        assistantAction.value = AGENT_ASSISTANT_ACTION.ASK;
        switchReason.value = '';
        draft.value = null;
        resetDraftRevision();
        interruptingChat.value = false;
        clearStreamingState({ resetRuntime: true });
        resetDraftStreamingState();
    };

    const fetchSessionHistory = async ({ reset = false, keyword = sessionHistoryKeyword.value } = {}) => {
        if (!reset && (!hasMoreSessionHistory.value || sessionHistoryLoading.value || sessionHistoryLoadingMore.value)) {
            return;
        }

        const normalizedKeyword = String(keyword || '').trim();
        const nextPageNo = reset ? 1 : sessionHistoryPageNo.value + 1;
        const requestSerial = ++sessionHistoryRequestSerial;

        if (reset) {
            sessionHistoryLoadingMore.value = false;
            sessionHistoryLoading.value = true;
            sessionHistoryKeyword.value = normalizedKeyword;
        } else {
            sessionHistoryLoadingMore.value = true;
        }

        try {
            const response = await getAgentSessionPage(nextPageNo, sessionHistoryPageSize.value, normalizedKeyword);
            if (requestSerial !== sessionHistoryRequestSerial || response === null) {
                return;
            }

            const nextRecords = Array.isArray(response?.list)
                ? response.list.map(normalizeSessionSummary)
                : [];

            sessionHistory.value = reset
                ? sortSessionHistory(nextRecords)
                : mergeSessionHistory(sessionHistory.value, nextRecords);
            sessionHistoryTotal.value = Number(response?.total ?? sessionHistory.value.length);
            sessionHistoryPageNo.value = nextPageNo;
        } catch (error) {
            console.error('Failed to fetch agent session history:', error);
            notify.error('查询历史会话失败，请稍后重试');
        } finally {
            if (requestSerial === sessionHistoryRequestSerial) {
                if (reset) {
                    sessionHistoryLoading.value = false;
                } else {
                    sessionHistoryLoadingMore.value = false;
                }
            }
        }
    };

    const refreshSessionHistory = async (keyword = sessionHistoryKeyword.value) => {
        sessionHistoryPageNo.value = 0;
        sessionHistoryTotal.value = 0;
        await fetchSessionHistory({
            reset: true,
            keyword
        });
    };

    const loadMoreSessionHistory = async () => {
        await fetchSessionHistory();
    };

    const removeSession = async (targetSessionId) => {
        if (deletingSessionId.value || loadingSession.value) return;
        if (targetSessionId === sessionId.value && (chatting.value || generatingDraft.value)) {
            notify.warning('请先结束当前生成，再删除会话');
            return;
        }

        deletingSessionId.value = targetSessionId;
        try {
            await deleteAgentSession(targetSessionId);
            messageDrafts.delete(targetSessionId);
            sessionHistory.value = sessionHistory.value.filter((item) => item.id !== targetSessionId);
            if (Number(router.currentRoute.value.params.sessionId) === targetSessionId) {
                await router.replace({ name: 'AgentStudio' });
            }
            await refreshSessionHistory();
            notify.success('会话已删除');
        } finally {
            deletingSessionId.value = null;
        }
    };

    const openSessionHistory = async (target) => {
        const targetSessionId = Number(target?.id ?? target);
        if (!targetSessionId || targetSessionId === deletingSessionId.value) {
            return;
        }
        if (targetSessionId === sessionId.value) {
            if (!loadingSession.value && !session.value) await hydrateSession(targetSessionId);
            return;
        }
        if (creatingSession.value || chatting.value || generatingDraft.value) {
            notify.warning('当前流程尚未完成，请稍后再切换会话');
            return;
        }
        await router.push({
            name: 'AgentStudio',
            params: { sessionId: targetSessionId }
        });
    };

    const hydrateSession = async (id) => {
        if (!id) {
            resetStudioState();
            return;
        }

        if (id !== sessionId.value) {
            resetStudioState();
            sessionId.value = id;
        }
        const request = ++sessionRequest;
        loadingSession.value = true;
        try {
            const detail = await getAgentSessionDetail(id);
            if (request !== sessionRequest) return;
            session.value = detail.session || null;
            sessionTitle.value = detail.session?.title || DEFAULT_SESSION_TITLE;
            messages.value = Array.isArray(detail.messages)
                ? detail.messages.map(normalizeMessage)
                : [];
            notebook.value = detail.notebook ? normalizeNotebook(detail.notebook) : null;
            writingNotebook.value = detail.writingNotebook ?? null;
            draft.value = detail.draft ? normalizeAgentDraft(detail.draft) : null;
            resetDraftRevision();
            clearStreamingState({ resetRuntime: true });
            resetDraftStreamingState();
            applyScenePayload({
                currentScene: detail.notebook?.currentScene ?? detail.session?.sceneType,
                nextScene: detail.notebook?.currentScene ?? detail.session?.sceneType,
                draftReadiness: detail.notebook?.draftReadiness,
                assistantAction: detail.notebook?.nextSuggestedAction
            }, detail.notebook ?? null);
        } catch (error) {
            if (request !== sessionRequest) return;
            console.error('Failed to hydrate agent session:', error);
            notify.error('恢复会话失败，请稍后重试');
        } finally {
            if (request === sessionRequest) loadingSession.value = false;
        }
    };

    const ensureSession = async (seedMessage = '') => {
        if (sessionId.value) return sessionId.value;
        if (creatingSession.value) return null;

        const request = sessionRequest;
        creatingSession.value = true;
        try {
            const seedTitle = Array.from(seedMessage.trim().replace(/\s+/g, ' ')).slice(0, 20).join('');
            const title = sessionHeading.value || seedTitle || DEFAULT_SESSION_TITLE;
            const response = await createAgentSession({
                sceneType: AGENT_SCENE_TYPE.DISCUSS,
                title
            });
            if (request !== sessionRequest) return null;
            const now = new Date().toISOString();
            const newMessageDraft = messageDrafts.get(null);
            if (newMessageDraft) {
                messageDrafts.set(response.sessionId, newMessageDraft);
                messageDrafts.delete(null);
            }
            sessionId.value = response.sessionId;
            session.value = {
                id: response.sessionId,
                title,
                sceneType: AGENT_SCENE_TYPE.DISCUSS,
                status: 'ACTIVE',
                targetDraftId: null,
                createTime: now,
                updateTime: now
            };
            sessionTitle.value = title;
            writingNotebook.value = { mode: 'CHAT', planVersion: 0, plan: null };
            notebook.value = normalizeNotebook({
                goal: title,
                currentScene: AGENT_SCENE_TYPE.DISCUSS,
                draftReadiness: AGENT_DRAFT_READINESS.NOT_READY,
                nextSuggestedAction: AGENT_ASSISTANT_ACTION.ASK
            });
            applyScenePayload({
                currentScene: AGENT_SCENE_TYPE.DISCUSS,
                nextScene: AGENT_SCENE_TYPE.DISCUSS,
                draftReadiness: AGENT_DRAFT_READINESS.NOT_READY,
                assistantAction: AGENT_ASSISTANT_ACTION.ASK,
                switchReason: ''
            }, notebook.value);
            syncActiveSessionHistory({
                title,
                sceneType: AGENT_SCENE_TYPE.DISCUSS,
                createTime: now,
                updateTime: now
            }, {
                removeWhenFiltered: true
            });
            await router.replace({
                name: 'AgentStudio',
                params: { sessionId: response.sessionId }
            });
            return response.sessionId;
        } finally {
            creatingSession.value = false;
        }
    };

    const openFreshSession = async () => {
        if (creatingSession.value || chatting.value || generatingDraft.value) {
            notify.warning('当前生成流程尚未完成，请稍后再新建会话');
            return;
        }
        messageDrafts.delete(null);
        await router.push({ name: 'AgentStudio' });
    };

    const sendMessage = async (content, toolResultApprovalId) => {
        if (loadingSession.value || (!content && !toolResultApprovalId)
            || (deletingSessionId.value && deletingSessionId.value === sessionId.value)) return false;
        if (!toolResultApprovalId && hasPendingInteractiveForm.value) {
            notify.warning('请先完成当前问题卡片');
            return false;
        }

        console.log('[Agent Studio] Sending message:', { sessionId: sessionId.value, contentLength: content.length });
        const request = sessionRequest;
        let userMessageId;
        let assistantMessageId;
        try {
            const currentSessionId = await ensureSession(content);
            if (!currentSessionId || request !== sessionRequest) return false;
            const service = await ensureSocketReady();
            if (request !== sessionRequest || currentSessionId !== sessionId.value || deletingSessionId.value === currentSessionId) return false;

            if (!toolResultApprovalId) {
                userMessageId = `user-${Date.now()}`;
                messages.value.push(normalizeMessage({
                    id: userMessageId,
                    role: 'USER',
                    messageType: AGENT_MESSAGE_TYPE.TEXT,
                    content
                }));
            }
            assistantMessageId = `assistant-${createRequestId()}`;
            beginStreamingAssistantMessage(assistantMessageId, currentSessionId);
            messages.value.push(normalizeMessage({
                id: assistantMessageId,
                role: 'ASSISTANT',
                messageType: AGENT_MESSAGE_TYPE.TEXT,
                content: '',
                streaming: true
            }));

            const sent = service.send(AGENT_RUNTIME_COMMAND.MESSAGE_CREATE, {
                sessionId: currentSessionId,
                requestId: assistantMessageId,
                modelSelection: modelPreferences.requestSelection,
                ...(toolResultApprovalId ? { toolResultApprovalId } : { content })
            });
            console.log('[Agent Studio] Message sent successfully:', sent);
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            syncActiveSessionHistory({
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });

            return true;
        } catch (error) {
            if (request !== sessionRequest) return false;
            console.error('[Agent Studio] Failed to send agent message:', error);
            if (assistantMessageId) discardStreamingMessage();
            if (userMessageId) {
                const index = findMessageIndex(userMessageId);
                if (index >= 0) messages.value.splice(index, 1);
            }
            notify.error('发送失败，请稍后重试');
            return false;
        }
    };

    const submitMessageDraft = async () => {
        const draft = activeMessageDraft.value;
        const content = draft?.text;
        if (!content?.trim() || draft.sending || chatting.value || interruptingChat.value) return;

        draft.sending = true;
        try {
            const sent = await sendMessage(content);
            if (sent && draft.text === content) draft.text = '';
        } finally {
            draft.sending = false;
        }
    };

    const interruptChat = async () => {
        if (!chatting.value || interruptingChat.value) {
            return false;
        }
        if (!sessionId.value) {
            return false;
        }

        interruptingChat.value = true;
        try {
            const service = await ensureSocketReady();
            const sent = service.send(AGENT_RUNTIME_COMMAND.MESSAGE_STOP, {
                sessionId: sessionId.value,
                requestId: chatRun.value.runId
            });
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            return true;
        } catch (error) {
            interruptingChat.value = false;
            console.error('[Agent Studio] Failed to interrupt agent message:', error);
            notify.error('停止回复失败,请稍后重试');
            return false;
        }
    };

    const startDraftGeneration = async (request) => {
        const { sessionId: targetSessionId } = request;
        if (generatingDraft.value || targetSessionId !== sessionId.value
            || deletingSessionId.value === targetSessionId) return false;
        const sessionAtStart = sessionRequest;
        const requestId = createRequestId();
        const modelSelection = modelPreferences.requestSelection;
        draftRun.value = startArtifactRun(draftRun.value, {
            runId: requestId,
            sessionId: targetSessionId,
            source: 'agent-studio',
            statusText: '正在准备成文'
        });
        activeDraftApproval = request.approvalId ? { sessionId: targetSessionId, approvalId: request.approvalId } : null;
        try {
            const socket = await ensureSocketReady();
            if (sessionAtStart !== sessionRequest || deletingSessionId.value === targetSessionId
                || draftRun.value.runId !== requestId || interruptingDraft.value || !generatingDraft.value) return false;
            if (!socket.send(AGENT_RUNTIME_COMMAND.ARTIFACT_GENERATE, { ...request, requestId, modelSelection })) {
                throw new Error('生成通道未连接，请重试');
            }
            return true;
        } catch (error) {
            if (sessionAtStart === sessionRequest) {
                draftRun.value = failArtifactRun(draftRun.value, error.message || '首稿生成启动失败');
                resetDraftStreamingState({ resetRuntime: false });
            }
            throw error;
        }
    };

    const interruptDraft = async () => {
        if (!generatingDraft.value || interruptingDraft.value) return false;
        const requestId = draftRun.value.runId;
        const targetSessionId = sessionId.value;
        interruptingDraft.value = true;
        try {
            const socket = await ensureSocketReady();
            if (draftRun.value.runId !== requestId || sessionId.value !== targetSessionId) return false;
            if (socket.send(AGENT_RUNTIME_COMMAND.ARTIFACT_STOP, { sessionId: targetSessionId, requestId })) return true;
            throw new Error('生成通道未连接');
        } catch (error) {
            interruptingDraft.value = false;
            notify.error(error.message || '停止生成失败，请稍后重试');
            return false;
        }
    };

    const decideWorkspaceTool = async (proposal, approved, files, finalConfirmation = false) => {
        const currentSessionId = sessionId.value;
        if (!currentSessionId || proposal.sessionId !== currentSessionId || loadingSession.value
            || deletingSessionId.value === currentSessionId) return false;
        const request = sessionRequest;
        const result = await decideAgentTool({ sessionId: currentSessionId, approvalId: proposal.approvalId, approved, finalConfirmation,
            ...(files?.length ? { files } : {}) });
        if (request !== sessionRequest || deletingSessionId.value === currentSessionId) return false;
        if (!approved) return true;
        if (result?.requiresSecondConfirmation) return result;
        if (proposal.tool !== 'start_article_draft') {
            if (['save_writing_plan', 'read_writing_plan', 'update_writing_plan'].includes(proposal.tool)
                && typeof result?.modelResult?.markdown === 'string') {
                openPlanDocument.value = { ...result.modelResult, sessionId: currentSessionId };
            }
            await sendMessage('', proposal.approvalId);
            if (result?.editorDraft?.articleId && request === sessionRequest) {
                await router.push({ name: 'Edit', params: { id: result.editorDraft.articleId }, query: { sessionId: currentSessionId } });
            }
            return true;
        }
        if (result?.sessionId !== currentSessionId || result.approvalId !== proposal.approvalId) {
            throw new Error('未能准备本次首稿生成');
        }

        return startDraftGeneration({ sessionId: currentSessionId, approvalId: result.approvalId });
    };

    const optimizeCurrentDraft = async (instruction, editMode = 'POLISH') => {
        const editingSession = sessionId.value;
        const base = draft.value;
        if (!editingSession || !base?.draftId || !base.versionNo || writingNotebook.value?.mode !== 'WRITING') {
            notify.warning('请先打开写作状态下的草稿');
            return;
        }
        if (!instruction?.trim() || revisingDraft.value) return;

        const revision = Symbol();
        draftRevisionRequest = revision;
        optimizingDraft.value = true;
        try {
            const response = await optimizeAgentDraft({
                sessionId: editingSession,
                draftId: base.draftId,
                baseVersionNo: base.versionNo,
                editMode,
                instruction: instruction.trim()
            });
            if (draftRevisionRequest !== revision || sessionId.value !== editingSession || draft.value?.draftId !== response.draftId
                || draft.value?.versionNo !== response.baseVersionNo) return;

            candidateDraft.value = normalizeAgentDraft(response);
            notify.success('候选版本已生成');
        } catch (error) {
            if (draftRevisionRequest === revision) {
                notify.error(error?.message || '生成候选版本失败，请稍后重试');
            }
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                optimizingDraft.value = false;
            }
        }
    };

    const runDraftReview = async ({ evidence, target, replacement, archiveForBook = false }) => {
        const editingSession = sessionId.value;
        const base = draft.value;
        if (!editingSession || !base?.draftId || !base.versionNo || !base.content
            || writingNotebook.value?.mode !== 'WRITING' || revisingDraft.value) return;

        const repairing = Boolean(target);
        const snapshot = draftReview.value;
        if (repairing && (snapshot?.report.draftId !== base.draftId || snapshot.report.baseVersionNo !== base.versionNo
            || !snapshot.report.findings.includes(target) || !replacement?.trim() || replacement === target.claim
            || !['MISSING', 'INSUFFICIENT'].includes(target.status)
            || base.content.slice(target.startOffset, target.endOffset) !== target.claim)) {
            draftReviewError.value = '修复位置或基准版本已变化，请重新审稿。';
            return;
        }

        const revision = Symbol();
        draftRevisionRequest = revision;
        draftReviewPhase.value = repairing ? 'repairing' : 'reviewing';
        draftReviewError.value = '';
        const stillActive = () => draftRevisionRequest === revision && sessionId.value === editingSession && draft.value === base;
        const payload = { sessionId: editingSession, draftId: base.draftId, baseVersionNo: base.versionNo };
        try {
            const sources = repairing ? snapshot.evidence : evidence.map(source => ({ ...source }));
            const response = repairing
                ? await repairAgentDraft({ ...payload, target, replacement, evidence: sources,
                    evidenceFingerprint: snapshot.report.evidenceFingerprint })
                : await reviewAgentDraft({ ...payload, evidence: sources, ...(archiveForBook ? { archiveForBook } : {}) });
            if (!stillActive()) return;
            if (response?.draftId !== base.draftId || response.baseVersionNo !== base.versionNo) {
                throw new Error('返回结果与当前草稿版本不符，请重新审稿。');
            }

            if (repairing) {
                draftRepair.value = response;
                if (response.status === 'VERIFIED' && response.candidateVersionNo) {
                    candidateDraft.value = normalizeAgentDraft({ ...response, title: base.title, summary: base.summary });
                }
            } else {
                draftReview.value = { report: response, evidence: sources, archiveForBook };
                draftRepair.value = null;
            }
        } catch (error) {
            if (stillActive()) draftReviewError.value = error?.message || '处理失败，请稍后重试。';
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                draftReviewPhase.value = null;
            }
        }
    };

    const reviewCurrentDraft = (evidence = [], archiveForBook = false) => runDraftReview({ evidence, archiveForBook });
    const repairDraftFinding = (target, replacement) => runDraftReview({ target, replacement });

    const proposeCurrentDraftFacts = async (catalogue) => {
        const editingSession = sessionId.value;
        const base = draft.value;
        if (!editingSession || !base?.draftId || !base.versionNo || !base.content?.trim() || !catalogue?.length
            || writingNotebook.value?.mode !== 'WRITING' || loadingSession.value || revisingDraft.value) return;

        const revision = Symbol();
        draftRevisionRequest = revision;
        draftFactProposalLoading.value = true;
        draftFactProposal.value = null;
        draftFactProposalError.value = '';
        const snapshot = catalogue.map(fact => ({ ...fact }));
        const stillActive = () => draftRevisionRequest === revision && sessionId.value === editingSession && draft.value === base;
        try {
            const report = await proposeAgentDraftFacts({
                sessionId: editingSession, draftId: base.draftId, baseVersionNo: base.versionNo, catalogue: snapshot
            });
            if (!stillActive()) return;
            if (report?.draftId !== base.draftId || report.versionNo !== base.versionNo) {
                throw new Error('返回的标注与当前草稿版本不符，请重新提议。');
            }
            if (!Array.isArray(report.proposals) || !Array.isArray(report.rejected)
                || !report.proposals.every(item => item?.versionNo === base.versionNo && typeof item.quote === 'string' && item.quote.trim()
                    && Number.isInteger(item.startOffset) && Number.isInteger(item.endOffset)
                    && item.startOffset >= 0 && item.endOffset > item.startOffset && item.endOffset <= base.content.length
                    && base.content.slice(item.startOffset, item.endOffset) === item.quote)) {
                throw new Error('返回的标注无法在当前正文定位，请重新提议。');
            }
            draftFactProposal.value = { report, catalogue: snapshot };
        } catch (error) {
            if (stillActive()) draftFactProposalError.value = error?.message || '提议标注失败，请稍后重试。';
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                draftFactProposalLoading.value = false;
            }
        }
    };

    const prepareProjectCandidate = async (project) => {
        const editingSession = sessionId.value;
        const base = draft.value;
        if (!editingSession || !base?.draftId || !base.versionNo || writingNotebook.value?.mode !== 'WRITING'
            || loadingSession.value || revisingDraft.value) return;

        const revision = Symbol();
        draftRevisionRequest = revision;
        projectCandidatePhase.value = 'preparing';
        projectCandidate.value = null;
        projectCandidateError.value = '';
        const stillActive = () => draftRevisionRequest === revision && sessionId.value === editingSession && draft.value === base;
        try {
            const response = await prepareProjectCandidateRequest({
                sessionId: editingSession, draftId: base.draftId, baseVersionNo: base.versionNo, project
            });
            if (!stillActive()) return;
            if (!response?.preview?.collection?.status || (response.confirmationId && !response.preview.candidate?.content)) {
                throw new Error('候选预览返回不完整，请重新准备。');
            }
            projectCandidate.value = { ...response, sessionId: editingSession, draftId: base.draftId, baseVersionNo: base.versionNo };
        } catch (error) {
            if (stillActive()) projectCandidateError.value = error?.message || '准备候选失败，请重试。';
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                projectCandidatePhase.value = null;
            }
        }
    };

    const cancelProjectCandidate = () => {
        if (projectCandidatePhase.value === 'confirming') return;
        // 准备请求只读。关闭后忽略在途回执，防止它重新打开旧会话的确认。
        if (projectCandidatePhase.value === 'preparing') {
            draftRevisionRequest = null;
            projectCandidatePhase.value = null;
        }
        projectCandidate.value = null;
        projectCandidateError.value = '';
    };

    const confirmProjectCandidate = async () => {
        const pending = projectCandidate.value;
        const base = draft.value;
        if (revisingDraft.value || !pending?.confirmationId || loadingSession.value) return;
        if (pending.sessionId !== sessionId.value || pending.draftId !== base?.draftId
            || pending.baseVersionNo !== base.versionNo || writingNotebook.value?.mode !== 'WRITING') {
            projectCandidateError.value = '草稿版本已变化，请重新准备候选。';
            return;
        }

        const revision = Symbol();
        draftRevisionRequest = revision;
        projectCandidatePhase.value = 'confirming';
        projectCandidateError.value = '';
        const stillActive = () => draftRevisionRequest === revision && sessionId.value === pending.sessionId
            && draft.value === base && projectCandidate.value === pending;
        try {
            const response = await confirmProjectCandidateRequest({
                sessionId: pending.sessionId, confirmationId: pending.confirmationId
            });
            if (!stillActive()) return;
            if (response?.draftId !== pending.draftId || response.baseVersionNo !== pending.baseVersionNo
                || !Number.isInteger(response.candidateVersionNo) || response.candidateVersionNo <= base.versionNo) {
                throw new Error('确认回执与当前草稿不符，请重新准备。');
            }

            candidateDraft.value = normalizeAgentDraft({ ...pending.preview.candidate, ...response });
            projectCandidate.value = null;
            return candidateDraft.value;
        } catch (error) {
            if (stillActive()) projectCandidateError.value = error?.message || '确认保存失败，请重试。';
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                projectCandidatePhase.value = null;
            }
        }
    };

    const adoptCandidateVersion = async () => {
        const editingSession = sessionId.value;
        const candidate = candidateDraft.value;
        const base = draft.value;
        if (!editingSession || !candidate?.versionNo || !base?.draftId || base.versionNo !== candidate.baseVersionNo) {
            notify.warning('候选的基准版本已变化，请重新修改');
            return;
        }
        if (revisingDraft.value) return;

        const revision = Symbol();
        draftRevisionRequest = revision;
        adoptingCandidate.value = true;
        try {
            await adoptAgentDraftVersion({
                sessionId: editingSession,
                draftId: base.draftId,
                versionNo: candidate.versionNo,
                baseVersionNo: candidate.baseVersionNo
            });
            if (draftRevisionRequest !== revision || sessionId.value !== editingSession || draft.value !== base) return;

            draft.value = { ...candidate };
            candidateDraft.value = null;
            draftFactProposal.value = null;
            draftFactProposalError.value = '';
            notify.success('已应用新版本');
        } catch (error) {
            if (draftRevisionRequest === revision) {
                notify.error(error?.message || '应用候选版本失败，请稍后重试');
            }
        } finally {
            if (draftRevisionRequest === revision) {
                draftRevisionRequest = null;
                adoptingCandidate.value = false;
            }
        }
    };
    
    const rejectCandidateVersion = () => {
        if (revisingDraft.value) return;
        candidateDraft.value = null; // Reverts UI to active draft
        notify.info('已撤销候选版本');
    };

    const importDraftToEditor = async () => {
        const finalDraft = candidateDraft.value || draft.value;
        if (!finalDraft?.content) {
            notify.warning('请先生成一个草稿版本');
            return;
        }

        if (!finalDraft.articleId) {
            notify.warning('草稿尚未关联文章');
            return;
        }
        await router.push({ name: 'Edit', params: { id: finalDraft.articleId }, query: { sessionId: sessionId.value } });
    };

    const submitInteractiveForm = async (message, answersMap = {}) => {
        if (!message?.payload?.formId) {
            notify.error('当前问题卡片数据无效');
            return;
        }
        if (chatting.value) {
            notify.warning('当前回复尚未完成,请稍后重试');
            return;
        }
    
        const interactionResponse = buildInteractionResponsePayload(message.payload, answersMap);
        if (!interactionResponse?.answers?.length) {
            notify.warning('请至少完成一个问题');
            return;
        }
    
        console.log('[Agent Studio] Submitting interactive form:', { formId: message.payload.formId, answersCount: interactionResponse.answers.length });
        const optimisticMessageId = `user-form-${Date.now()}`;
        try {
            const service = await ensureSocketReady();
    
            messages.value.push(normalizeMessage({
                id: optimisticMessageId,
                role: 'USER',
                messageType: AGENT_MESSAGE_TYPE.TEXT,
                content: buildInteractionResponseSummary(message.payload, answersMap),
                payload: { interactionResponse }
            }));
            syncActiveSessionHistory({
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });
    
            const assistantMessageId = `assistant-${createRequestId()}`;
            beginStreamingAssistantMessage(assistantMessageId, sessionId.value);
            messages.value.push(normalizeMessage({
                id: assistantMessageId,
                role: 'ASSISTANT',
                messageType: AGENT_MESSAGE_TYPE.TEXT,
                content: '',
                streaming: true
            }));
    
            const sent = service.send(AGENT_RUNTIME_COMMAND.MESSAGE_CREATE, {
                sessionId: sessionId.value,
                requestId: assistantMessageId,
                modelSelection: modelPreferences.requestSelection,
                interactionResponse
            });
            console.log('[Agent Studio] Interactive form submitted:', sent);
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
        } catch (error) {
            console.error('[Agent Studio] Failed to submit interactive form:', error);
            const optimisticIndex = findMessageIndex(optimisticMessageId);
            if (optimisticIndex >= 0) {
                messages.value.splice(optimisticIndex, 1);
            }
            discardStreamingMessage();
            notify.error('提交失败,请稍后重试');
        }
    };

    return {
        // State
        loadingSession,
        creatingSession,
        chatting,
        interruptingChat,
        interruptDraft,
        interruptingDraft,
        chatStreamingStatusText,
        generatingDraft,
        optimizingDraft,
        adoptingCandidate,
        session,
        sessionId,
        messageDraft,
        sendingMessageDraft,
        sessionTitle,
        sessionHeading,
        messages,
        notebook,
        writingNotebook,
        applyWritingNotebook,
        openPlanDocument,
        currentScene,
        nextScene,
        draftReadiness,
        assistantAction,
        switchReason,
        sessionHistory,
        sessionHistoryLoading,
        sessionHistoryLoadingMore,
        deletingSessionId,
        sessionHistoryTotal,
        sessionHistoryKeyword,
        visibleMessages,
        draft,
        candidateDraft,
        projectCandidate,
        projectCandidatePhase,
        projectCandidateError,
        draftReview,
        draftRepair,
        draftReviewPhase,
        draftReviewError,
        draftFactProposal,
        draftFactProposalLoading,
        draftFactProposalError,
        revisingDraft,
        streamingDraftPreview,
        draftStreamingStatusText,
        
        // Computed
        hasMessages,
        hasDraft,
        hasCandidateDraft,
        isDraftReady,
        hasPendingInteractiveForm,
        chatPreviewSettled,
        latestUserEditableMessage,
        draftStatus,
        displayDraft,
        activeDraftVersion,
        pendingDraftVersion,
        sessionStatusLabel,
        currentSceneLabel,
        nextSceneLabel,
        currentSceneSubtitle,
        sceneFooterHint,
        hasSessionHistory,
        hasMoreSessionHistory,
        
        // Methods
        connectWebSocket,
        disconnectWebSocket,
        resetStudioState,
        fetchSessionHistory,
        refreshSessionHistory,
        loadMoreSessionHistory,
        removeSession,
        openSessionHistory,
        hydrateSession,
        openFreshSession,
        sendMessage,
        submitMessageDraft,
        interruptChat,
        submitInteractiveForm,
        decideWorkspaceTool,
        optimizeCurrentDraft,
        prepareProjectCandidate,
        confirmProjectCandidate,
        cancelProjectCandidate,
        reviewCurrentDraft,
        repairDraftFinding,
        proposeCurrentDraftFacts,
        adoptCandidateVersion,
        rejectCandidateVersion,
        importDraftToEditor
    };
});
