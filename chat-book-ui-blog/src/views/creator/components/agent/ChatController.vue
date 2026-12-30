<template>
    <div class="chat-controller" :style="{ '--chat-scrollbar-inset': `${scrollbarInset}px` }">
        <div v-if="store.sessionHeading || toolContext || $slots.actions" class="chat-toolbar">
            <h1 v-if="store.sessionHeading" class="chat-title" :title="store.sessionHeading">{{ store.sessionHeading }}</h1>
            <RouterLink v-if="store.branchSource" class="source-link" :to="{
                name: 'AgentStudio',
                params: { sessionId: store.branchSource.sessionId },
                query: { message: store.branchSource.messageId }
            }">返回原回答</RouterLink>
            <div class="chat-toolbar-actions">
                <WorkspaceToolsMenu v-if="toolContext" :key="store.sessionId" :context="toolContext" :disabled="inputDisabled"
                    @insert="(text, id) => appendToMessage(text, '工具请求', id)" />
                <slot name="actions" />
            </div>
        </div>

        <div class="chat-main" :class="{ 'is-standalone-welcome': showWelcome }">
            <div class="chat-body custom-scrollbar" ref="chatBodyRef" tabindex="0" aria-label="对话记录" @scroll="handleChatScroll">
                <div v-if="store.loadingSession" class="chat-column chat-loading" role="status">
                    <p>{{ store.sessionStatusLabel }}</p>
                    <UiSkeleton :rows="6" animated />
                </div>

                <section v-else-if="showWelcome" class="chat-column chat-welcome" aria-labelledby="chat-welcome-title">
                    <component :is="store.sessionHeading ? 'h2' : 'h1'" id="chat-welcome-title" class="welcome-title">
                        <template v-if="store.activeWorkspace && !store.targetArticleId">
                            在 <span class="welcome-article">{{ store.activeWorkspace.title }}</span> 里聊点什么？
                        </template>
                        <template v-else-if="articleWelcome">
                            你想在 <span class="welcome-article">{{ store.targetArticleTitle?.trim() || '未命名文章' }}</span> 中写些什么？
                        </template>
                        <template v-else>今天想写点什么？</template>
                    </component>
                    <p v-if="!articleWelcome">从一个主题、问题或观点开始，和 AI 一起梳理思路、找到值得写的方向。</p>
                </section>

                <div v-else ref="messageList" class="chat-column chat-list">
                    <article
                        v-for="msg in store.visibleMessages"
                        :key="msg.id"
                        :id="msg.serverId ? `chat-message-${msg.serverId}` : undefined"
                        class="chat-msg"
                        :class="`msg-${msg.role}`"
                        :aria-label="msg.role === 'assistant' ? 'AI 助手' : msg.role === 'user' ? '你的消息' : undefined"
                    >
                        <div class="msg-bubble">
                            <AgentMessageActivity v-if="msg.activity" :activity="msg.activity" :streaming="msg.streaming"
                                :actionable-approval-id="toolProposal?.approvalId" @open-approval="focusToolApproval" />
                            <p v-if="msg.streaming && !msg.content" v-show="!msg.activity" class="streaming-hint" role="status">
                                <span class="typing-dot"></span> 正在准备回复...
                            </p>
                            <StreamingMessageRenderer
                                v-else-if="msg.role === 'assistant' && msg.messageType === 'text'"
                                :content="msg.previewText || msg.content"
                                :streaming="msg.streaming"
                            />
                            <form v-else-if="msg.role === 'user' && editing?.id === msg.id"
                                class="message-edit-form" @submit.prevent="resendEdit" @keydown.esc="cancelEdit">
                                <UiInput v-model="editing.content" type="textarea" :autosize="{ minRows: 3, maxRows: 7 }"
                                    resize="none" :maxlength="messageMaxLength" :readonly="editing.sending"
                                    aria-label="编辑消息" @keydown.enter="handleEditEnter" />
                                <small v-if="!editing.replace">将作为新消息发送，保留原对话和操作记录。</small>
                                <div class="message-edit-actions">
                                    <UiButton size="small" :disabled="editing.sending" @click="cancelEdit">取消</UiButton>
                                    <UiButton type="primary" size="small" native-type="submit"
                                        :loading="editing.sending" :disabled="!canResend">{{ editing.replace ? '重新发送' : '发送新消息' }}</UiButton>
                                </div>
                            </form>
                            <div v-else-if="msg.role === 'user'" class="question">{{ msg.content }}</div>
                            <template v-else-if="msg.messageType === AGENT_MESSAGE_TYPE.TOOL_APPROVAL && msg.payload?.title">
                                <p v-if="!msg.activity?.items?.some(item => item.approvalId === msg.payload.approvalId)">
                                    提议{{ msg.payload.title }}。
                                </p>
                            </template>
                            <RichTextViewer v-else :html="renderHtml(msg.content)" variant="chat" />
                        </div>
                        <div v-if="msg.role === 'user' && msg.content && editing?.id !== msg.id" class="reply-actions user-actions">
                            <time v-if="msg.createTime" :datetime="String(msg.createTime).replace(' ', 'T')">{{ messageTime(msg.createTime) }}</time>
                            <button type="button" :aria-label="copiedMessageId === msg.id ? '已复制' : '复制消息'"
                                title="复制消息" @click="copyMessage(msg)">
                                <UiIcon aria-hidden="true"><component :is="copiedMessageId === msg.id ? Check : Copy" /></UiIcon>
                            </button>
                            <button v-if="msg.id === lastQuestion?.id && !store.chatting && !inputDisabled"
                                type="button" class="edit-question" :aria-label="canReplace(msg) ? '编辑' : '编辑为新消息'"
                                :title="canReplace(msg) ? '编辑消息' : '编辑为新消息'" @click="startEdit(msg)">
                                <UiIcon><Pencil /></UiIcon>
                            </button>
                            <button v-if="canReplace(msg) && store.editableTail.canRestore" type="button" aria-label="恢复上一版"
                                title="恢复上一版" @click="store.restoreEditedTail()">
                                <UiIcon><RotateCcw /></UiIcon>
                            </button>
                        </div>
                        <div v-if="msg.role === 'assistant' && msg.messageType === 'text' && !msg.streaming && msg.content"
                            class="reply-actions">
                            <button type="button" class="reply-copy"
                                :aria-label="copiedMessageId === msg.id ? '已复制' : '复制回复'"
                                :title="copiedMessageId === msg.id ? '已复制' : '复制回复'" @click="copyMessage(msg)">
                                <UiIcon aria-hidden="true"><component :is="copiedMessageId === msg.id ? Check : Copy" /></UiIcon>
                            </button>
                            <button v-if="msg.serverId" type="button" class="reply-branch" aria-label="新建分支"
                                title="新建分支" :disabled="!!store.branchingMessageId" @click="store.branchFromAnswer(msg)">
                                <UiIcon><GitBranch /></UiIcon>
                            </button>
                            <button v-if="!readOnlyArticle" type="button" aria-label="追加到正文" title="追加到正文"
                                :disabled="store.generatingDraft" @click="emit('append', msg.content)">
                                <UiIcon aria-hidden="true"><PenLine /></UiIcon>
                            </button>
                        </div>
                    </article>
                </div>
            </div>

            <footer class="chat-footer">
                <div class="chat-column composer-column">
                    <button v-if="!showWelcome && !store.loadingSession && !shouldAutoFollow"
                        type="button" class="jump-to-latest" @click="jumpToLatest">
                        <UiIcon aria-hidden="true"><ArrowDown /></UiIcon> 回到最新
                    </button>
                    <InteractiveFormCard v-if="pendingForm" :key="pendingForm.id"
                        :message="pendingForm" :disabled="store.chatting || store.generatingDraft"
                        @submit="store.submitInteractiveForm(pendingForm, $event)" />
                    <ToolApprovalPanel v-if="toolProposal"
                        :key="`${toolProposal.sessionId}:${toolProposal.approvalId}`"
                        ref="toolApprovalPanel" :proposal="toolProposal" :publication="publication"
                        @edit-publication="emit('edit-publication')" @discuss="continueDiscussion" />
                    <MessageComposer
                        :key="store.sessionId"
                        ref="messageComposer"
                        v-model="store.messageDraft"
                        :max-length="messageMaxLength"
                        :min-rows="showWelcome ? 2 : 1"
                        label="创作消息"
                        :placeholder="inputPlaceholder"
                        :disabled="inputDisabled"
                        :send-disabled="store.chatting || store.interruptingChat"
                        :sending="store.sendingMessageDraft"
                        @send="handleSend"
                    >
                        <template #leading>
                            <UiDropdown class="writing-starters" placement="top-start" @command="applyWritingStarter">
                                <UiButton
                                    class="writing-starters-trigger"
                                    text
                                    aria-haspopup="menu"
                                    aria-label="写作起点"
                                    title="写作起点"
                                    :disabled="inputDisabled"
                                >
                                    <UiIcon aria-hidden="true"><Plus /></UiIcon>
                                </UiButton>
                                <template #dropdown>
                                    <div class="ui-dropdown-menu writing-starters-menu" role="menu" aria-label="写作起点">
                                        <UiDropdownItem
                                            v-for="starter in writingStarters"
                                            :key="starter.label"
                                            class="writing-starter"
                                            role="menuitem"
                                            :command="starter.instruction"
                                            :disabled="inputDisabled || buildStarterMessage(starter.instruction).length > messageMaxLength"
                                        >
                                            <span class="writing-starter-icon" aria-hidden="true"><UiIcon><component :is="starter.icon" /></UiIcon></span>
                                            <span>{{ starter.label }}</span>
                                        </UiDropdownItem>
                                    </div>
                                </template>
                            </UiDropdown>
                            <WritingMemoryPanel v-if="store.sessionId" :session-id="store.sessionId"
                                :disabled="inputDisabled" @apply="appendToMessage($event, '偏好')" />
                            <p v-if="composerStatus" class="composer-status" role="status" :title="composerStatus">
                                {{ composerStatus }}
                            </p>
                        </template>
                        <template #trailing>
                            <div class="composer-model-controls">
                                <ContextUsageIndicator :usage="store.contextUsage" />
                                <ModelPicker />
                            </div>
                        </template>
                        <template v-if="store.chatting || store.generatingDraft" #send-button>
                            <UiButton
                                class="composer-action interrupt-btn"
                                round
                                :aria-label="store.chatting ? '打断回复' : '停止生成'"
                                :title="store.chatting ? '打断回复' : '停止生成'"
                                :loading="store.interruptingChat || store.interruptingDraft"
                                @click="handleInterrupt"
                            >
                                <UiIcon v-if="!store.interruptingChat && !store.interruptingDraft" aria-hidden="true"><Square /></UiIcon>
                            </UiButton>
                        </template>
                    </MessageComposer>
                    <p class="footer-hint">AI 也可能出错，请核查重要信息</p>
                </div>
            </footer>
        </div>
        <UiOverlay v-if="manualCopy" v-model="manualCopy" :title="copyTitle" width="min(440px, 92vw)"
            @opened="copyField?.select()">
            <textarea ref="copyField" class="copy-field" :aria-label="copyTitle" readonly rows="6" :value="copyText"></textarea>
        </UiOverlay>
    </div>
</template>

<script setup>
import WritingMemoryPanel from './WritingMemoryPanel.vue';
import WorkspaceToolsMenu from './WorkspaceToolsMenu.vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiInput from '@/components/ui/UiInput.vue';
import UiOverlay from '@/components/ui/UiOverlay.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { UiIcon, UiSkeleton } from '@/components/ui/primitives.js';
import { computed, nextTick, ref, watch, onBeforeUnmount } from 'vue';
import { useRoute } from 'vue-router';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import MessageComposer from '@/components/common/MessageComposer.vue';
import ModelPicker from '@/views/creator/components/agent/ModelPicker.vue';
import ContextUsageIndicator from '@/views/creator/components/agent/ContextUsageIndicator.vue';
import InteractiveFormCard from '@/views/creator/components/agent/InteractiveFormCard.vue';
import ToolApprovalPanel from '@/views/creator/components/agent/ToolApprovalPanel.vue';
import AgentMessageActivity from '@/views/creator/components/agent/AgentMessageActivity.vue';
import StreamingMessageRenderer from '@/views/creator/components/agent/StreamingMessageRenderer.vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import Copy from '@lucide/vue/dist/esm/icons/copy.mjs';
import GitBranch from '@lucide/vue/dist/esm/icons/git-branch.mjs';
import RotateCcw from '@lucide/vue/dist/esm/icons/rotate-ccw.mjs';
import { notify } from '@/utils/feedback.js';
import { AGENT_MESSAGE_TYPE } from '@/views/creator/_domain/agent-interaction.js';
import { AGENT_MESSAGE_MAX_LENGTH as messageMaxLength } from '@/views/creator/_domain/agent-message.js';
import { ArrowDown, Compass, List, Pencil, PenLine, Plus, Square, WandSparkles } from '@/components/ui/icons.js';

defineProps({ readOnlyArticle: Boolean, publication: Object });
const emit = defineEmits(['append', 'edit-publication']);
const store = useAgentStudioStore();
const route = useRoute();
let lastHandledNavigation = '';
watch(() => [route?.fullPath, store.loadingSession, store.sessionId, store.visibleMessages?.length], async () => {
    if (!route?.fullPath || store.loadingSession || Number(route.params.sessionId) !== store.sessionId
        || route.fullPath === lastHandledNavigation) return;
    await nextTick();
    if (store.loadingSession || Number(route.params.sessionId) !== store.sessionId) return;
    if (route.query.focus === 'composer') {
        messageComposer.value?.focusSelection(0, 0);
    } else if (/^\d+$/.test(String(route.query.message ?? ''))) {
        const target = messageList.value?.querySelector(`#chat-message-${route.query.message}`);
        if (!target) return;
        shouldAutoFollow.value = false;
        target.scrollIntoView?.({ block: 'center' });
    }
    lastHandledNavigation = route.fullPath;
}, { flush: 'post', immediate: true });
const chatBodyRef = ref(null);
const messageComposer = ref(null);
const messageList = ref(null);
const toolApprovalPanel = ref(null);
const editing = ref(null);
const lastQuestion = computed(() => store.visibleMessages.findLast(msg => msg.role === 'user' && msg.messageType === AGENT_MESSAGE_TYPE.TEXT));
const canReplace = msg => !!msg.serverId && store.editableTail?.messageId === msg.serverId;
const canResend = computed(() => editing.value?.content.trim() && editing.value.content.length <= messageMaxLength
    && !editing.value.sending && !store.chatting && !inputDisabled.value
    && (!editing.value.replace || editing.value.serverId === store.editableTail?.messageId));

function messageTime(value) {
    const date = new Date(String(value).replace(' ', 'T'));
    return Number.isNaN(date.getTime()) ? '' : date.getHours() + ':' + String(date.getMinutes()).padStart(2, '0');
}

async function startEdit(message) {
    editing.value = { id: message.id, serverId: message.serverId, content: message.content, replace: canReplace(message) };
    await nextTick();
    messageList.value?.querySelector('.message-edit-form textarea')?.focus();
}

async function cancelEdit(event) {
    if (event?.isComposing || editing.value?.sending) return;
    event?.preventDefault();
    editing.value = null;
    await nextTick();
    messageList.value?.querySelector('.edit-question')?.focus({ preventScroll: true });
}

function handleEditEnter(event) {
    if (event.isComposing || event.keyCode === 229 || event.shiftKey || event.ctrlKey || event.altKey || event.metaKey) return;
    event.preventDefault();
    void resendEdit();
}

async function resendEdit() {
    if (!canResend.value) return;
    const current = editing.value;
    current.sending = true;
    try {
        const sent = current.replace
            ? await store.editAndResend(current.serverId, current.content)
            : await store.sendMessage(current.content.trim());
        if (!sent || current !== editing.value) return;
        editing.value = null;
        shouldAutoFollow.value = true;
        scheduleAutoScroll();
        focusComposer();
    } finally {
        current.sending = false;
    }
}
watch(() => store.sessionId, () => { editing.value = null; });
watch(() => lastQuestion.value?.id, () => {
    if (!editing.value?.sending) editing.value = null;
});
const copiedMessageId = ref(null);
const copyField = ref(null);
const copyText = ref('');
const copyTitle = ref('');
const manualCopy = ref(false);
let copiedTimer;
const shouldAutoFollow = ref(true);
const scrollbarInset = ref(0);
let scheduledScrollFrame = null;
let lastScrollTop = 0;
const AUTO_SCROLL_THRESHOLD_PX = 40;
const starterTopic = '写作主题';
const writingStarters = [
    { label: '梳理思路', icon: WandSparkles, instruction: '帮我梳理值得展开的观点和需要补充的证据。' },
    { label: '找切入点', icon: Compass, instruction: '给我几个适合开篇的切入点，帮我选一个值得写的角度。' },
    { label: '讨论结构', icon: List, instruction: '和我聊聊文章可以怎么展开。' }
];
const showWelcome = computed(() => !store.hasMessages && !store.loadingSession);
const articleWelcome = computed(() => showWelcome.value && Boolean(store.targetArticleId));
const toolContext = computed(() => {
    const context = store.workspaceContext;
    if (store.loadingSession || !context?.tools?.length) return null;
    if ((context.articleId ?? null) !== (store.targetArticleId ?? null)) return null;
    return context;
});
const deletingActiveSession = computed(() => Boolean(store.deletingSessionId && store.deletingSessionId === store.sessionId));
const inputDisabled = computed(() => (
    store.loadingSession || store.creatingSession || store.generatingDraft || store.hasPendingInteractiveForm
    || toolApprovalPanel.value?.busy || deletingActiveSession.value
));
const pendingForm = computed(() => !store.loadingSession && store.hasPendingInteractiveForm
    ? store.visibleMessages?.findLast(message => message.role === 'assistant'
        && message.messageType === AGENT_MESSAGE_TYPE.INTERACTIVE_FORM && message.payload?.formId && !message.interactionResponse)
    : null);
const toolProposal = computed(() => {
    if (store.loadingSession || !store.sessionId) return null;
    const latest = store.visibleMessages?.at(-1);
    if (latest?.role !== 'assistant' || latest.streaming || latest.messageType !== AGENT_MESSAGE_TYPE.TOOL_APPROVAL) return null;
    const proposal = latest.payload;
    if (!proposal?.tool || !proposal.title || proposal.sessionId !== store.sessionId || !proposal.approvalId) return null;
    const step = latest.activity?.items?.find(item => item.approvalId === proposal.approvalId);
    if (step && ['completed', 'rejected'].includes(step.status)) return null;
    return proposal;
});
const focusToolApproval = (approvalId) => {
    if (toolProposal.value?.approvalId === approvalId) toolApprovalPanel.value?.focus?.();
};
const inputPlaceholder = computed(() => {
    if (store.hasPendingInteractiveForm) return '请先完成上方问题卡片';
    if (articleWelcome.value && store.targetArticleId) return '写下你的想法或修改建议…';
    return showWelcome.value ? '写下你想探讨的主题或问题…' : '继续你的讨论…';
});

function focusComposer() {
    const end = store.messageDraft.length;
    messageComposer.value?.focusSelection(end, end);
}
defineExpose({ focusComposer });

const composerStatus = computed(() => {
    if (store.chatPreviewSettled) return '正在同步回复';
    if (store.chatting) return store.chatStreamingStatusText || '回复中';
    if (store.generatingDraft) return store.draftStreamingStatusText || '正在生成文章草稿';
    return '';
});

const handleSend = () => {
    shouldAutoFollow.value = true;
    scheduleAutoScroll();
    return store.submitMessageDraft();
};

function continueDiscussion() {
    if (!store.messageDraft.trim()) store.messageDraft = store.latestUserEditableMessage || '';
    focusComposer();
}

const copyMessage = async (message) => {
    const session = store.sessionId;
    try {
        await navigator.clipboard.writeText(message.content);
        if (session !== store.sessionId) return;
        copiedMessageId.value = message.id;
        clearTimeout(copiedTimer);
        copiedTimer = setTimeout(() => { copiedMessageId.value = null; }, 1800);
    } catch {
        if (session !== store.sessionId) return;
        copyTitle.value = message.role === 'user' ? '复制消息' : '复制回复';
        copyText.value = message.content;
        manualCopy.value = true;
    }
};

const buildStarterMessage = (instruction) => {
    const draft = store.messageDraft;
    return draft.trim() ? `${draft}\n\n${instruction}` : `我想写一篇关于「${starterTopic}」的文章。${instruction}`;
};

const applyWritingStarter = (instruction) => {
    const message = buildStarterMessage(instruction);
    if (inputDisabled.value || message.length > messageMaxLength) return;
    const selectTopic = !store.messageDraft.trim();
    store.messageDraft = message;
    const start = selectTopic ? message.indexOf(starterTopic) : message.length;
    messageComposer.value?.focusSelection(start, selectTopic ? start + starterTopic.length : start);
};

const appendToMessage = (text, label, toolId) => {
    if (inputDisabled.value) return;
    const draft = store.messageDraft;
    const message = draft ? `${draft}\n${text}` : text;
    if (message.length > messageMaxLength) {
        notify.error(`加入${label}后会超过 ${messageMaxLength} 字，请先精简消息。`);
        return;
    }
    if (toolId && !draft) store.stageToolRequest(message, toolId);
    else store.messageDraft = message;
    messageComposer.value?.focusSelection(message.length, message.length);
};

const handleInterrupt = async () => {
    if (!store.messageDraft.trim() && store.latestUserEditableMessage) {
        store.messageDraft = store.latestUserEditableMessage;
    }
    if (store.chatting) await store.interruptChat();
    else await store.interruptDraft();
};

const renderHtml = (content) => buildRichTextHtml(content || '', 'markdown');

const cancelScheduledAutoScroll = () => {
    if (scheduledScrollFrame == null) return;
    cancelAnimationFrame(scheduledScrollFrame);
    scheduledScrollFrame = null;
};

const handleChatScroll = () => {
    const body = chatBodyRef.value;
    if (!body) return;
    const { scrollTop, scrollHeight, clientHeight } = body;
    const movedUp = scrollTop < lastScrollTop;
    lastScrollTop = scrollTop;

    if (scrollHeight - scrollTop - clientHeight <= AUTO_SCROLL_THRESHOLD_PX) {
        shouldAutoFollow.value = true;
    } else if (movedUp) {
        shouldAutoFollow.value = false;
        cancelScheduledAutoScroll();
    }
};

const scrollToBottom = () => {
    const body = chatBodyRef.value;
    if (!body) return;
    body.scrollTop = body.scrollHeight;
    // 流式内容可能在这次自动滚动的事件送达前继续增高。
    lastScrollTop = body.scrollTop;
};

const jumpToLatest = () => {
    shouldAutoFollow.value = true;
    scrollToBottom();
    chatBodyRef.value?.focus({ preventScroll: true });
};

const scheduleAutoScroll = () => {
    if (!shouldAutoFollow.value || scheduledScrollFrame != null) return;
    scheduledScrollFrame = requestAnimationFrame(() => {
        scheduledScrollFrame = null;
        if (shouldAutoFollow.value) scrollToBottom();
    });
};

watch(() => store.sessionId, () => {
    shouldAutoFollow.value = true;
    copiedMessageId.value = null;
    manualCopy.value = false;
    scheduleAutoScroll();
}, { flush: 'post' });

watch([messageList, chatBodyRef], ([list, body], _, onCleanup) => {
    scrollbarInset.value = list && body ? (body.offsetWidth - body.clientWidth) / 2 : 0;
    if (!list || !body) return;
    scheduleAutoScroll();
    if (typeof ResizeObserver === 'undefined') return;

    const observer = new ResizeObserver(() => {
        scrollbarInset.value = (body.offsetWidth - body.clientWidth) / 2;
        scheduleAutoScroll();
    });
    observer.observe(list);
    observer.observe(body);
    onCleanup(() => observer.disconnect());
}, { flush: 'post' });

onBeforeUnmount(() => {
    cancelScheduledAutoScroll();
    clearTimeout(copiedTimer);
});
</script>

<style scoped>
.chat-controller {
    --chat-column-width: 704px;
    --chat-ui-font-size: 0.875rem;
    --chat-gutter: clamp(16px, 4vw, 44px);
    --chat-accent-surface: color-mix(in srgb, var(--color-primary) 10%, var(--bg-color-white));
    --chat-accent-border: color-mix(in srgb, var(--color-primary) 55%, var(--border-color-base));
    --chat-accent-text: var(--color-primary-active);
    --message-composer-font-size: var(--font-size-base);
    --message-composer-radius: 19px;
    --message-composer-border: var(--border-color-base);
    flex: 1;
    min-width: 0;
    min-height: 0;
    display: flex;
    flex-direction: column;
    color: var(--text-color-primary);
    font-size: var(--chat-ui-font-size);
}

.chat-column {
    width: 100%;
    max-width: var(--chat-column-width);
    margin-inline: auto;
}

.chat-toolbar {
    flex: none;
    display: flex;
    align-items: center;
    gap: 12px;
    min-height: var(--workspace-toolbar-min-height);
    padding-block: var(--workspace-toolbar-padding-block);
    padding-inline: clamp(16px, 2vw, 22px);
}

.chat-title {
    flex: 1;
    min-width: 0;
    margin: 0;
    overflow: hidden;
    font-size: var(--chat-ui-font-size);
    font-weight: 700;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.chat-toolbar-actions {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-inline-start: auto;
    flex: none;
}

.chat-main {
    min-height: 0;
    flex: 1;
    display: flex;
    flex-direction: column;
}

.chat-main.is-standalone-welcome {
    overflow-y: auto;
}

.chat-body {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    overflow-anchor: none;
    overscroll-behavior-y: contain;
    scrollbar-gutter: stable both-edges;
    padding: 28px var(--chat-gutter) 12px;
}

.chat-body:focus-visible {
    outline: 2px solid var(--chat-accent-border);
    outline-offset: -2px;
}

.is-standalone-welcome .chat-body {
    flex: none;
    overflow: visible;
    margin-top: auto;
    padding-top: 32px;
    padding-bottom: 0;
}

.chat-loading {
    color: var(--text-color-secondary);
    font-size: 13px;
}

.chat-welcome {
    text-align: center;
}

.welcome-title {
    margin: 0;
    font-size: clamp(24px, 3.6cqi, 38px);
    font-weight: 700;
    line-height: 1.4;
    letter-spacing: -.035em;
    overflow-wrap: anywhere;
    text-wrap: balance;
}

.chat-welcome p {
    max-width: 520px;
    margin: 12px auto 0;
    color: var(--text-color-secondary);
    font-size: 14px;
    line-height: 1.75;
    text-wrap: balance;
}

.welcome-article { color: var(--color-primary); }

.chat-list {
    display: flex;
    flex-direction: column;
    gap: 0;
}

.chat-msg {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 6px;
    min-width: 0;
}

.chat-msg + .chat-msg { margin-top: 26px; }
.msg-user { align-items: flex-end; }
.msg-system { align-items: center; }
.msg-bubble {
    min-width: 0;
    max-width: 100%;
    font-size: 15px;
    line-height: 1.8;
    overflow-wrap: anywhere;
    overflow-x: auto;
}

.msg-assistant .msg-bubble { width: 100%; }

.chat-msg :deep(.rich-text-viewer__body) { color: var(--text-color-primary); }
/* 助手长文采用紧凑行距和更清晰的段间距，生成中与完成后共用这套排版。 */
.msg-assistant :deep(.content-theme[data-content-variant="chat"]) {
    --content-body-font: system-ui, "PingFang SC", "Microsoft YaHei", "Noto Sans CJK SC", sans-serif;
    --content-heading-font: var(--content-body-font);
    --content-font-size: 0.9375rem;
    --content-font-mono: ui-monospace, "SFMono-Regular", Consolas, monospace;
    --content-code-font-size: 0.75rem;
    --content-line-height: 1.65;
    --content-block-gap: 1rem;
    --content-heading-gap: 1.5rem;
}

.msg-assistant :deep(.content-theme .rich-text-viewer__body code:not(pre code)) {
    font-size: var(--content-code-font-size);
}

.msg-user .msg-bubble {
    max-width: 92%;
    padding: 9px 15px;
    border-radius: 20px;
    background: var(--chat-accent-surface);
}
.question { white-space: pre-wrap; }

.msg-user .msg-bubble:has(.message-edit-form) {
    width: min(92%, 36rem);
    padding: 12px;
    border-radius: 16px;
    border: 1px solid var(--border-color-base);
    background: var(--bg-color-base);
}
.msg-user .msg-bubble:has(.message-edit-form:focus-within) { border-color: var(--chat-accent-border); }
.message-edit-form :deep(.ui-textarea__inner) {
    background: transparent;
    border: 0;
    padding: 2px 4px;
    color: var(--text-color-primary);
    box-shadow: none;
}
.message-edit-form small { color: var(--text-color-secondary); font-size: 12px; }
.copy-field {
    width: 100%; font: inherit; color: var(--text-color-primary); background: var(--bg-color-base);
    border: 1px solid var(--border-color-base); border-radius: var(--border-radius-base); padding: 12px;
}
.chat-msg :deep(.rich-text-viewer__body > :first-child) {
    margin-top: 0;
}

.chat-msg :deep(.rich-text-viewer__body > :last-child) {
    margin-bottom: 0;
}

.msg-system .msg-bubble {
    padding: 6px 14px;
    border-radius: 12px;
    background: var(--bg-color-base);
    color: var(--text-color-secondary);
    font-size: 12px;
    text-align: center;
}

.streaming-hint {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0;
    color: var(--text-color-secondary);
}

.typing-dot {
    width: 6px;
    height: 6px;
    background: currentColor;
    border-radius: 50%;
}

@media (prefers-reduced-motion: no-preference) {
    .typing-dot {
        animation: typing 1s infinite alternate ease-in-out;
    }
}

@keyframes typing {
    from { opacity: 0.3; }
    to { opacity: 1; }
}

.chat-footer {
    flex: none;
    padding: 8px calc(var(--chat-gutter) + var(--chat-scrollbar-inset)) 10px;
}

.is-standalone-welcome .chat-footer {
    margin-bottom: auto;
    padding-top: 24px;
    padding-bottom: clamp(36px, 9dvh, 100px);
}

.composer-column { position: relative; container-type: inline-size; }

.composer-column .message-composer {
    padding: 11px 12px 9px;
    box-shadow: var(--box-shadow-base), var(--box-shadow-glass);
}
.composer-column .message-composer:has(textarea:focus) {
    border-color: var(--chat-accent-border);
}
.composer-column :deep(.composer-end) { min-width: 0; gap: 10px; }
.composer-column :deep(.model-trigger) { max-width: min(100%, 18rem); color: var(--text-color-regular); }

.writing-starters { flex: none; }
.writing-starters-trigger {
    --control-hover-bg: var(--bg-color-base);
    --control-hover-border: transparent;
    --control-hover-color: var(--text-color-primary);
    width: 34px;
    min-height: 34px;
    margin-inline-start: -5px;
    padding: 0;
    border-radius: 50%;
    font-size: 19px;
}
.writing-starters-trigger[aria-expanded="true"] { background: var(--bg-color-base); }

.interrupt-btn {
    --control-bg: var(--chat-accent-surface);
    --control-border: var(--chat-accent-border);
    --control-hover-color: var(--chat-accent-text);
    color: var(--chat-accent-text);
}

.interrupt-btn .ui-icon {
    font-size: 12px;
}

.interrupt-btn :deep(svg) {
    fill: currentColor;
}

.writing-starters-menu {
    min-width: 158px;
    padding: 2px;
}

.writing-starter {
    display: flex;
    align-items: center;
    gap: 8px;
    min-height: 40px;
    padding: 6px 8px;
    border-radius: 8px;
    font-size: 13px;
    cursor: pointer;
}

.writing-starter:disabled {
    opacity: 0.6;
    cursor: not-allowed;
}

.writing-starter-icon {
    display: grid;
    flex: 0 0 26px;
    height: 26px;
    place-items: center;
    border-radius: 7px;
    background: var(--color-primary-light);
    color: var(--color-primary-active);
    font-size: 15px;
}

.composer-model-controls {
    display: flex;
    align-items: center;
    min-width: 0;
    gap: 4px;
}

.reply-actions { display: flex; align-items: center; gap: 2px; margin-inline-start: -6px; }
.user-actions { margin-inline: 0; }
.user-actions time { margin-inline-end: 6px; color: var(--text-color-secondary); font-size: 12px; font-variant-numeric: tabular-nums; }
.reply-actions button, .jump-to-latest {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    padding: 0;
    border: 1px solid transparent;
    color: var(--text-color-secondary);
    background: transparent;
    font: inherit;
    cursor: pointer;
}
.reply-actions button { width: 30px; height: 30px; border-radius: 8px; font-size: 15px; }
.reply-actions button:hover:not(:disabled) { color: var(--text-color-primary); background: var(--bg-color-base); }
.reply-actions button:focus-visible, .jump-to-latest:focus-visible {
    outline: 2px solid var(--chat-accent-text);
    outline-offset: -2px;
}
.reply-actions button:disabled { opacity: .45; cursor: not-allowed; }

@media (hover: hover) and (pointer: fine) {
    .chat-msg:not(:hover, :focus-within) .reply-actions { opacity: 0; pointer-events: none; }
}
@media (prefers-reduced-motion: no-preference) {
    .reply-actions { transition: opacity .14s ease; }
}
.msg-user:has(.user-actions) + .chat-msg { margin-top: 8px; }
.message-edit-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 8px; }
.source-link { font-size: 0.8rem; color: var(--text-color-secondary); white-space: nowrap; }
.source-link:hover { color: var(--text-color-primary); }

.jump-to-latest {
    gap: 6px;
    font-size: 12px;
    position: absolute;
    z-index: 2;
    bottom: calc(100% + 8px);
    left: 50%;
    translate: -50%;
    min-height: 36px;
    padding: 0 12px;
    border-color: var(--border-color-base);
    border-radius: 999px;
    background: var(--bg-color-white);
    box-shadow: var(--box-shadow-base);
    white-space: nowrap;
}

.jump-to-latest:hover { color: var(--chat-accent-text); }

.footer-hint {
    margin: 5px 0 0;
    text-align: center;
    color: var(--text-color-secondary);
    font-size: 11px;
    line-height: 1.5;
}

.composer-status {
    margin: 0;
    min-width: 0;
    overflow: hidden;
    color: var(--text-color-secondary);
    font-size: 12px;
    white-space: nowrap;
    text-overflow: ellipsis;
}

@container (max-width: 560px) {
    .composer-column :deep(.composer-actions) {
        display: grid;
        grid-template-columns: auto auto minmax(0, 1fr);
        gap: 4px;
    }
    .composer-column :deep(.composer-end) { grid-column: 3; max-width: 100%; gap: 4px; }
    .composer-status { grid-area: 1 / 1 / 2 / -1; padding-inline: 4px; }
}
@container (max-width: 400px) {
    .composer-column :deep(.model-trigger) { padding-inline: 4px; gap: 4px; font-size: 13px; }
}
@media (pointer: coarse) {
    .writing-starters-trigger, .reply-actions button { width: 36px; min-height: 36px; }
    .composer-column { --message-composer-font-size: 16px; }
}
@media (max-width: 480px) {
    .chat-controller { --chat-gutter: 10px; }

    .msg-assistant :deep(.content-theme[data-content-variant="chat"]) {
        --content-block-gap: 0.875rem;
    }

    .chat-body {
        padding-top: 16px;
    }

    .msg-user .msg-bubble { max-width: 92%; }
    .chat-footer {
        padding-bottom: max(8px, env(safe-area-inset-bottom));
    }
}

@media (max-height: 480px) {
    .is-standalone-welcome .chat-body,
    .is-standalone-welcome .chat-footer {
        padding-block: 16px 12px;
    }
}
</style>
