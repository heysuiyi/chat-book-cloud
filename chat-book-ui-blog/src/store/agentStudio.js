import { displayModelName, useAgentModelsStore } from '@/store/agentModels.js';
import { useWritingPermissions } from './writingPermissions.js';
import { createAgentHistory } from './agentHistory.js';
import { watchAgentRun } from './agentRunWatch.js';
import { defineStore } from 'pinia';
import { computed, reactive, ref, shallowReactive, shallowRef, watch } from 'vue';
import { notify } from '@/utils/feedback.js';
import { ARTICLE_STATUS } from '@/views/creator/_utils/constants.js';

import { API_CONFIG } from '@/config/index.js';
import { getAccessToken } from '@/utils/token.js';
import SocketService, { formatWsUrl } from '@/utils/websocket.js';
import {
    AGENT_ASSISTANT_ACTION,
    AGENT_DRAFT_READINESS,
    AGENT_SCENE_TYPE,
    branchAgentSession,
    buildStreamingDraftPreview,
    createAgentSession,
    decideAgentTool,
    deleteAgentSession,
    getAgentSessionDetail,
    getWorkspaceContext,
    bindSessionArticle,
    getAgentWorkspace,
    saveAgentWorkspace,
    deleteAgentWorkspace,
    moveAgentSession,
    normalizeAssistantAction,
    normalizeAgentDraft,
    normalizeDraftReadiness,
    normalizeSceneType,
    restoreAgentMessage,
    stageProjectInputs
} from '@/views/creator/_domain/agent.js';
import {
    AGENT_MESSAGE_TYPE,
    buildInteractionResponsePayload,
    buildInteractionResponseSummary,
    extractInteractionResponse,
    isInteractionResponseMessage
} from '@/views/creator/_domain/agent-interaction.js';
import {
    AGENT_MESSAGE_MAX_LENGTH,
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
const CHAT_PREVIEW_SETTLE_DELAY_MS = 360;
const RUN_PROGRESS_EVENTS = new Set([
    AGENT_RUNTIME_EVENT.MESSAGE_STARTED, AGENT_RUNTIME_EVENT.MESSAGE_STATUS, AGENT_RUNTIME_EVENT.MESSAGE_DELTA,
    AGENT_RUNTIME_EVENT.ARTIFACT_STARTED, AGENT_RUNTIME_EVENT.ARTIFACT_STATUS, AGENT_RUNTIME_EVENT.ARTIFACT_DELTA
]);

function createRequestId() {
    return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

const SCENE_LABELS = Object.freeze({
    [AGENT_SCENE_TYPE.DISCUSS]: '讨论共创',
    [AGENT_SCENE_TYPE.LEARN]: '学习整理',
    [AGENT_SCENE_TYPE.DRAFT]: '首稿生成',
    [AGENT_SCENE_TYPE.EDIT]: '智能编辑'
});

function normalizeNotebook(notebook = {}) {
    return {
        ...notebook,
        currentScene: normalizeSceneType(notebook.currentScene, AGENT_SCENE_TYPE.DISCUSS),
        draftReadiness: normalizeDraftReadiness(notebook.draftReadiness, AGENT_DRAFT_READINESS.NOT_READY),
        nextSuggestedAction: normalizeAssistantAction(notebook.nextSuggestedAction, AGENT_ASSISTANT_ACTION.ASK)
    };
}

function createConversation(id = null, workspaceId = null) {
    return {
        id,
        loaded: false,
        draftApprovalId: null,
        pendingApproval: ref(null),
        decidingDraft: ref(false),
        sendingContinuation: ref(false),
        session: ref(null),
        sessionTitle: ref(DEFAULT_SESSION_TITLE),
        messages: ref([]),
        pendingEdit: null,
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
        chatWatch: null,
        draftWatch: null,
        chatConnectionNotice: ref(''),
        draftConnectionNotice: ref(''),
        interruptingChat: ref(false),
        interruptingDraft: ref(false),
        openPlanDocument: ref(null),
        context: ref(null),
        contextRequest: 0,
        binding: null,
        // Removing a workspace must not swap this unsent message with another chat's input.
        draftScope: workspaceId ? 'workspace-' + workspaceId : null,
        pendingWorkspaceId: ref(workspaceId),
        pendingArticleId: ref(null),
        workspace: ref({ visible: false, tabs: ['new'], tab: 'new', article: null, pending: null }),
        queuedPreviewTokens: [],
        previewPlaybackTimer: null,
        pendingCompletionPayload: null,
        completionPlaybackBudget: 0,
        previewSettleTimer: null,
    };
}

export const useAgentStudioStore = defineStore('agentStudio', () => {
    const modelPreferences = useAgentModelsStore();
    const permissions = useWritingPermissions();
    // Basic States
    const loadingSession = ref(false);
    const creatingSession = ref(false);
    // Context
    const conversations = shallowReactive(new Map());
    const activeConversation = shallowRef(createConversation());
    const activeField = (key) => computed({
        get: () => activeConversation.value[key].value,
        set: (value) => { activeConversation.value[key].value = value; }
    });
    const session = activeField('session');
    const pendingApproval = activeField('pendingApproval');
    const interruptingChat = activeField('interruptingChat');
    const sessionId = ref(null);
    let sessionRequest = 0;
    const messageDrafts = reactive(new Map());
    const pendingWorkspaceId = activeField('pendingWorkspaceId');
    const activeWorkspaceId = computed(() => sessionId.value ? session.value?.workspaceId ?? null : pendingWorkspaceId.value);
    const messageKey = computed(() => {
        if (sessionId.value) return sessionId.value;
        const space = activeConversation.value.draftScope;
        return targetArticleId.value ? (space ?? '') + 'article-' + targetArticleId.value : space;
    });
    const activeMessageDraft = computed(() => messageDrafts.get(messageKey.value));
    const projectFiles = computed(() => activeMessageDraft.value?.files ?? []);
    function setProjectFiles(files) {
        if (activeMessageDraft.value?.sending) return;
        if (!activeMessageDraft.value) messageDrafts.set(messageKey.value, { text: '', sending: false });
        activeMessageDraft.value.files = files;
        if (files.length) activeMessageDraft.value.requestedTool = null;
    }
    const messageDraft = computed({
        get: () => activeMessageDraft.value?.text ?? '',
        set(text) {
            const draft = activeMessageDraft.value;
            if (draft) {
                draft.text = text;
                draft.suggested = false;
                draft.requestedTool = null;
                if (!text) draft.edit = null;
            }
            else if (text) messageDrafts.set(messageKey.value, { text, sending: false });
        }
    });
    const sendingMessageDraft = computed(() => activeMessageDraft.value?.sending ?? false);
    function stageToolRequest(text, toolId) {
        messageDraft.value = text;
        if (activeMessageDraft.value) activeMessageDraft.value.edit = null;
        if (text && !projectFiles.value.length && ['read_writing_plan', 'read_article_draft', 'review_draft', 'open_draft_editor', 'publish_article_draft'].includes(toolId)) {
            activeMessageDraft.value.requestedTool = toolId;
        }
    }
    const draftPrompt = '请按刚才确认的写作计划生成首稿。';
    function suggestNextMessage(conversation, text) {
        if (conversation !== activeConversation.value || messageDraft.value || sendingMessageDraft.value) return;
        const panel = conversation.workspace.value;
        if (panel.pending || panel.article?.dirty || panel.article?.saving) return;
        messageDraft.value = text;
        activeMessageDraft.value.suggested = true;
    }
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
    const workspaceContext = activeField('context');
    // A saved canvas can be open next to a chat without becoming its tool target.
    const pendingArticleId = activeField('pendingArticleId');
    const targetArticleId = computed(() => sessionId.value ? session.value?.articleId ?? null : pendingArticleId.value);
    const targetArticleTitle = computed(() => workspace.value.article?.saved?.title ?? workspaceContext.value?.title
        ?? draft.value?.title ?? '');

    function applyContext(conversation, context) {
        conversation.context.value = context;
        if (context?.plan) conversation.openPlanDocument.value = { ...context.plan, sessionId: conversation.id };
    }

    watch(messageKey, (key, previous) => {
        const initial = activeConversation.value.draftScope;
        if (previous === initial && key && workspace.value.article?.saved && messageDrafts.has(initial)) {
            messageDrafts.set(key, messageDrafts.get(initial));
            messageDrafts.delete(initial);
        }
    });

    async function refreshWorkspaceContext() {
        const conversation = activeConversation.value;
        if (conversation.workspace.value.article?.moderationId) return;
        const articleId = targetArticleId.value;
        const serial = ++conversation.contextRequest;
        try {
            const context = await getWorkspaceContext(conversation.id, articleId);
            if (conversation.contextRequest !== serial || conversation !== activeConversation.value
                || (context?.articleId ?? null) !== articleId || !Array.isArray(context?.tools)) return;
            applyContext(conversation, context);
        } catch {
            if (conversation.contextRequest === serial) conversation.context.value = null;
        }
    }

    async function useCanvasArticle() {
        const conversation = activeConversation.value;
        const article = workspace.value.article;
        const articleId = article?.articleId;
        if (targetArticleId.value || !articleId || !article.saved || creatingSession.value || loadingSession.value
            || article.moderationId || article.dirty || article.saving || isConversationRunning(conversation)) return false;
        if (!conversation.id) {
            await openWorkspace(activeWorkspaceId.value, articleId);
            return targetArticleId.value === articleId;
        }
        if (!session.value) return false;
        if (conversation.binding) return conversation.binding;
        const epoch = historyEpoch;
        const serial = ++conversation.contextRequest;
        conversation.context.value = null;
        conversation.binding = bindSessionArticle(conversation.id, articleId).then(context => {
            if (context?.articleId !== articleId) throw new Error('文章未关联');
            if (epoch !== historyEpoch) return false;
            conversation.session.value.articleId = articleId;
            applyWritingNotebook({ ...conversation.writingNotebook.value, mode: 'WRITING' }, conversation);
            syncSessionHistory(conversation);
            if (serial === conversation.contextRequest) applyContext(conversation, context);
            return true;
        }).catch(() => {
            notifyActiveConversation(conversation, '无法在当前对话中使用这篇文章，请稍后重试。');
            if (activeConversation.value === conversation) void refreshWorkspaceContext();
            return false;
        }).finally(() => { conversation.binding = null; });
        return conversation.binding;
    }

    // Autosave persists the manuscript only. It must never move a chat or grant a tool access.
    watch(() => workspace.value.article?.saved, async saved => {
        if (!saved) return;
        const conversation = activeConversation.value;
        const { articleId, moderationId } = workspace.value.article;
        if (!articleId || moderationId) return;
        if (workspaceContext.value?.articleId === articleId) {
            const status = Object.keys(ARTICLE_STATUS).find(key => ARTICLE_STATUS[key] === saved.status);
            Object.assign(workspaceContext.value, { title: saved.title, versionNo: saved.versionNo, status });
        }
        if (!conversation.id && !creatingSession.value && !saved.leaving && router.currentRoute?.value.query.articleId === 'new') {
            await router.replace({ name: 'AgentStudio', query: studioQuery(activeWorkspaceId.value, articleId) });
        } else if (targetArticleId.value === articleId) void refreshWorkspaceContext();
    });

    // Tabs are views of one conversation. Closing a view never discards its live editor.
    function openTab(panel, tab) {
        if (tab !== 'new') panel.tabs = panel.tabs.filter(key => key !== 'new');
        if (!panel.tabs.includes(tab)) panel.tabs.push(tab);
        panel.tab = tab;
        panel.visible = true;
    }

    function closeWorkspaceTab(tab) {
        const panel = workspace.value;
        const index = panel.tabs.indexOf(tab);
        if (index < 0) return;
        panel.tabs.splice(index, 1);
        if (!panel.tabs.length) {
            panel.tabs.push('new');
            if (tab === 'new') panel.visible = false;
        }
        if (panel.tab === tab) panel.tab = panel.tabs[Math.min(index, panel.tabs.length - 1)];
    }

    function revealArticle(panel) {
        if (!panel.article && panel.tabs.length === 1 && panel.tab === 'new') openTab(panel, 'outline');
        openTab(panel, 'article');
    }

    function showArticle(conversation, articleId, { seed = null, refresh = false, moderationId = null, reveal = true } = {}) {
        const panel = conversation.workspace.value;
        if (reveal) revealArticle(panel);
        if (panel.article && !refresh && panel.article.articleId === articleId && panel.article.moderationId === moderationId) return;
        const next = { key: Symbol('article'), articleId, moderationId, seed, dirty: false, saving: false };
        // A tool or a background generation must never replace edits in progress.
        if (panel.article?.dirty || panel.article?.saving) panel.pending = next;
        else {
            panel.article = next;
            panel.pending = null;
        }
    }

    function openWritingWorkspace(tab = 'article') {
        const panel = workspace.value;
        openTab(panel, tab);
        if (tab === 'article' && !panel.article && !generatingDraft.value) {
            showArticle(activeConversation.value, targetArticleId.value, { seed: draft.value, reveal: false });
        }
    }

    function openWorkspaceArticle(articleId, moderationId = null) {
        if (session.value && session.value.articleId !== articleId) return;
        if (!sessionId.value) pendingArticleId.value = moderationId ? null : articleId;
        showArticle(activeConversation.value, articleId, { moderationId, refresh: !articleId });
    }

    const currentScene = activeField('currentScene');
    const nextScene = activeField('nextScene');
    const draftReadiness = activeField('draftReadiness');
    const assistantAction = activeField('assistantAction');
    const switchReason = activeField('switchReason');

    let historyEpoch = 0;
    const { bindings: history, upsertSessionHistory, forgetSession, clearHistory, recordWorkspace, forgetWorkspace } = createAgentHistory();
    const { refreshSessionHistory, loadWorkspaceSessions, workspaceThreads, workspaces } = history;
    const selectedWorkspace = ref(null);
    const activeWorkspace = computed(() => workspaces.value.find(row => row.id === activeWorkspaceId.value)
        ?? (selectedWorkspace.value?.id === activeWorkspaceId.value ? selectedWorkspace.value : null));

    watch(activeWorkspaceId, async (id, previous, onCleanup) => {
        selectedWorkspace.value = null;
        if (!id) return;
        if (!workspaceThreads[id]?.number && !workspaceThreads[id]?.loading) void loadWorkspaceSessions(id);
        if (activeWorkspace.value) {
            selectedWorkspace.value = activeWorkspace.value;
            return;
        }
        let cancelled = false;
        onCleanup(() => { cancelled = true; });
        try {
            const space = await getAgentWorkspace(id);
            if (!cancelled && space?.id === id) selectedWorkspace.value = space;
        } catch {
            if (!cancelled) notify.error('无法打开工作区，请检查工作区是否还存在');
        }
    });
    const deletingSessionId = ref(null);
    
    // Draft states
    const draft = activeField('draft');
    const chatRun = activeField('chatRun');
    const contextUsage = activeField('contextUsage');
    const draftRun = activeField('draftRun');
    const chatPreviewSettled = activeField('chatPreviewSettled');

    // WebSocket Internals (not reactive)
    let socketService = null;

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

    // 历史消息只在内容或表单响应变化时重新筛选，避免逐帧遍历整个会话。
    const transcript = computed(() => messages.value
        .filter(message => message.messageType !== AGENT_MESSAGE_TYPE.TOOL_RESULT && !isInteractionResponseMessage(message))
        .map(message => {
            if (message.role !== 'assistant' || message.messageType !== AGENT_MESSAGE_TYPE.INTERACTIVE_FORM) return message;
            const formId = message.payload?.formId;
            return { ...message, interactionResponse: interactionResponseMap.value.get(formId) ?? null };
        }));
    const previewId = computed(() => chatRun.value.meta?.messageId);
    const previewIndex = computed(() => {
        const id = previewId.value;
        return id ? transcript.value.findLastIndex(item => item.streaming && item.id === id) : -1;
    });
    const visibleMessages = computed(() => {
        const index = previewIndex.value;
        if (index < 0) return transcript.value;
        const rows = transcript.value.slice();
        const content = getStreamingPreviewText();
        rows[index] = { ...rows[index], content, previewText: content, previewParts: chatRun.value.previewParts };
        return rows;
    });

    const hasMessages = computed(() => transcript.value.length > 0);
    const hasDraft = computed(() => Boolean(draft.value?.draftId));
    const hasPendingInteractiveForm = computed(() => writingNotebook.value?.mode !== 'CHAT' && transcript.value.some((message) =>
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
            || isActiveRun(chatRun.value) || isActiveRun(draftRun.value)) return null;
        const last = messages.value.at(-1);
        const reply = last?.role === 'user' || last?.failedPreview ? null : last;
        const user = messages.value.at(last?.role === 'user' ? -1 : -2);
        if (user?.role !== 'user' || user.messageType !== AGENT_MESSAGE_TYPE.TEXT || extractInteractionResponse(user)) return null;
        if (!reply) {
            if (user.serverId) return { messageId: user.serverId, replyId: null, canRestore: false };
            return user.requestId ? { messageId: user.id, requestId: user.requestId, replyId: null, canRestore: false } : null;
        }
        const linked = hasDraft.value || session.value?.articleId || session.value?.sceneType === AGENT_SCENE_TYPE.EDIT;
        if (!user.serverId || reply.role !== 'assistant' || !reply.serverId || reply.streaming
            || reply.messageType !== AGENT_MESSAGE_TYPE.TEXT || reply.payload?.directReply !== true
            || (reply.payload.replyToMessageId == null ? linked : reply.payload.replyToMessageId !== user.serverId)) return null;
        return { messageId: user.serverId, replyId: reply.serverId, canRestore: user.payload?.edited === true };
    });
    const currentSceneLabel = computed(() => SCENE_LABELS[currentScene.value] || '讨论共创');
    const streamingDraftPreview = computed(() => {
        if (!generatingDraft.value) {
            return null;
        }
        return draftRun.value.artifactPreview;
    });

    const chatting = computed(() => isActiveRun(chatRun.value));
    const generatingDraft = computed(() => isActiveRun(draftRun.value));
    const interruptingDraft = activeField('interruptingDraft');
    const chatConnectionNotice = activeField('chatConnectionNotice');
    const chatStreamingStatusText = computed(() => chatConnectionNotice.value || chatRun.value.statusText || '');
    const draftStreamingStatusText = computed(() => activeConversation.value.draftConnectionNotice.value || draftRun.value.statusText || '');

    const sessionStatusLabel = computed(() => {
        if (loadingSession.value) return '正在恢复';
        if (interruptingChat.value) return '正在停止回复';
        if (chatRun.value.status === AGENT_RUN_STATUS.QUEUED) return chatStreamingStatusText.value;
        if (draftRun.value.status === AGENT_RUN_STATUS.QUEUED) return draftStreamingStatusText.value;
        if (chatting.value && chatPreviewSettled.value) return '正在同步结果';
        if (chatting.value) return `${currentSceneLabel.value}中`;
        if (chatRun.value.status === AGENT_RUN_STATUS.STOPPED) return '已停止回复';
        if (generatingDraft.value) return '正在生成文章草稿';
        if (sessionId.value) return `${currentSceneLabel.value}已激活`;
        return '尚未开始讨论';
    });

    // Message Utilities
    const findMessageIndex = (messageId, conversation = activeConversation.value) => conversation.messages.value.findLastIndex((item) => item.id === messageId);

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
        for (const token of nextTokens) conversation.queuedPreviewTokens.push(token);
        if (!getStreamingPreviewText(conversation) && conversation.previewPlaybackTimer == null) {
            flushPreviewPlayback(conversation);
        } else {
            schedulePreviewPlayback(conversation);
        }
    };

    const hasPendingPreviewPlayback = (conversation) => conversation.queuedPreviewTokens.length > 0 || conversation.previewPlaybackTimer != null;

    // 已收到完成事件时，只剩本地逐字显示。打断或断线都不能撤销已保存的问答。
    const finishPendingPlayback = (conversation) => {
        if (!conversation.pendingCompletionPayload) return false;
        conversation.completionPlaybackBudget = Infinity;
        flushPreviewPlayback(conversation);
        return true;
    };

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
        conversation.chatWatch?.dispose();
        conversation.chatWatch = null;
        conversation.interruptingChat.value = false;
        resetPreviewPlayback(conversation);
        conversation.pendingEdit = null;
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

    const syncSessionHistory = (conversation, overrides = {}) => {
        if (!conversation.id) {
            return;
        }
        upsertSessionHistory({
            id: conversation.id,
            title: overrides.title ?? conversation.sessionTitle.value ?? conversation.session.value?.title ?? DEFAULT_SESSION_TITLE,
            sceneType: overrides.sceneType ?? conversation.currentScene.value ?? conversation.session.value?.sceneType,
            status: overrides.status ?? conversation.session.value?.status ?? 'ACTIVE',
            workspaceId: conversation.session.value?.workspaceId ?? null,
            articleId: overrides.articleId ?? conversation.session.value?.articleId ?? null,
            createTime: overrides.createTime ?? conversation.session.value?.createTime ?? '',
            updateTime: overrides.updateTime ?? new Date().toISOString()
        });
    };

    const syncActiveSessionHistory = overrides => syncSessionHistory(activeConversation.value, overrides);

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
        conversation.draftWatch?.dispose();
        conversation.draftWatch = null;
        conversation.interruptingDraft.value = false;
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
            return;
        }

        const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
        if (messageIndex >= 0) {
            const user = conversation.messages.value[messageIndex - 1];
            if (conversation.pendingEdit && completionPayload.userMessage) {
                conversation.messages.value[messageIndex - 1] = normalizeMessage(completionPayload.userMessage);
            } else if (completionPayload.userMessageId && user?.role === 'user' && !user.serverId) {
                user.serverId = completionPayload.userMessageId;
            }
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
    };

    const rollbackEdit = (conversation, assistantIndex) => {
        if (!conversation.pendingEdit || assistantIndex < 1) return false;
        conversation.messages.value.splice(assistantIndex - 1, 2, ...conversation.pendingEdit);
        return true;
    };

    const discardStreamingMessage = (errorMessage = '', conversation = activeConversation.value) => {
        const streamingAssistantMessageId = getStreamingAssistantMessageId(conversation);
        if (!streamingAssistantMessageId) {
            conversation.chatRun.value = failMessageRun(conversation.chatRun.value, errorMessage);
            clearStreamingState({}, conversation);
            return;
        }

        const messageIndex = findMessageIndex(streamingAssistantMessageId, conversation);
        if (messageIndex >= 0 && !rollbackEdit(conversation, messageIndex)) {
            const current = conversation.messages.value[messageIndex];
            const previewText = getStreamingPreviewText(conversation);
            if (!current.content && !previewText) {
                conversation.messages.value.splice(messageIndex, 1);
            } else {
                conversation.messages.value[messageIndex] = {
                    ...current,
                    content: current.content || previewText,
                    failedPreview: true,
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
            const user = conversation.messages.value[messageIndex - 1];
            if (messageIndex >= 0 && !rollbackEdit(conversation, messageIndex)) {
                conversation.messages.value.splice(messageIndex, 1);
            }
            // 只把本次中断的文本问题放回空输入框，保留作者已经另写的下一条消息。
            if (user?.role === 'user' && user.messageType === AGENT_MESSAGE_TYPE.TEXT && !extractInteractionResponse(user)
                && !messageDrafts.get(conversation.id)?.text?.trim()) {
                messageDrafts.set(conversation.id, {
                    text: user.content, sending: false, suggested: true,
                    edit: { messageId: user.serverId ?? user.id, requestId: user.serverId ? null : user.requestId }
                });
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
        const wsUrl = formatWsUrl(API_CONFIG.baseURL || '/');
        return `${wsUrl}/api/agent/ws`;
    };

    const conversationForEvent = (event, kind) => {
        const conversation = conversations.get(Number(event?.sessionId));
        if (!conversation) return null;
        const run = kind === AGENT_RUN_KIND.CHAT ? conversation.chatRun.value : conversation.draftRun.value;
        return isActiveRun(run) && matchesRunRequest(run, event) ? conversation : null;
    };

    const notifyActiveConversation = (conversation, message) => {
        if (conversation === activeConversation.value) notify.error(message);
    };

    function restoreMessages(conversation, rows) {
        const known = new Map(conversation.messages.value.map(message => [message.serverId, message.activity]));
        conversation.messages.value = rows.map(raw => {
            const message = normalizeMessage(raw);
            message.activity = mergeMessageActivity(
                mergeMessageActivity(message.activity, known.get(message.serverId)),
                conversation.pendingActivities.get(message.serverId)
            );
            return message;
        });
        conversation.contextUsage.value = conversation.messages.value.findLast(message => message.role === 'assistant')?.contextUsage ?? null;
        conversation.pendingActivities.clear();
    }

    function reconcileChat(conversation, detail) {
        conversation.pendingApproval.value = detail?.pendingApproval ?? null;
        // 即使两个页面发送相同的问题，也只接受服务端按本次 requestId 匹配的结果。
        const saved = detail?.recoveredMessageId
            ? detail.messages?.find(item => item.id === detail.recoveredMessageId) : null;
        const question = conversation.messages.value.at(-2);
        const plainQuestion = question?.role === 'user' && !extractInteractionResponse(question);
        if (saved?.role === 'ASSISTANT') {
            restoreMessages(conversation, detail.messages);
            applyWritingNotebook(detail.writingNotebook, conversation);
            applyScenePayload({ currentScene: detail.session.sceneType }, null, conversation);
            conversation.chatRun.value = completeMessageRun(conversation.chatRun.value, { statusText: '回复已同步' });
            clearStreamingState({}, conversation);
            syncSessionHistory(conversation);
            return;
        }
        const reason = '未能确认回复结果，请检查对话记录后重试';
        const persisted = plainQuestion && saved?.role === 'USER' && saved === detail.messages.at(-1);
        if (plainQuestion && !messageDrafts.get(conversation.id)?.text?.trim()) {
            messageDrafts.set(conversation.id, {
                text: question.content, sending: false,
                edit: persisted ? { messageId: saved.id } : null
            });
        }
        discardStreamingMessage(reason, conversation);
        if (persisted) restoreMessages(conversation, detail.messages);
        notifyActiveConversation(conversation, reason);
    }

    function reconcileDraft(conversation, detail) {
        const approvalId = conversation.draftApprovalId;
        conversation.draftApprovalId = null;
        // 只更新已落库的审批状态，不覆盖并行中的聊天。
        const messagesById = new Map(conversation.messages.value.map(message => [message.serverId, message]));
        for (const row of detail?.messages ?? []) {
            const message = messagesById.get(row.id);
            if (message?.activity) message.activity = mergeMessageActivity(message.activity, normalizeMessage(row).activity);
        }
        if (detail?.draft?.articleId && detail.draft.articleId === detail.session.articleId) {
            const saved = normalizeAgentDraft(detail.draft);
            conversation.draft.value = saved;
            conversation.session.value.articleId = saved.articleId;
            applyWritingNotebook(detail.writingNotebook, conversation);
            applyContext(conversation, detail.workspace);
            showArticle(conversation, saved.articleId, { seed: saved, refresh: true, reveal: false });
            conversation.draftRun.value = completeArtifactRun(conversation.draftRun.value, {
                finalArtifact: saved, statusText: '首稿已同步'
            });
            if (approvalId && detail.pendingApproval?.ready && detail.pendingApproval.approvalId === approvalId) {
                void continueAfterApproval(conversation, approvalId);
            }
            syncSessionHistory(conversation);
        } else {
            const reason = '未能确认首稿生成结果，请检查工作区后重试';
            conversation.draftRun.value = failArtifactRun(conversation.draftRun.value, reason);
            notifyActiveConversation(conversation, reason);
        }
        resetDraftStreamingState({ resetRuntime: false }, conversation);
    }

    function monitorRun(conversation, kind) {
        const isChat = kind === AGENT_RUN_KIND.CHAT;
        const run = isChat ? conversation.chatRun : conversation.draftRun;
        const interrupting = isChat ? conversation.interruptingChat : conversation.interruptingDraft;
        const notice = isChat ? conversation.chatConnectionNotice : conversation.draftConnectionNotice;
        const key = isChat ? 'chatWatch' : 'draftWatch';
        const sessionId = conversation.id;
        const requestId = run.value.runId;
        conversation[key]?.dispose();
        conversation[key] = watchAgentRun({
            probe: () => socketService?.send(AGENT_RUNTIME_COMMAND.RUN_RESUME, { kind, sessionId, requestId }),
            readHistory: () => getAgentSessionDetail(sessionId, isChat ? requestId : undefined),
            setNotice: text => { notice.value = text; },
            releaseStop() {
                if (!interrupting.value) return;
                interrupting.value = false;
                notifyActiveConversation(conversation, '尚未确认停止，任务仍在运行，请再次点击停止');
            },
            reconcile(detail) {
                if (conversations.get(sessionId) !== conversation || run.value.runId !== requestId || !isActiveRun(run.value)) return;
                const saved = detail?.session?.id === sessionId ? detail : null;
                if (isChat) reconcileChat(conversation, saved);
                else reconcileDraft(conversation, saved);
            }
        });
    }

    const connectWebSocket = () => {
        if (socketService) return socketService;

        const socket = new SocketService(resolveAgentSocketUrl(), getAccessToken);
        socketService = socket;
        const runWatch = (conversation, kind) => kind === AGENT_RUN_KIND.CHAT ? conversation.chatWatch : conversation.draftWatch;
        socket.on(AGENT_RUNTIME_EVENT.RUN_STATE, payload => {
            if (socketService !== socket || typeof payload?.active !== 'boolean'
                || ![AGENT_RUN_KIND.CHAT, AGENT_RUN_KIND.DRAFT].includes(payload.kind)) return;
            const conversation = conversationForEvent(payload, payload.kind);
            if (conversation) runWatch(conversation, payload.kind)?.state(payload.active);
        });
        const onRunEvent = (event, kind, apply) => {
            socket.on(event, (payload = {}) => {
                if (socketService !== socket) return;
                const conversation = conversationForEvent(payload, kind);
                if (!conversation || (kind === AGENT_RUN_KIND.CHAT && conversation.pendingCompletionPayload)) return;
                if (RUN_PROGRESS_EVENTS.has(event)) runWatch(conversation, kind)?.progress();
                apply(payload, conversation);
            });
        };
        const updateModelDispatch = (run, payload) => {
            const { providerId, modelId } = payload;
            const providerLabel = modelPreferences.providers.find(provider => provider.id === providerId)?.label || providerId;
            const apply = model => {
                run.value = applyModelDispatch(run.value, payload, providerLabel, model && displayModelName(model));
            };
            const model = modelId && modelPreferences.modelsFor(providerId).find(item => item.id === modelId);
            apply(model);
            // 自动分流可能使用尚未加载的任务模型。目录迟到时不能覆盖后续进度。
            if (providerId && modelId && !model && !modelPreferences.catalogs[providerId]) {
                const dispatched = run.value;
                void modelPreferences.loadCatalog(providerId).then(catalog => {
                    const match = catalog?.models?.find(item => item.id === modelId);
                    if (match && run.value === dispatched) apply(match);
                });
            }
        };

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
            updateModelDispatch(conversation.chatRun, payload);
        });

        socket.on(AGENT_RUNTIME_EVENT.MESSAGE_ACTIVITY, (payload = {}) => {
            if (socketService !== socket || !payload) return;
            if (payload.messageId != null && payload.activity) {
                const conversation = conversations.get(Number(payload.sessionId));
                if (!conversation) return;
                const messageId = Number(payload.messageId);
                const message = conversation.messages.value.find(item => item.serverId === messageId);
                if (message) {
                    message.activity = mergeMessageActivity(message.activity, payload.activity);
                    const pending = conversation.pendingApproval.value;
                    const step = pending && message.activity?.items?.find(item => item.approvalId === pending.approvalId);
                    if (step?.status === 'rejected') conversation.pendingApproval.value = null;
                    if (step?.status === 'completed') conversation.pendingApproval.value = { ...pending, ready: true };
                } else if (!conversation.loaded || isActiveRun(conversation.chatRun.value)
                    || (conversation === activeConversation.value && loadingSession.value)) {
                    const previous = conversation.pendingActivities.get(messageId);
                    conversation.pendingActivities.set(messageId, mergeMessageActivity(previous, payload.activity));
                }
                return;
            }
            const conversation = conversationForEvent(payload, AGENT_RUN_KIND.CHAT);
            if (!conversation) return;
            conversation.chatWatch?.progress();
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
            conversation.chatWatch?.dispose();
            conversation.interruptingChat.value = false;
            conversation.contextUsage.value = normalizeContextUsage(payload.contextUsage);
            const card = payload.finalMessage && normalizeMessage(payload.finalMessage);
            conversation.pendingApproval.value = card?.messageType === AGENT_MESSAGE_TYPE.TOOL_APPROVAL && card.payload?.approvalId
                ? { approvalId: card.payload.approvalId, ready: false } : null;
            applyWritingNotebook(payload.writingNotebook, conversation);
            const operation = payload.finalMessage?.payload?.operation;
            if (operation) applyCompletedOperation(conversation, operation);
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
            });
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_FAILED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            if (payload.message?.includes('账号权限已变化')) void permissions.loadPermissions();
            console.error('[Agent Studio] Message failed:', payload.message);
            conversation.interruptingChat.value = false;
            discardStreamingMessage(payload.message || '发送失败,请稍后重试', conversation);
            notifyActiveConversation(conversation, payload.message || '发送失败,请稍后重试');
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STOPPED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.interruptingChat.value = false;
            stopStreamingMessage(payload.statusText || '已停止回复，你可以修改后重新发送', conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.MESSAGE_STOP_FAILED, AGENT_RUN_KIND.CHAT, (payload, conversation) => {
            conversation.interruptingChat.value = false;
            conversation.chatWatch?.stopFailed();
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
                updateModelDispatch(conversation.draftRun, payload);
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
            conversation.draftRun.value = completeArtifactRun(conversation.draftRun.value, {
                sessionId: payload.sessionId ?? conversation.id,
                artifactPreview: conversation.draftRun.value.artifactPreview,
                finalArtifact: conversation.draft.value,
                statusText: '首稿已生成'
            });
            resetDraftStreamingState({ resetRuntime: false }, conversation);
        
            if (conversation.session.value) {
                conversation.session.value.articleId = conversation.draft.value?.articleId ?? null;
            }
            if (generated.articleId) {
                conversation.context.value = null;
                suggestNextMessage(conversation, '请检查首稿的开头，给出一句更具体的修改建议。');
                if (conversation === activeConversation.value) void refreshWorkspaceContext();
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
            if (approvalId) void continueAfterApproval(conversation, approvalId);
        
            syncSessionHistory(conversation, {
                sceneType: payload.currentScene ?? AGENT_SCENE_TYPE.DRAFT,
                articleId: conversation.draft.value?.articleId ?? null,
                updateTime: new Date().toISOString()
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
            else if (!conversation.workspace.value.article && conversation.openPlanDocument.value) {
                const panel = conversation.workspace.value;
                if (panel.visible && panel.tab === 'article') openTab(panel, 'outline');
                suggestNextMessage(conversation, draftPrompt);
            }
            conversation.draftRun.value = stopArtifactRun(conversation.draftRun.value, payload.statusText || '已停止生成');
            resetDraftStreamingState({ resetRuntime: false }, conversation);
        });

        onRunEvent(AGENT_RUNTIME_EVENT.ARTIFACT_STOP_FAILED, AGENT_RUN_KIND.DRAFT, (payload, conversation) => {
            conversation.interruptingDraft.value = false;
            conversation.draftWatch?.stopFailed();
            notifyActiveConversation(conversation, payload.message || '暂时无法确认停止生成，请重试');
        });

        socket.onClose(() => {
            if (socketService !== socket) return;
            for (const conversation of conversations.values()) {
                if (!finishPendingPlayback(conversation)) conversation.chatWatch?.offline();
                conversation.draftWatch?.offline();
            }
        });

        socket.onOpen(() => {
            if (socketService !== socket) return;
            for (const conversation of conversations.values()) {
                conversation.chatWatch?.connected();
                conversation.draftWatch?.connected();
            }
        });

        socket.connect();
        return socket;
    };

    const ensureSocketReady = async () => {
        const service = connectWebSocket();
        if (!service.isConnected()) await service.whenOpen();
        if (service !== socketService || !service.isConnected()) throw new Error('Agent WebSocket 未连接');
        return service;
    };

    const prepareModelRequest = async () => {
        const [service] = await Promise.all([
            ensureSocketReady(),
            modelPreferences.selection && modelPreferences.ensureActiveCatalog()
        ]);
        return { service, modelSelection: modelPreferences.requestSelection };
    };

    const disconnectWebSocket = () => {
        historyEpoch++;
        clearHistory();
        messageDrafts.clear();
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

    // Actions
    const isConversationRunning = (conversation) => !!conversation &&
        (isActiveRun(conversation.chatRun.value) || isActiveRun(conversation.draftRun.value)
            || conversation.decidingDraft.value || conversation.sendingContinuation.value);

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
    };

    const resetStudioState = (articleId = null, workspaceId = null) => {
        const next = createConversation(null, workspaceId);
        if (articleId && workspace.value.article?.articleId === articleId && !workspace.value.article.moderationId) {
            next.workspace.value.article = workspace.value.article;
        }
        activateConversation(next);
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
            forgetSession(targetSessionId);
            if (Number(router.currentRoute.value.params.sessionId) === targetSessionId) {
                const articleId = workspaceContext.value?.status === 'UNAVAILABLE' ? null : targetArticleId.value;
                const query = studioQuery(activeWorkspaceId.value, articleId);
                await router.replace({ name: 'AgentStudio', query });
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
            else if (session.value?.articleId) openWritingWorkspace();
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

    function studioQuery(workspaceId, articleId) {
        return { ...(workspaceId ? { workspaceId } : {}), ...(articleId ? { articleId } : {}) };
    }

    async function openWorkspace(workspaceId, articleId = null) {
        if (creatingSession.value) return;
        if (!sessionId.value && activeWorkspaceId.value === workspaceId && targetArticleId.value === articleId) {
            if (articleId) openWritingWorkspace();
            return;
        }
        await router.push({ name: 'AgentStudio', query: studioQuery(workspaceId, articleId) });
    }

    async function saveWorkspace(title, workspaceId = null) {
        const epoch = historyEpoch;
        const space = await saveAgentWorkspace(title, workspaceId);
        if (epoch !== historyEpoch) return null;
        if (!space?.id || (workspaceId && space.id !== workspaceId)) throw new Error('工作区保存失败');
        recordWorkspace(space);
        if (space.id === activeWorkspaceId.value) selectedWorkspace.value = space;
        return space.id;
    }

    async function moveSession(item, workspaceId) {
        const epoch = historyEpoch;
        await moveAgentSession(item.id, workspaceId);
        if (epoch !== historyEpoch) return;
        const conversation = conversations.get(item.id);
        if (conversation?.session.value) conversation.session.value.workspaceId = workspaceId;
        upsertSessionHistory({ ...item, workspaceId });
        await refreshSessionHistory();
    }

    async function deleteWorkspace(id) {
        const epoch = historyEpoch;
        await deleteAgentWorkspace(id);
        if (epoch !== historyEpoch) return;
        for (const conversation of conversations.values()) {
            if (conversation.session.value?.workspaceId === id) conversation.session.value.workspaceId = null;
        }
        forgetWorkspace(id);
        if (!sessionId.value && pendingWorkspaceId.value === id) {
            pendingWorkspaceId.value = null;
            const query = { ...router.currentRoute.value.query };
            delete query.workspaceId;
            await router.replace({ name: 'AgentStudio', query });
        }
        await refreshSessionHistory();
    }

    const branchSource = computed(() => activeConversation.value?.session.value?.branchSource ?? null);
    const branchingMessageId = ref(null);
    let branchRequest = null;

    const branchFromAnswer = async (message) => {
        const sourceId = sessionId.value;
        if (pendingApproval.value || loadingSession.value || creatingSession.value || branchingMessageId.value || !sourceId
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
            const current = workspace.value.article;
            if (current?.articleId && !current.moderationId && history.articleOfSession(id) === current.articleId) {
                revealArticle(conversation.workspace.value);
                conversation.workspace.value.article = current;
            }
            activateConversation(conversation);
            if (conversation.loaded) {
                if (conversation.session.value?.articleId) void refreshWorkspaceContext();
                return;
            }
        } else if (isSessionRunning(id)) return;
        const conversation = activeConversation.value;
        const request = ++sessionRequest;
        loadingSession.value = true;
        try {
            const detail = await getAgentSessionDetail(id);
            if (request !== sessionRequest) return;
            session.value = detail.session ? { ...detail.session, branchSource: detail.branchSource ?? null } : null;
            pendingApproval.value = detail.pendingApproval ?? null;
            sessionTitle.value = detail.session?.title || DEFAULT_SESSION_TITLE;
            restoreMessages(conversation, Array.isArray(detail.messages) ? detail.messages : []);
            notebook.value = null;
            writingNotebook.value = detail.writingNotebook ?? null;
            draft.value = detail.draft ? normalizeAgentDraft(detail.draft) : null;
            ++conversation.contextRequest;
            applyContext(conversation, detail.workspace ?? null);
            const articleId = detail.session?.articleId;
            if (articleId && detail.workspace?.status !== 'UNAVAILABLE') {
                const current = workspace.value.article;
                const changed = current?.versionNo && current.versionNo !== detail.workspace?.versionNo;
                showArticle(conversation, articleId, { refresh: Boolean(changed), seed: draft.value });
            }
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
        if (sessionId.value) {
            if (!session.value) return null;
            if (activeConversation.value.binding) return null;
            return sessionId.value;
        }
        if (creatingSession.value) return null;

        const request = sessionRequest;
        creatingSession.value = true;
        try {
            const seedTitle = Array.from(seedMessage.trim().replace(/\s+/g, ' ')).slice(0, 20).join('');
            const title = sessionHeading.value || seedTitle || DEFAULT_SESSION_TITLE;
            const articleId = targetArticleId.value;
            const workspaceId = activeWorkspaceId.value;
            const response = await createAgentSession({ title, ...studioQuery(workspaceId, articleId) });
            if (request !== sessionRequest) return null;
            if ((response.articleId ?? null) !== articleId || (response.workspaceId ?? null) !== workspaceId) {
                throw new Error('会话归属或稿件不一致');
            }
            const sceneType = articleId ? AGENT_SCENE_TYPE.EDIT : AGENT_SCENE_TYPE.DISCUSS;
            const now = new Date().toISOString();
            const newMessageDraft = messageDrafts.get(messageKey.value);
            if (newMessageDraft) {
                messageDrafts.set(response.sessionId, newMessageDraft);
                messageDrafts.delete(messageKey.value);
            }
            const conversation = activeConversation.value;
            conversation.id = response.sessionId;
            conversation.loaded = true;
            conversations.set(response.sessionId, conversation);
            sessionId.value = response.sessionId;
            session.value = {
                id: response.sessionId,
                title,
                sceneType,
                status: 'ACTIVE',
                workspaceId,
                articleId,
                createTime: now,
                updateTime: now
            };
            sessionTitle.value = title;
            writingNotebook.value = { mode: articleId ? 'WRITING' : 'CHAT', planVersion: 0, plan: null };
            notebook.value = normalizeNotebook({
                goal: title,
                currentScene: sceneType,
                draftReadiness: AGENT_DRAFT_READINESS.NOT_READY,
                nextSuggestedAction: AGENT_ASSISTANT_ACTION.ASK
            });
            applyScenePayload({
                currentScene: sceneType,
                nextScene: sceneType,
                draftReadiness: AGENT_DRAFT_READINESS.NOT_READY,
                assistantAction: AGENT_ASSISTANT_ACTION.ASK,
                switchReason: ''
            }, notebook.value);
            syncActiveSessionHistory({
                title,
                sceneType,
                createTime: now,
                updateTime: now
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
        if (!sessionId.value && !activeWorkspaceId.value && !router.currentRoute?.value.query.articleId) {
            if (workspace.value.article?.dirty || workspace.value.article?.saving) {
                return router.push({ name: 'AgentStudio', query: { focus: 'composer' } });
            }
            resetStudioState();
            void refreshWorkspaceContext();
        }
        messageDrafts.delete(null);
        await router.push({ name: 'AgentStudio' });
    };

    const sendMessage = async (content, toolResultApprovalId, requestedTool, files) => {
        if (loadingSession.value || (!content && !toolResultApprovalId)
            || (deletingSessionId.value && deletingSessionId.value === sessionId.value)) return false;
        if (pendingApproval.value && pendingApproval.value.approvalId !== toolResultApprovalId) {
            notify.warning(pendingApproval.value.ready ? '请先继续上次回复' : '请先确认或取消上方操作');
            return false;
        }
        if (!toolResultApprovalId && hasPendingInteractiveForm.value) {
            notify.warning('请先完成当前问题卡片');
            return false;
        }

        const approvalMode = permissions.selection();
        if (!approvalMode) return false;
        const request = sessionRequest;
        try {
            const id = await ensureSession(content);
            if (!id || request !== sessionRequest || approvalMode !== permissions.approvalMode.value) return false;
            return sendConversationMessage(activeConversation.value, content, toolResultApprovalId,
                () => request === sessionRequest, null, requestedTool, files);
        } catch (error) {
            if (request === sessionRequest) notify.error('发送失败，请稍后重试');
            return false;
        }
    };

    const restoreEditedTail = async () => {
        const tail = editableTail.value;
        const id = sessionId.value;
        if (pendingApproval.value || !tail?.canRestore || !id) return false;
        try {
            await restoreAgentMessage({ sessionId: id, replaceMessageId: tail.messageId, expectedReplyId: tail.replyId });
            if (sessionId.value === id) await hydrateSession(id);
            return true;
        } catch {
            return false;
        }
    };

    const editAndResend = (messageId, content, originalRequestId = null, files) => {
        const tail = editableTail.value;
        const conversation = activeConversation.value;
        const text = String(content || '').trim();
        if (!tail || !text || text.length > AGENT_MESSAGE_MAX_LENGTH) return false;
        // 切回会话后，本地气泡已换成数据库 ID。仍由服务端用中断请求的编号核对是否是同一条。
        const reloaded = originalRequestId && !tail.replyId && !tail.requestId;
        if (tail.messageId !== messageId && !reloaded) return false;
        return sendConversationMessage(conversation, text, null,
            () => activeConversation.value === conversation, reloaded ? { ...tail, requestId: originalRequestId } : tail, null, files);
    };

    const sendConversationMessage = async (conversation, content, toolResultApprovalId, canSend = () => true,
        edit = null, requestedTool = null, files = []) => {
        const id = conversation.id;
        if (conversation.pendingApproval.value && conversation.pendingApproval.value.approvalId !== toolResultApprovalId) return false;
        const approvalMode = permissions.selection();
        if (!approvalMode) return false;
        let userMessageId;
        let assistantMessageId;
        try {
            const projectInputId = files.length ? await stageProjectInputs(id, files) : null;
            const { service, modelSelection } = await prepareModelRequest();
            if (!canSend() || conversations.get(id) !== conversation || deletingSessionId.value === id
                || approvalMode !== permissions.selection()
                || isActiveRun(conversation.chatRun.value)
                || (!toolResultApprovalId && conversation.sendingContinuation.value)) return false;

            if (edit && (editableTail.value?.messageId !== edit.messageId || editableTail.value?.replyId !== edit.replyId)) {
                return false;
            }
            assistantMessageId = `assistant-${createRequestId()}`;
            if (edit) {
                const items = conversation.messages.value;
                const index = items.findLastIndex(item => (item.serverId ?? item.id) === edit.messageId);
                if (index < 0) return false;
                conversation.pendingEdit = items.splice(index, items.length - index, { ...items[index], content });
            } else if (!toolResultApprovalId) {
                userMessageId = `user-${Date.now()}`;
                const user = normalizeMessage({
                    id: userMessageId,
                    role: 'USER',
                    messageType: AGENT_MESSAGE_TYPE.TEXT,
                    createTime: new Date().toISOString(),
                    content
                });
                user.requestId = assistantMessageId;
                conversation.messages.value.push(user);
            }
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
                modelSelection,
                approvalMode,
                ...(projectInputId ? { projectInputId } : {}),
                ...(toolResultApprovalId ? { toolResultApprovalId } : { content }),
                ...(requestedTool ? { requestedTool } : {}),
                ...(edit?.requestId ? { replaceRequestId: edit.requestId }
                    : edit ? { replaceMessageId: edit.messageId, expectedReplyId: edit.replyId } : {})
            });
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            monitorRun(conversation, AGENT_RUN_KIND.CHAT);
            const draft = messageDrafts.get(id);
            if (edit && draft?.edit) {
                if (draft.suggested && !draft.sending) messageDrafts.delete(id);
                else draft.edit = null;
            }
            syncSessionHistory(conversation, {
                updateTime: new Date().toISOString()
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
            notifyActiveConversation(conversation, error instanceof RangeError ? error.message : '发送失败，请稍后重试');
            return false;
        }
    };

    // Harness 持有唯一恢复点。页面只交付一次已确认的编号，断线时仍可从会话详情重试。
    const continueAfterApproval = async (conversation, approvalId) => {
        conversation.pendingApproval.value = { approvalId, ready: true };
        if (conversation.sendingContinuation.value || isActiveRun(conversation.chatRun.value)) return;
        conversation.sendingContinuation.value = true;
        try {
            await sendConversationMessage(conversation, '', approvalId);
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
            const sent = draft.edit
                ? await editAndResend(draft.edit.messageId, content, draft.edit.requestId, draft.files)
                : await sendMessage(content, null, draft.requestedTool, draft.files);
            if (sent) draft.files = [];
            if (sent && draft.text === content) {
                draft.text = '';
                draft.requestedTool = null;
            }
        } finally {
            draft.sending = false;
        }
    };

    const stopConversationRun = async (conversation, kind) => {
        const isChat = kind === AGENT_RUN_KIND.CHAT;
        const run = isChat ? conversation.chatRun : conversation.draftRun;
        const interrupting = isChat ? conversation.interruptingChat : conversation.interruptingDraft;
        if (!conversation.id || !isActiveRun(run.value) || interrupting.value) return false;
        if (isChat && finishPendingPlayback(conversation)) return true;
        const requestId = run.value.runId;
        const watch = isChat ? conversation.chatWatch : conversation.draftWatch;
        interrupting.value = true;
        try {
            const socket = await ensureSocketReady();
            if (!await watch?.canStop()) {
                if (run.value.runId === requestId) interrupting.value = false;
                return false;
            }
            if (!isActiveRun(run.value) || run.value.runId !== requestId
                || conversations.get(conversation.id) !== conversation) return false;
            const sent = socket.send(isChat ? AGENT_RUNTIME_COMMAND.MESSAGE_STOP : AGENT_RUNTIME_COMMAND.ARTIFACT_STOP, {
                sessionId: conversation.id,
                requestId
            });
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            watch.stopping();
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
        conversation.draftRun.value = startArtifactRun(conversation.draftRun.value, {
            runId: requestId,
            sessionId: targetSessionId,
            source: 'agent-studio',
            statusText: '正在准备成文'
        });
        conversation.draftApprovalId = request.approvalId ?? null;
        try {
            const { service, modelSelection } = await prepareModelRequest();
            if (conversations.get(targetSessionId) !== conversation || deletingSessionId.value === targetSessionId
                || conversation.draftRun.value.runId !== requestId || !isActiveRun(conversation.draftRun.value)) return false;
            if (!service.send(AGENT_RUNTIME_COMMAND.ARTIFACT_GENERATE, { ...request, requestId, modelSelection })) {
                throw new Error('生成通道未连接，请重试');
            }
            monitorRun(conversation, AGENT_RUN_KIND.DRAFT);
            // 停止后可直接从原确认卡重试，只消费本会话未编辑的重试建议。
            const draft = messageDrafts.get(targetSessionId);
            if (draft?.suggested && draft.text === draftPrompt && !draft.sending) messageDrafts.delete(targetSessionId);
            revealArticle(conversation.workspace.value);
            return true;
        } catch (error) {
            if (conversations.get(targetSessionId) === conversation && conversation.draftRun.value.runId === requestId) {
                conversation.draftRun.value = failArtifactRun(conversation.draftRun.value, error.message || '首稿生成启动失败');
                conversation.draftApprovalId = null;
                resetDraftStreamingState({ resetRuntime: false }, conversation);
            }
            throw error;
        }
    };

    const refreshPendingApproval = async (id, approvalId) => {
        const conversation = conversations.get(id);
        const pending = conversation?.pendingApproval.value;
        if (pending?.approvalId !== approvalId || pending.ready) return;
        const detail = await getAgentSessionDetail(id);
        if (conversation.pendingApproval.value === pending && !isActiveRun(conversation.chatRun.value)) {
            conversation.pendingApproval.value = detail.pendingApproval ?? null;
        }
    };

    const decideWorkspaceTool = async (proposal, approved, files, finalConfirmation = false) => {
        if (pendingApproval.value && (pendingApproval.value.ready || proposal.approvalId !== pendingApproval.value.approvalId)) return false;
        const currentSessionId = sessionId.value;
        if (!currentSessionId || proposal.sessionId !== currentSessionId || loadingSession.value
            || deletingSessionId.value === currentSessionId) return false;
        const targetId = session.value?.articleId ?? null;
        if (approved && ((proposal.article?.articleId && proposal.article.articleId !== targetId)
            || (proposal.tool === 'start_article_draft' && (targetId || workspace.value.article?.saved)))) return false;
        const command = { sessionId: currentSessionId, approvalId: proposal.approvalId, approved, finalConfirmation,
            ...(files?.length ? { files } : {}) };
        if (approved && proposal.tool === 'start_article_draft') {
            return approveDraftInConversation(activeConversation.value, command);
        }
        const conversation = activeConversation.value;
        const result = await decideAgentTool(command);
        if (conversations.get(currentSessionId) !== conversation || deletingSessionId.value === currentSessionId) return false;
        if (!approved) {
            if (conversation.pendingApproval.value?.approvalId === proposal.approvalId) conversation.pendingApproval.value = null;
            return true;
        }
        if (result?.requiresSecondConfirmation) return result;
        if (result?.editorDraft?.articleId && result.editorDraft.articleId !== targetId) return false;
        applyCompletedOperation(conversation, { tool: proposal.tool, articleId: targetId }, result);
        await continueAfterApproval(conversation, proposal.approvalId);
        return true;
    };

    // 手动确认回执与直接执行回执只改变发起操作的那段对话，不覆盖尚未保存的画布。
    function applyCompletedOperation(conversation, { tool, articleId }, result) {
        const panel = conversation.workspace.value;
        const active = conversation === activeConversation.value;
        const targetId = conversation.session.value?.articleId;
        if (tool === 'start_article_draft' && articleId && conversation.session.value && !targetId) {
            conversation.session.value.articleId = articleId;
            applyWritingNotebook({ ...conversation.writingNotebook.value, mode: 'WRITING' }, conversation);
            showArticle(conversation, articleId, { refresh: true });
        } else if (articleId && targetId !== articleId) {
            return;
        } else if (['save_writing_plan', 'read_writing_plan', 'update_writing_plan'].includes(tool)) {
            if (typeof result?.modelResult?.markdown === 'string') {
                conversation.openPlanDocument.value = { ...result.modelResult, sessionId: conversation.id };
            }
            openTab(panel, 'outline');
            if (!targetId && !panel.article?.saved && tool !== 'read_writing_plan') suggestNextMessage(conversation, draftPrompt);
        } else if (tool === 'revise_with_project_files' && result?.modelResult?.saved === false) {
            if (active) notify.warning(result.modelResult.reason || '本次未生成候选，稿件保持不变。');
        } else if (tool === 'open_draft_editor' && targetId) {
            showArticle(conversation, targetId);
        } else if (['revise_draft', 'precise_edit_draft', 'revise_with_project_files', 'repair_draft_finding'].includes(tool)
            && targetId) {
            showArticle(conversation, targetId, { refresh: true });
        } else if (targetId && panel.article?.articleId === targetId && !panel.article.moderationId
            && ['publish_article_draft', 'unpublish_article'].includes(tool)) {
            showArticle(conversation, targetId, { refresh: true, reveal: false });
        } else if (targetId && tool === 'delete_article_draft') {
            if (conversation.draft.value?.articleId === targetId) conversation.draft.value = null;
            if (panel.pending?.articleId === targetId) panel.pending = null;
            if (panel.article?.articleId === targetId && !panel.article.dirty && !panel.article.saving) {
                panel.article = null;
                if (active) closeWorkspaceTab('article');
            }
        }
        if (active) void refreshWorkspaceContext();
        else conversation.context.value = null;
    }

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

    const submitInteractiveForm = async (message, answersMap = {}) => {
        if (pendingApproval.value) return;
        const approvalMode = permissions.selection();
        if (!approvalMode) return;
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
            const { service, modelSelection } = await prepareModelRequest();
            if (request !== sessionRequest || chatting.value || conversation.sendingContinuation.value
                || approvalMode !== permissions.selection()) return;
    
            messages.value.push(normalizeMessage({
                id: optimisticMessageId,
                role: 'USER',
                messageType: AGENT_MESSAGE_TYPE.TEXT,
                content: buildInteractionResponseSummary(message.payload, answersMap),
                payload: { interactionResponse }
            }));
            syncActiveSessionHistory({
                updateTime: new Date().toISOString()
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
                modelSelection,
                approvalMode,
                interactionResponse
            });
            console.log('[Agent Studio] Interactive form submitted:', sent);
            if (!sent) {
                throw new Error('Agent WebSocket 未连接');
            }
            monitorRun(conversation, AGENT_RUN_KIND.CHAT);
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
        chatConnectionNotice,
        contextUsage,
        generatingDraft,
        session,
        sessionId,
        messageDraft,
        projectFiles,
        setProjectFiles,
        approvalMode: permissions.approvalMode,
        permissionsBusy: permissions.permissionsBusy,
        permissionsError: permissions.permissionsError,
        loadPermissions: permissions.loadPermissions,
        selectPermission: permissions.selectPermission,
        sendingMessageDraft,
        sessionTitle,
        sessionHeading,
        messages,
        notebook,
        writingNotebook,
        applyWritingNotebook,
        openPlanDocument,
        workspace,
        workspaceContext,
        targetArticleId,
        targetArticleTitle,
        refreshWorkspaceContext,
        activeWorkspaceId,
        activeWorkspace,
        openWorkspace,
        saveWorkspace,
        deleteWorkspace,
        moveSession,
        useCanvasArticle,
        openWritingWorkspace,
        closeWorkspaceTab,
        openWorkspaceArticle,
        currentScene,
        nextScene,
        draftReadiness,
        assistantAction,
        switchReason,
        ...history,
        deletingSessionId,
        visibleMessages,
        draft,
        streamingDraftPreview,
        draftStreamingStatusText,
        
        // Computed
        hasMessages,
        hasDraft,
        hasPendingInteractiveForm,
        pendingApproval,
        refreshPendingApproval,
        chatPreviewSettled,
        latestUserEditableMessage,
        editableTail,
        editAndResend,
        restoreEditedTail,
        sessionStatusLabel,
        currentSceneLabel,
        
        // Methods
        connectWebSocket,
        disconnectWebSocket,
        resetStudioState,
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
        stageToolRequest,
        interruptChat,
        submitInteractiveForm,
        decideWorkspaceTool
    };
});
