import { useAgentModelsStore } from '@/store/agentModels.js';
import { defineStore } from 'pinia';
import { computed, reactive, ref, shallowReactive, shallowRef } from 'vue';
import { notify } from '@/utils/feedback.js';

import { API_CONFIG } from '@/config/index.js';
import { getAccessToken } from '@/utils/token.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';
import {
    AGENT_ASSISTANT_ACTION,
    AGENT_DRAFT_READINESS,
    AGENT_SCENE_TYPE,
    adoptAgentDraftVersion,
    branchAgentSession,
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
    restoreAgentMessage,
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
    applyActivityChange,
    mergeMessageActivity,
    normalizeContextUsage,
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

function createConversation(id = null) {
    return {
        id,
        loaded: false,
        draftApprovalId: null,
        decidingDraft: ref(false),
        continuations: reactive([]),
        sendingContinuation: ref(false),
        session: ref(null),
        sessionTitle: ref(DEFAULT_SESSION_TITLE),
        messages: ref([]),
        pendingActivities: new Map(),
        notebook: ref(null),
        writingNotebook: ref(null),
        currentScene: ref(AGENT_SCENE_TYPE.DISCUSS),
        nextScene: ref(AGENT_SCENE_TYPE.DISCUSS),
        draftReadiness: ref(AGENT_DRAFT_READINESS.NOT_READY),
        assistantAction: ref(AGENT_ASSISTANT_ACTION.ASK),
        switchReason: ref(''),
        draft: ref(null),
        chatRun: ref(createRunRuntime({ runKind: AGENT_RUN_KIND.CHAT })),
        contextUsage: ref(null),
        draftRun: ref(createRunRuntime({ runKind: AGENT_RUN_KIND.DRAFT })),
        chatPreviewSettled: ref(false),
        interruptingChat: ref(false),
        interruptingDraft: ref(false),
        openPlanDocument: ref(null),
        workspace: ref({ visible: false, tab: 'article', article: null, pending: null }),
        queuedPreviewTokens: [],
        previewPlaybackTimer: null,
        pendingCompletionPayload: null,
        completionPlaybackBudget: 0,
        previewSettleTimer: null,
    };
}

export const useAgentStudioStore = defineStore('agentStudio', () => {
    const modelPreferences = useAgentModelsStore();
    // Basic States
    const loadingSession = ref(false);
    const creatingSession = ref(false);
    const optimizingDraft = ref(false);
    const adoptingCandidate = ref(false);

    // Context
    const conversations = shallowReactive(new Map());
    const activeConversation = shallowRef(createConversation());
    const activeField = (key) => computed({
        get: () => activeConversation.value[key].value,
        set: (value) => { activeConversation.value[key].value = value; }
    });
    const session = activeField('session');
    const interruptingChat = activeField('interruptingChat');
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
    const sessionTitle = activeField('sessionTitle');
    const sessionHeading = computed(() => {
        const title = sessionTitle.value.trim();
        return loadingSession.value || title === DEFAULT_SESSION_TITLE ? '' : title;
    });
    const messages = activeField('messages');
    const notebook = activeField('notebook');
    const writingNotebook = activeField('writingNotebook');
    const openPlanDocument = activeField('openPlanDocument');
    const workspace = activeField('workspace');

    function showArticle(conversation, articleId, { seed = null, refresh = false, moderationId = null, reveal = true } = {}) {
        const panel = conversation.workspace.value;
        if (reveal) {
            panel.visible = true;
            panel.tab = 'article';
        }
        if (panel.article && !refresh && panel.article.articleId === articleId && panel.article.moderationId === moderationId) return;
        const next = { key: Symbol('article'), articleId, moderationId, seed, dirty: false, saving: false };
        // A tool or a background generation must never replace edits in progress.
        if (panel.article?.dirty || panel.article?.saving) panel.pending = next;
        else {
            panel.article = next;
            panel.pending = null;
        }
    }

    function openWritingWorkspace() {
        const panel = workspace.value;
        panel.visible = true;
        panel.tab = 'article';
        if (!panel.article && !generatingDraft.value) {
            showArticle(activeConversation.value, draft.value?.articleId ?? null, { seed: draft.value });
        }
    }

    function openWorkspaceArticle(articleId, moderationId = null) {
        showArticle(activeConversation.value, articleId, { moderationId, refresh: !articleId });
    }

    const currentScene = activeField('currentScene');
    const nextScene = activeField('nextScene');
    const draftReadiness = activeField('draftReadiness');
    const assistantAction = activeField('assistantAction');
    const switchReason = activeField('switchReason');

    const sessionHistory = ref([]);
    const sessionHistoryLoading = ref(false);
    const sessionHistoryLoadingMore = ref(false);
    const sessionHistoryTotal = ref(0);
    const sessionHistoryKeyword = ref('');
    const sessionHistoryPageNo = ref(0);
    const sessionHistoryPageSize = ref(DEFAULT_HISTORY_PAGE_SIZE);
    const deletingSessionId = ref(null);
    
    // Draft states
    const draft = activeField('draft');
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
    const chatRun = activeField('chatRun');
    const contextUsage = activeField('contextUsage');
    const draftRun = activeField('draftRun');
    const chatPreviewSettled = activeField('chatPreviewSettled');

    // WebSocket Internals (not reactive)
    let socketService = null;
    let socketReadyPromise = null;
    let closingSocket = false;
    let sessionHistoryRequestSerial = 0;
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
    const editableTail = computed(() => {
        if (loadingSession.value || deletingSessionId.value === sessionId.value
            || hasDraft.value || session.value?.targetDraftId || session.value?.sceneType === AGENT_SCENE_TYPE.EDIT
            || isActiveRun(chatRun.value) || isActiveRun(draftRun.value)) return null;
        const user = messages.value.at(-2);
        const reply = messages.value.at(-1);
        if (user?.role !== 'user' || user.messageType !== AGENT_MESSAGE_TYPE.TEXT || !user.serverId
            || extractInteractionResponse(user) || reply?.role !== 'assistant' || !reply.serverId || reply.streaming
            || reply.messageType !== AGENT_MESSAGE_TYPE.TEXT || reply.payload?.directReply !== true
            || (reply.payload.replyToMessageId && reply.payload.replyToMessageId !== user.serverId)) return null;
        return { messageId: user.serverId, replyId: reply.serverId, canRestore: user.payload?.edited === true };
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
    const interruptingDraft = activeField('interruptingDraft');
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
        if (generatingDraft.value) return '正在生成文章草稿';
        if (optimizingDraft.value) return '优化重写中';
        if (sessionId.value) return `${currentSceneLabel.value}已激活`;
        return '尚未开始讨论';
    });

    // Message Utilities
    const findMessageIndex = (messageId, conversation = activeConversation.value) => conversation.messages.value.findIndex((item) => item.id === messageId);

    const cancelPreviewPlayback = (conversation) => {
        if (conversation.previewPlaybackTimer == null) {
            return;
        }
        clearTimeout(conversation.previewPlaybackTimer);
        conversation.previewPlaybackTimer = null;
    };

    const cancelPreviewSettle = (conversation) => {
        if (conversation.previewSettleTimer == null) {
            return;
        }
        clearTimeout(conversation.previewSettleTimer);
        conversation.previewSettleTimer = null;
    };

    const markChatPreviewActive = (conversation) => {
        cancelPreviewSettle(conversation);
        conversation.chatPreviewSettled.value = false;
    };

    const resetPreviewPlayback = (conversation) => {
        cancelPreviewPlayback(conversation);
        cancelPreviewSettle(conversation);
        conversation.queuedPreviewTokens = [];
        conversation.pendingCompletionPayload = null;
        conversation.completionPlaybackBudget = 0;
    };

    const schedulePreviewPlayback = (conversation) => {
        if (conversation.previewPlaybackTimer != null || conversation.queuedPreviewTokens.length === 0) {
            return;
        }
        conversation.previewPlaybackTimer = setTimeout(() => {
            conversation.previewPlaybackTimer = null;
            flushPreviewPlayback(conversation);
        }, PREVIEW_PLAYBACK_INTERVAL_MS);
    };

    const flushPreviewPlayback = (conversation) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
        if (!streamingAssistantMessageId || findMessageIndex(streamingAssistantMessageId, conversation) < 0) {
            resetPreviewPlayback(conversation);
            return;
        }

        const catchUp = Math.ceil(conversation.queuedPreviewTokens.length / 10);
        const acceleratedBudget = catchUp > 12 ? { maxTokens: catchUp, maxChars: catchUp * 12 } : undefined;
        const budget = conversation.pendingCompletionPayload
            ? { maxTokens: conversation.completionPlaybackBudget, maxChars: Infinity }
            : acceleratedBudget;
        const delta = consumePreviewPlaybackTokens(conversation.queuedPreviewTokens, budget);
        if (delta) {
            conversation.chatRun.value = appendMessagePreviewDelta(conversation.chatRun.value, delta);
        }

        if (conversation.queuedPreviewTokens.length > 0) {
            schedulePreviewPlayback(conversation);
            return;
        }

        if (conversation.pendingCompletionPayload) {
            const completionPayload = conversation.pendingCompletionPayload;
            conversation.pendingCompletionPayload = null;
            finishStreamingMessage(completionPayload, conversation);
            return;
        }

        schedulePreviewSettle(conversation);
    };

    const enqueuePreviewDelta = (delta, conversation) => {
        const nextTokens = tokenizePreviewDelta(delta);
        if (!nextTokens.length) {
            return;
        }
        markChatPreviewActive(conversation);
        conversation.queuedPreviewTokens = conversation.queuedPreviewTokens.concat(nextTokens);
        if (!getStreamingPreviewText(conversation) && conversation.previewPlaybackTimer == null) {
            flushPreviewPlayback(conversation);
        } else {
            schedulePreviewPlayback(conversation);
        }
    };

    const hasPendingPreviewPlayback = (conversation) => conversation.queuedPreviewTokens.length > 0 || conversation.previewPlaybackTimer != null;

    const schedulePreviewSettle = (conversation) => {
        if (!isActiveRun(conversation.chatRun.value) || hasPendingPreviewPlayback(conversation) || !getStreamingPreviewText(conversation)) {
            return;
        }
        cancelPreviewSettle(conversation);
        conversation.previewSettleTimer = setTimeout(() => {
            conversation.previewSettleTimer = null;
            if (!isActiveRun(conversation.chatRun.value) || hasPendingPreviewPlayback(conversation) || !getStreamingPreviewText(conversation)) {
                return;
            }
            conversation.chatPreviewSettled.value = true;
        }, CHAT_PREVIEW_SETTLE_DELAY_MS);
    };

    const clearStreamingState = ({ resetRuntime = false } = {}, conversation = activeConversation.value) => {
        resetPreviewPlayback(conversation);
        conversation.chatPreviewSettled.value = false;
        if (resetRuntime) {
            conversation.chatRun.value = resetRunRuntime(conversation.chatRun.value);
            return;
        }
        conversation.chatRun.value = createRunRuntime({
            ...conversation.chatRun.value,
            previewText: '',
            previewParts: [],
            meta: {
                ...(conversation.chatRun.value.meta || {}),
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

    const syncSessionHistory = (conversation, overrides = {}, options = {}) => {
        if (!conversation.id) {
            return;
        }
        upsertSessionHistory({
            id: conversation.id,
            title: overrides.title ?? conversation.sessionTitle.value ?? conversation.session.value?.title ?? DEFAULT_SESSION_TITLE,
            sceneType: overrides.sceneType ?? conversation.currentScene.value ?? conversation.session.value?.sceneType,
            status: overrides.status ?? conversation.session.value?.status ?? 'ACTIVE',
            targetDraftId: overrides.targetDraftId ?? conversation.session.value?.targetDraftId ?? null,
            createTime: overrides.createTime ?? conversation.session.value?.createTime ?? '',
            updateTime: overrides.updateTime ?? new Date().toISOString()
        }, options);
    };

    const syncActiveSessionHistory = (overrides, options) =>
        syncSessionHistory(activeConversation.value, overrides, options);

    const applyScenePayload = (payload = {}, sourceNotebook = null, conversation = activeConversation.value) => {
        const normalizedNotebook = sourceNotebook ? normalizeNotebook(sourceNotebook) : null;
        conversation.notebook.value = normalizedNotebook ?? conversation.notebook.value;
        conversation.currentScene.value = normalizeSceneType(
            payload.currentScene ?? normalizedNotebook?.currentScene ?? conversation.session.value?.sceneType,
            AGENT_SCENE_TYPE.DISCUSS
        );
        conversation.nextScene.value = normalizeSceneType(
            payload.nextScene ?? conversation.currentScene.value,
            conversation.currentScene.value
        );
        conversation.draftReadiness.value = normalizeDraftReadiness(
            payload.draftReadiness ?? normalizedNotebook?.draftReadiness,
            conversation.draftReadiness.value
        );
        conversation.assistantAction.value = normalizeAssistantAction(
            payload.assistantAction ?? normalizedNotebook?.nextSuggestedAction,
            conversation.assistantAction.value
        );
        conversation.switchReason.value = payload.switchReason ?? conversation.switchReason.value ?? '';

        if (conversation.session.value) {
            conversation.session.value.sceneType = conversation.currentScene.value;
        }
        if (conversation.notebook.value) {
            conversation.notebook.value.currentScene = conversation.currentScene.value;
            conversation.notebook.value.draftReadiness = conversation.draftReadiness.value;
            conversation.notebook.value.nextSuggestedAction = conversation.assistantAction.value;
        }
    };

    const resetDraftStreamingState = ({ resetRuntime = true } = {}, conversation = activeConversation.value) => {
        if (resetRuntime) {
            conversation.draftRun.value = resetRunRuntime(conversation.draftRun.value);
            return;
        }
        conversation.draftRun.value = createRunRuntime({
            ...conversation.draftRun.value,
            artifactBuffer: '',
            artifactPreview: null
        });
    };

    const getStreamingAssistantMessageId = (conversation = activeConversation.value) => conversation.chatRun.value.meta?.messageId ?? null;
    const getStreamingPreviewText = (conversation = activeConversation.value) => String(conversation.chatRun.value.previewText || '');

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

    const beginStreamingAssistantMessage = (messageId, conversation) => {
        resetPreviewPlayback(conversation);
        conversation.chatPreviewSettled.value = false;
        conversation.chatRun.value = startMessageRun(conversation.chatRun.value, {
            runId: messageId,
            messageId,
            sessionId: conversation.id,
            statusText: '正在准备回复...'
        });
    };

    const finishStreamingMessage = (completionPayload, conversation) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
        const finalMessage = completionPayload?.finalMessage
            ? normalizeMessage(completionPayload.finalMessage)
            : null;
        if (!streamingAssistantMessageId) {
            conversation.chatRun.value = completeMessageRun(conversation.chatRun.value, {
                sessionId: completionPayload.sessionId ?? conversation.id,
                finalMessage,
                statusText: '回复已完成'
            });
            clearStreamingState({}, conversation);
            void continueAfterDraft(conversation);
            return;
        }

        if (completionPayload.userMessage && completionPayload.replacedMessageId && completionPayload.replacedReplyId) {
            const oldIds = new Set([completionPayload.replacedMessageId, completionPayload.replacedReplyId]);
            conversation.messages.value = conversation.messages.value.filter(message => !oldIds.has(message.serverId));
            const index = findMessageIndex(streamingAssistantMessageId, conversation);
            if (index >= 0) conversation.messages.value.splice(index, 0, normalizeMessage(completionPayload.userMessage));
        } else if (completionPayload.userMessageId) {
            const index = findMessageIndex(streamingAssistantMessageId, conversation);
            const user = conversation.messages.value[index - 1];
            if (user?.role === 'user' && !user.serverId) user.serverId = completionPayload.userMessageId;
        }
        const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
        if (messageIndex >= 0) {
            const current = conversation.messages.value[messageIndex];
            const normalized = resolveCompletedStreamingMessage(
                current,
                completionPayload,
                getStreamingPreviewText(conversation)
            );

            conversation.messages.value[messageIndex] = {
                ...current,
                ...normalized,
                activity: mergeMessageActivity(
                    mergeMessageActivity(current.activity, normalized.activity),
                    conversation.pendingActivities.get(normalized.serverId)
                ),
                streaming: false
            };
            conversation.pendingActivities.delete(normalized.serverId);
        }
        conversation.chatRun.value = completeMessageRun(conversation.chatRun.value, {
            sessionId: conversation.id,
            finalMessage,
            statusText: '回复已完成'
        });
        clearStreamingState({}, conversation);
        void continueAfterDraft(conversation);
    };

    const discardStreamingMessage = (errorMessage = '', conversation = activeConversation.value) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
        if (!streamingAssistantMessageId) {
            conversation.chatRun.value = failMessageRun(conversation.chatRun.value, errorMessage);
            clearStreamingState({}, conversation);
            return;
        }

        const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
        if (messageIndex >= 0) {
            const current = conversation.messages.value[messageIndex];
            const previewText = getStreamingPreviewText(conversation);
            if (!current.content && !previewText) {
                conversation.messages.value.splice(messageIndex, 1);
            } else {
                conversation.messages.value[messageIndex] = {
                    ...current,
                    content: current.content || previewText,
                    activity: current.activity && {
                        ...current.activity,
                        items: current.activity.items.map(item =>
                            item.status === 'running' ? { ...item, status: 'failed' } : item)
                    },
                    streaming: false
                };
            }
        }
        conversation.chatRun.value = failMessageRun(conversation.chatRun.value, errorMessage);
        clearStreamingState({}, conversation);
    };

    const stopStreamingMessage = (statusText, conversation) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
        if (streamingAssistantMessageId) {
            const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
            if (messageIndex >= 0) {
                conversation.messages.value.splice(messageIndex, 1);
            }
        }
        conversation.chatRun.value = stopMessageRun(conversation.chatRun.value, statusText);
        clearStreamingState({}, conversation);
    };

    // WebSocket setup
    const applyWritingNotebook = (next, conversation = activeConversation.value) => {
        if (!next || next.planVersion < (conversation.writingNotebook.value?.planVersion ?? 0)) return;
        if (conversation.writingNotebook.value?.mode === 'WRITING' && next.mode !== 'WRITING') return;
        conversation.writingNotebook.value = next;
    };


    const resolveAgentSocketUrl = () => {
        const wsUrl = formatWsUrl(API_CONFIG.baseURL);
        return `${wsUrl}/api/agent/ws`;
    };

    const conversationForEvent = (event, kind) => {
        const matches = (conversation) => {
            const run = kind === AGENT_RUN_KIND.CHAT ? conversation.chatRun.value : conversation.draftRun.value;
            return isActiveRun(run) && matchesRunRequest(run, event);
        };
        if (event.sessionId != null) {
            const conversation = conversations.get(Number(event.sessionId));
            return conversation && matches(conversation) ? conversation : null;
        }
        const candidates = [...conversations.values()].filter(matches);
        return candidates.length === 1 ? candidates[0] : null;
    };

    const notifyActiveConversation = (conversation, message) => {
        if (conversation === activeConversation.value) notify.error(message);
    };

    const connectWebSocket = () => {
        if (socketService) return socketService;

        closingSocket = false;
        socketService = new SocketService(resolveAgentSocketUrl(), getAccessToken());
        const onRunEvent = (event, kind, apply) => {
            socketService.on(event, (payload = {}) => {
                const conversation = conversationForEvent(payload, kind);
                if (conversation) apply(payload, conversation);
            });
        };
        const providerLabel = (payload) => modelPreferences.providers.find(provider => provider.id === payload.providerId)?.label
            || payload.providerId;

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STARTED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.chatRun.value = startMessageRun(conversation.chatRun.value, {
                runId: conversation.chatRun.value.runId ?? getStreamingAssistantMessageId(conversation),
                messageId: getStreamingAssistantMessageId(conversation),
                sessionId: payload.sessionId ?? conversation.id,
                statusText: payload.statusText || '正在准备回复...'
            });
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STATUS, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            if (conversation.interruptingChat.value) return;
            conversation.chatRun.value = applyModelDispatch(conversation.chatRun.value, payload, providerLabel(payload));
        });

        socketService.on(AGENT_RUNTIME_EVENT.MESSAGE_ACTIVITY, (payload = {}) => {
            if (payload.messageId != null && payload.activity) {
                const conversation = conversations.get(Number(payload.sessionId));
                if (!conversation) return;
                const messageId = Number(payload.messageId);
                const message = conversation.messages.value.find(item => item.serverId === messageId);
                if (message) {
                    message.activity = mergeMessageActivity(message.activity, payload.activity);
                } else if (!conversation.loaded || isActiveRun(conversation.chatRun.value)
                    || (conversation === activeConversation.value && loadingSession.value)) {
                    const previous = conversation.pendingActivities.get(messageId);
                    conversation.pendingActivities.set(messageId, mergeMessageActivity(previous, payload.activity));
                }
                return;
            }
            const conversation = conversationForEvent(payload, AGENT_RUN_KIND.CHAT);
            if (!conversation) return;
            const index = findMessageIndex(getStreamingAssistantMessageId(conversation), conversation);
            const message = conversation.messages.value[index];
            if (message) message.activity = applyActivityChange(message.activity, payload.change);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_DELTA, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
            if (!streamingAssistantMessageId || typeof payload.delta !== 'string') return;
            const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
            if (messageIndex < 0) return;

            enqueuePreviewDelta(payload.delta, conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_COMPLETED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.interruptingChat.value = false;
            conversation.contextUsage.value = normalizeContextUsage(payload.contextUsage);
            applyWritingNotebook(payload.writingNotebook, conversation);
            if (!payload.directReply) applyScenePayload(payload, null, conversation);
            if (hasPendingPreviewPlayback(conversation)) {
                conversation.pendingCompletionPayload = payload;
                conversation.completionPlaybackBudget = Math.max(2, Math.ceil(conversation.queuedPreviewTokens.length / 6));
                schedulePreviewPlayback(conversation);
            } else {
                finishStreamingMessage(payload, conversation);
            }
            syncSessionHistory(conversation, {
                sceneType: payload.directReply ? conversation.currentScene.value : payload.currentScene ?? conversation.currentScene.value,
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_FAILED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            console.error('[Agent Studio] Message failed:', payload.message);
            conversation.interruptingChat.value = false;
            discardStreamingMessage(payload.message || '发送失败,请稍后重试', conversation);
            notifyActiveConversation(conversation, payload.message || '发送失败,请稍后重试');
            void continueAfterDraft(conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STOPPED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.interruptingChat.value = false;
            stopStreamingMessage(payload.statusText || '已停止回复，你可以修改后重新发送', conversation);
            void continueAfterDraft(conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STOP_FAILED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.interruptingChat.value = false;
            notifyActiveConversation(conversation, payload.message || '暂时无法确认停止回复，请重试');
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_STARTED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            if (conversation.interruptingDraft.value) return;
            conversation.draftRun.value = startArtifactRun(conversation.draftRun.value, {
                runId: conversation.draftRun.value.runId ?? payload.sessionId ?? conversation.id,
                sessionId: payload.sessionId ?? conversation.id,
                source: 'agent-studio',
                statusText: payload.statusText || '正在整理会话上下文...'
            });
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_STATUS, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            if (conversation.interruptingDraft.value) return;
            if (payload.phase) {
                conversation.draftRun.value = applyModelDispatch(conversation.draftRun.value, payload, providerLabel(payload));
                return;
            }
            conversation.draftRun.value = updateArtifactStatus(
                conversation.draftRun.value,
                payload.statusText || conversation.draftRun.value.statusText || '正在生成首稿内容...'
            );
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_DELTA, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            if (typeof payload.chunk !== 'string' || !payload.chunk) {
                return;
            }
            conversation.draftRun.value = appendArtifactDelta(conversation.draftRun.value, {
                chunk: payload.chunk,
                statusText: conversation.draftRun.value.statusText || '正在生成首稿内容...',
                buildPreview: buildStreamingDraftPreview
            });
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_COMPLETED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            conversation.interruptingDraft.value = false;
            conversation.draft.value = normalizeAgentDraft(payload.finalArtifact || {});
            const generated = conversation.draft.value;
            if (generated.articleId || generated.content) {
                showArticle(conversation, generated.articleId, { seed: generated, refresh: true, reveal: false });
            }
            if (conversation === activeConversation.value) resetDraftRevision();
            conversation.draftRun.value = completeArtifactRun(conversation.draftRun.value, {
                sessionId: payload.sessionId ?? conversation.id,
                artifactPreview: conversation.draftRun.value.artifactPreview,
                finalArtifact: conversation.draft.value,
                statusText: '首稿已生成'
            });
            resetDraftStreamingState({ resetRuntime: false }, conversation);
        
            if (conversation.session.value) {
                conversation.session.value.targetDraftId = conversation.draft.value?.draftId ?? null;
            }
            if (conversation.draft.value?.draftId) {
                applyWritingNotebook({ ...conversation.writingNotebook.value, mode: 'WRITING' }, conversation);
            }
            applyScenePayload(payload, conversation.notebook.value ? {
                ...conversation.notebook.value,
                currentScene: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                draftReadiness: payload.draftReadiness ?? AGENT_DRAFT_READINESS.READY,
                nextSuggestedAction: payload.assistantAction ?? AGENT_ASSISTANT_ACTION.EDIT_DRAFT
            } : {
                currentScene: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                draftReadiness: payload.draftReadiness ?? AGENT_DRAFT_READINESS.READY,
                nextSuggestedAction: payload.assistantAction ?? AGENT_ASSISTANT_ACTION.EDIT_DRAFT
            }, conversation);

            const approvalId = conversation.draftApprovalId;
            conversation.draftApprovalId = null;
            if (approvalId) {
                conversation.continuations.push(approvalId);
                void continueAfterDraft(conversation);
            }
        
            syncSessionHistory(conversation, {
                sceneType: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                targetDraftId: conversation.draft.value?.draftId ?? null,
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });
        
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_FAILED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            conversation.interruptingDraft.value = false;
            console.error('[Agent Studio] Artifact generation failed:', payload.message);
            conversation.draftApprovalId = null;
            conversation.draftRun.value = failArtifactRun(conversation.draftRun.value, payload.message || '生成草稿失败,请稍后重试');
            resetDraftStreamingState({ resetRuntime: false }, conversation);
            notifyActiveConversation(conversation, payload.message || '生成草稿失败,请稍后重试');
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_STOPPED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            conversation.interruptingDraft.value = false;
            conversation.draftApprovalId = null;
            const partial = conversation.draftRun.value.artifactPreview;
            if (partial?.content) showArticle(conversation, null, { seed: partial, refresh: true, reveal: false });
            conversation.draftRun.value = stopArtifactRun(conversation.draftRun.value, payload.statusText || '已停止生成');
            resetDraftStreamingState({ resetRuntime: false }, conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_STOP_FAILED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            conversation.interruptingDraft.value = false;
            notifyActiveConversation(conversation, payload.message || '暂时无法确认停止生成，请重试');
        });

        socketService.onClose(() => {
            if (closingSocket) return;
            for (const conversation of conversations.values()) {
                conversation.interruptingChat.value = false;
                conversation.interruptingDraft.value = false;
                conversation.continuations.length = 0;
                if (isActiveRun(conversation.chatRun.value)) {
                    discardStreamingMessage('Agent 连接已断开，请重试', conversation);
                    notifyActiveConversation(conversation, 'Agent 连接已断开，请重试');
                }
                if (isActiveRun(conversation.draftRun.value)) {
                    conversation.draftRun.value = failArtifactRun(conversation.draftRun.value, 'Agent 连接已断开，首稿生成已中断');
                    resetDraftStreamingState({ resetRuntime: false }, conversation);
                    conversation.draftApprovalId = null;
                    notifyActiveConversation(conversation, 'Agent 连接已断开，首稿生成已中断');
                }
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
        messageDrafts.delete(null);
        closingSocket = true;
        socketReadyPromise = null;
        for (const conversation of conversations.values()) {
            clearStreamingState({ resetRuntime: true }, conversation);
            resetDraftStreamingState({}, conversation);
            conversation.draftApprovalId = null;
        }
        conversations.clear();
        if (socketService) {
            socketService.close();
            socketService = null;
        }
        resetStudioState();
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
    const isConversationRunning = (conversation) => !!conversation &&
        (isActiveRun(conversation.chatRun.value) || isActiveRun(conversation.draftRun.value)
            || conversation.decidingDraft.value || conversation.sendingContinuation.value || conversation.continuations.length > 0);

    const isSessionRunning = (id) => isConversationRunning(conversations.get(id));

    const activateConversation = (conversation) => {
        sessionRequest += 1;
        loadingSession.value = false;
        const previous = activeConversation.value;
        if (previous.id != null && !isConversationRunning(previous)) {
            conversations.delete(previous.id);
        }
        activeConversation.value = conversation;
        sessionId.value = conversation.id;
        if (conversation.id != null) conversations.set(conversation.id, conversation);
        resetDraftRevision();
    };

    const resetStudioState = () => activateConversation(createConversation());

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
        if (isSessionRunning(targetSessionId)) {
            notify.warning('请先结束该会话的生成，再删除会话');
            return;
        }

        deletingSessionId.value = targetSessionId;
        try {
            await deleteAgentSession(targetSessionId);
            conversations.delete(targetSessionId);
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
        if (creatingSession.value) {
            notify.warning('正在创建会话，请稍后再切换');
            return;
        }
        await router.push({
            name: 'AgentStudio',
            params: { sessionId: targetSessionId }
        });
    };

    const branchSource = computed(() => activeConversation.value?.session.value?.branchSource ?? null);
    const branchingMessageId = ref(null);
    let branchRequest = null;

    const branchFromAnswer = async (message) => {
        const sourceId = sessionId.value;
        if (loadingSession.value || creatingSession.value || branchingMessageId.value || !sourceId
            || !message?.serverId || message.role !== 'assistant' || message.streaming
            || message.messageType !== AGENT_MESSAGE_TYPE.TEXT) return false;

        const messageId = message.serverId;
        if (branchRequest?.sessionId !== sourceId || branchRequest.anchorMessageId !== messageId) {
            branchRequest = { sessionId: sourceId, anchorMessageId: messageId, requestId: createRequestId() };
        }
        branchingMessageId.value = messageId;
        try {
            const result = await branchAgentSession(branchRequest);
            const targetId = Number(result?.sessionId);
            if (!targetId) return false;
            branchRequest = null;
            if (sessionId.value !== sourceId) return false;
            await router.push({ name: 'AgentStudio', params: { sessionId: targetId }, query: { focus: 'composer' } });
            void refreshSessionHistory();
            return true;
        } catch {
            return false;
        } finally {
            branchingMessageId.value = null;
        }
    };

    const hydrateSession = async (id) => {
        if (!id) {
            resetStudioState();
            return;
        }

        if (id !== sessionId.value) {
            const conversation = conversations.get(id) ?? createConversation(id);
            activateConversation(conversation);
            if (conversation.loaded) return;
        } else if (isSessionRunning(id)) return;
        const conversation = activeConversation.value;
        const request = ++sessionRequest;
        loadingSession.value = true;
        try {
            const detail = await getAgentSessionDetail(id);
            if (request !== sessionRequest) return;
            session.value = detail.session ? { ...detail.session, branchSource: detail.branchSource ?? null } : null;
            sessionTitle.value = detail.session?.title || DEFAULT_SESSION_TITLE;
            const knownActivities = new Map(messages.value.map(message => [message.serverId, message.activity]));
            messages.value = Array.isArray(detail.messages)
                ? detail.messages.map(raw => {
                    const message = normalizeMessage(raw);
                    message.activity = mergeMessageActivity(
                        mergeMessageActivity(message.activity, knownActivities.get(message.serverId)),
                        conversation.pendingActivities.get(message.serverId)
                    );
                    return message;
                })
                : [];
            conversation.contextUsage.value = messages.value.findLast(message => message.role === 'assistant')?.contextUsage ?? null;
            conversation.pendingActivities.clear();
            notebook.value = null;
            writingNotebook.value = detail.writingNotebook ?? null;
            draft.value = detail.draft ? normalizeAgentDraft(detail.draft) : null;
            resetDraftRevision();
            clearStreamingState({ resetRuntime: true });
            resetDraftStreamingState();
            applyScenePayload({
                currentScene: detail.session?.sceneType,
                nextScene: detail.session?.sceneType
            });
            conversation.loaded = true;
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
            const conversation = activeConversation.value;
            conversation.id = response.sessionId;
            conversation.loaded = true;
            conversations.set(response.sessionId, conversation);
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
        if (creatingSession.value) {
            notify.warning('正在创建会话，请稍后再新建');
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

        const request = sessionRequest;
        try {
            const id = await ensureSession(content);
            if (!id || request !== sessionRequest) return false;
            return sendConversationMessage(activeConversation.value, content, toolResultApprovalId,
                () => request === sessionRequest);
        } catch (error) {
            if (request === sessionRequest) notify.error('发送失败，请稍后重试');
            return false;
        }
    };

    const restoreEditedTail = async () => {
        const tail = editableTail.value;
        const id = sessionId.value;
        if (!tail?.canRestore || !id) return false;
        try {
            await restoreAgentMessage({ sessionId: id, replaceMessageId: tail.messageId, expectedReplyId: tail.replyId });
            if (sessionId.value === id) await hydrateSession(id);
            return true;
        } catch {
            return false;
        }
    };

    const editAndResend = (messageId, content) => {
        const tail = editableTail.value;
        const conversation = activeConversation.value;
        const text = String(content || '').trim();
        if (!tail || tail.messageId !== messageId || !text || text.length > 1200) return false;
        return sendConversationMessage(conversation, text, null,
            () => activeConversation.value === conversation, tail);
    };

    const sendConversationMessage = async (conversation, content, toolResultApprovalId, canSend = () => true, edit = null) => {
        const id = conversation.id;
        let userMessageId;
        let assistantMessageId;
        try {
            const service = await ensureSocketReady();
            if (!canSend() || conversations.get(id) !== conversation || deletingSessionId.value === id
                || isActiveRun(conversation.chatRun.value)
                || (!toolResultApprovalId && conversation.sendingContinuation.value)) return false;

            if (edit && (editableTail.value?.messageId !== edit.messageId || editableTail.value?.replyId !== edit.replyId)) {
                return false;
            }
            if (!toolResultApprovalId && !edit) {
                userMessageId = `user-${Date.now()}`;
                conversation.messages.value.push(normalizeMessage({
                    id: userMessageId,
                    role: 'USER',
                    messageType: AGENT_MESSAGE_TYPE.TEXT,
                    content
                }));
            }
            assistantMessageId = `assistant-${createRequestId()}`;
            beginStreamingAssistantMessage(assistantMessageId, conversation);
            conversation.messages.value.push(normalizeMessage({
                id: assistantMessageId,
                role: 'ASSISTANT',
                messageType: AGENT_MESSAGE_TYPE.TEXT,
                content: '',
                streaming: true
            }));

            const sent = service.send(AGENT_RUNTIME_COMMAND.MESSAGE_CREATE, {
                sessionId: id,
                requestId: assistantMessageId,
                modelSelection: modelPreferences.requestSelection,
                ...(toolResultApprovalId ? { toolResultApprovalId } : { content }),
                ...(edit ? { replaceMessageId: edit.messageId, expectedReplyId: edit.replyId } : {})
            });
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            syncSessionHistory(conversation, {
                updateTime: new Date().toISOString()
            }, {
                removeWhenFiltered: true
            });

            return true;
        } catch (error) {
            if (!canSend() || conversations.get(id) !== conversation) return false;
            console.error('[Agent Studio] Failed to send agent message:', error);
            if (assistantMessageId) discardStreamingMessage('', conversation);
            if (userMessageId) {
                const index = findMessageIndex(userMessageId, conversation);
                if (index >= 0) conversation.messages.value.splice(index, 1);
            }
            notifyActiveConversation(conversation, '发送失败，请稍后重试');
            return false;
        }
    };

    const continueAfterDraft = async (conversation) => {
        if (!conversation.continuations.length || conversation.sendingContinuation.value
            || isActiveRun(conversation.chatRun.value)) return;
        conversation.sendingContinuation.value = true;
        try {
            while (conversation.continuations.length && !isActiveRun(conversation.chatRun.value)) {
                await sendConversationMessage(conversation, '', conversation.continuations.shift());
            }
        } finally {
            conversation.sendingContinuation.value = false;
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

    const stopConversationRun = async (conversation, kind) => {
        const isChat = kind === AGENT_RUN_KIND.CHAT;
        const run = isChat ? conversation.chatRun : conversation.draftRun;
        const interrupting = isChat ? conversation.interruptingChat : conversation.interruptingDraft;
        if (!conversation.id || !isActiveRun(run.value) || interrupting.value) return false;
        const requestId = run.value.runId;
        interrupting.value = true;
        try {
            const socket = await ensureSocketReady();
            if (!isActiveRun(run.value) || run.value.runId !== requestId
                || conversations.get(conversation.id) !== conversation) return false;
            const sent = socket.send(isChat ? AGENT_RUNTIME_COMMAND.MESSAGE_STOP : AGENT_RUNTIME_COMMAND.ARTIFACT_STOP, {
                sessionId: conversation.id,
                requestId
            });
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            return true;
        } catch (error) {
            if (run.value.runId === requestId) interrupting.value = false;
            notifyActiveConversation(conversation, isChat ? '停止回复失败，请稍后重试' : '停止生成失败，请稍后重试');
            return false;
        }
    };
    const interruptChat = () => stopConversationRun(activeConversation.value, AGENT_RUN_KIND.CHAT);
    const interruptDraft = () => stopConversationRun(activeConversation.value, AGENT_RUN_KIND.DRAFT);

    const startDraftGeneration = async (conversation, request) => {
        const { sessionId: targetSessionId } = request;
        if (isActiveRun(conversation.draftRun.value) || conversations.get(targetSessionId) !== conversation
            || deletingSessionId.value === targetSessionId) return false;
        const requestId = createRequestId();
        const modelSelection = modelPreferences.requestSelection;
        conversation.draftRun.value = startArtifactRun(conversation.draftRun.value, {
            runId: requestId,
            sessionId: targetSessionId,
            source: 'agent-studio',
            statusText: '正在准备成文'
        });
        conversation.draftApprovalId = request.approvalId ?? null;
        try {
            const socket = await ensureSocketReady();
            if (conversations.get(targetSessionId) !== conversation || deletingSessionId.value === targetSessionId
                || conversation.draftRun.value.runId !== requestId || !isActiveRun(conversation.draftRun.value)) return false;
            if (!socket.send(AGENT_RUNTIME_COMMAND.ARTIFACT_GENERATE, { ...request, requestId, modelSelection })) {
                throw new Error('生成通道未连接，请重试');
            }
            conversation.workspace.value.tab = 'article';
            conversation.workspace.value.visible = true;
            return true;
        } catch (error) {
            if (conversations.get(targetSessionId) === conversation && conversation.draftRun.value.runId === requestId) {
                conversation.draftRun.value = failArtifactRun(conversation.draftRun.value, error.message || '首稿生成启动失败');
            conversation.interruptingDraft.value = false;
                conversation.draftApprovalId = null;
                resetDraftStreamingState({ resetRuntime: false }, conversation);
            }
            throw error;
        }
    };

    const decideWorkspaceTool = async (proposal, approved, files, finalConfirmation = false) => {
        const currentSessionId = sessionId.value;
        if (!currentSessionId || proposal.sessionId !== currentSessionId || loadingSession.value
            || deletingSessionId.value === currentSessionId) return false;
        const command = { sessionId: currentSessionId, approvalId: proposal.approvalId, approved, finalConfirmation,
            ...(files?.length ? { files } : {}) };
        if (approved && proposal.tool === 'start_article_draft') {
            return approveDraftInConversation(activeConversation.value, command);
        }
        const request = sessionRequest;
        const result = await decideAgentTool(command);
        if (request !== sessionRequest || deletingSessionId.value === currentSessionId) return false;
        if (!approved) return true;
        if (result?.requiresSecondConfirmation) return result;
        if (['save_writing_plan', 'read_writing_plan', 'update_writing_plan'].includes(proposal.tool)
            && typeof result?.modelResult?.markdown === 'string') {
            openPlanDocument.value = { ...result.modelResult, sessionId: currentSessionId };
            workspace.value.tab = 'plan';
            workspace.value.visible = true;
        }
        const targetId = proposal.article?.articleId ?? draft.value?.articleId;
        const panel = workspace.value;
        if (result?.editorDraft?.articleId) {
            openWorkspaceArticle(result.editorDraft.articleId);
        } else if (['revise_draft', 'precise_edit_draft', 'revise_with_project_files', 'repair_draft_finding'].includes(proposal.tool)
            && targetId) {
            showArticle(activeConversation.value, targetId, { refresh: true });
        } else if (targetId && panel.article?.articleId === targetId && !panel.article.moderationId
            && ['publish_article_draft', 'unpublish_article'].includes(proposal.tool)) {
            showArticle(activeConversation.value, targetId, { refresh: true, reveal: false });
        } else if (targetId && proposal.tool === 'delete_article_draft') {
            if (draft.value?.articleId === targetId) draft.value = null;
            if (panel.pending?.articleId === targetId) panel.pending = null;
            if (panel.article?.articleId === targetId && !panel.article.dirty && !panel.article.saving) {
                panel.article = null;
                if (panel.tab === 'article') panel.visible = false;
            }
        }
        await sendMessage('', proposal.approvalId);
        return true;
    };

    const approveDraftInConversation = async (conversation, command) => {
        if (conversation.decidingDraft.value || isActiveRun(conversation.draftRun.value)) return false;
        conversation.decidingDraft.value = true;
        try {
            const result = await decideAgentTool(command);
            if (conversations.get(command.sessionId) !== conversation) return false;
            if (result?.requiresSecondConfirmation) return result;
            if (result?.sessionId !== command.sessionId || result.approvalId !== command.approvalId) {
                throw new Error('未能准备本次首稿生成');
            }
            return await startDraftGeneration(conversation, { sessionId: command.sessionId, approvalId: result.approvalId });
        } finally {
            conversation.decidingDraft.value = false;
        }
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
        const conversation = activeConversation.value;
        const request = sessionRequest;
        const optimisticMessageId = `user-form-${Date.now()}`;
        try {
            const service = await ensureSocketReady();
            if (request !== sessionRequest || chatting.value || conversation.sendingContinuation.value) return;
    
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
            beginStreamingAssistantMessage(assistantMessageId, conversation);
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
            if (request !== sessionRequest) return;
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
        contextUsage,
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
        workspace,
        openWritingWorkspace,
        openWorkspaceArticle,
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
        editableTail,
        editAndResend,
        restoreEditedTail,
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
        isSessionRunning,
        openSessionHistory,
        branchSource,
        branchingMessageId,
        branchFromAnswer,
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
        rejectCandidateVersion
    };
});
