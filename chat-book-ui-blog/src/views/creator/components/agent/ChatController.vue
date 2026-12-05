<template>
    <div class="chat-controller" :style="{ '--chat-scrollbar-inset': `${scrollbarInset}px` }">
        <div v-if="store.sessionHeading || showDraftAction" class="chat-toolbar">
            <h1 v-if="store.sessionHeading" class="chat-title" :title="store.sessionHeading">{{ store.sessionHeading }}</h1>
            <div v-if="showDraftAction" class="draft-actions">
                <UiButton
                    v-if="store.writingNotebook?.plan?.outline?.length"
                    :disabled="draftActionLocked || store.generatingDraft"
                    @click="store.createDraftFromSession(SECTIONAL_FIRST_DRAFT_MODE)"
                >
                    按节生成首稿
                </UiButton>
                <UiButton class="primary-action-btn" type="primary" :loading="store.generatingDraft"
                    :disabled="draftActionLocked" @click="store.createDraftFromSession()">
                    按计划生成首稿
                </UiButton>
            </div>
        </div>

        <div class="chat-main" :class="{ 'is-empty': showWelcome }">
            <div class="chat-body custom-scrollbar" ref="chatBodyRef" tabindex="0" aria-label="对话记录" @scroll="handleChatScroll">
                <div v-if="store.loadingSession" class="chat-column chat-loading" role="status">
                    <p>{{ store.sessionStatusLabel }}</p>
                    <UiSkeleton :rows="6" animated />
                </div>

                <section v-else-if="showWelcome" class="chat-column chat-welcome" aria-labelledby="chat-welcome-title">
                    <component :is="store.sessionHeading ? 'h2' : 'h1'" id="chat-welcome-title" class="welcome-title">
                        今天想写点什么？
                    </component>
                    <p>从一个主题、问题或观点开始，和 AI 一起梳理思路、找到值得写的方向。</p>
                </section>

                <div v-else ref="messageList" class="chat-column chat-list">
                    <div v-if="store.writingNotebook?.mode !== 'CHAT' && !latestDirectReply" class="chat-context">
                        <p>{{ store.currentSceneSubtitle }}</p>
                        <p v-if="store.nextSceneLabel && store.nextSceneLabel !== store.currentSceneLabel" class="chat-next">
                            下一阶段 · {{ store.nextSceneLabel }}
                        </p>
                        <p v-if="store.switchReason" class="chat-reason">{{ store.switchReason }}</p>
                    </div>
                    <article
                        v-for="msg in store.visibleMessages"
                        :key="msg.id"
                        class="chat-msg"
                        :class="`msg-${msg.role}`"
                        :aria-label="msg.role === 'assistant' ? 'AI 助手' : msg.role === 'user' ? '你的消息' : undefined"
                    >
                        <InteractiveFormCard
                            v-if="msg.role === 'assistant' && msg.messageType === 'interactive_form'"
                            class="msg-interactive-card"
                            :message="msg"
                            :disabled="store.chatting || store.generatingDraft"
                            @submit="handleInteractiveSubmit(msg, $event)"
                        />
                        <div v-else class="msg-bubble">
                            <p v-if="msg.streaming && !msg.content" class="streaming-hint" role="status">
                                <span class="typing-dot"></span> 正在思考...
                            </p>
                            <StreamingMessageRenderer
                                v-else-if="msg.role === 'assistant' && msg.messageType === 'text'"
                                :content="msg.previewText || msg.content"
                                :streaming="msg.streaming"
                            />
                            <RichTextViewer v-else :html="renderHtml(msg.content)" variant="chat" />
                        </div>
                        <button v-if="msg.role === 'assistant' && msg.messageType === 'text' && !msg.streaming && msg.content"
                            type="button" class="reply-copy"
                            :aria-label="copiedMessageId === msg.id ? '已复制' : '复制回复'"
                            :title="copiedMessageId === msg.id ? '已复制' : '复制回复'" @click="copyReply(msg)">
                            <UiIcon aria-hidden="true"><component :is="copiedMessageId === msg.id ? Check : Copy" /></UiIcon>
                        </button>
                    </article>
                </div>
            </div>

            <footer class="chat-footer">
                <div ref="composerColumn" class="chat-column composer-column">
                    <button v-if="!showWelcome && !store.loadingSession && !shouldAutoFollow"
                        type="button" class="jump-to-latest" @click="jumpToLatest">
                        <UiIcon aria-hidden="true"><ArrowDown /></UiIcon> 回到最新
                    </button>
                    <WritingPlanPanel :key="store.sessionId" v-model:generating="generatingPlan" :action-target="planActionTarget" />
                    <MessageComposer
                        v-model="inputValue"
                        :max-length="messageMaxLength"
                        :min-rows="showWelcome ? 2 : 1"
                        label="创作消息"
                        :placeholder="inputPlaceholder"
                        :disabled="inputDisabled"
                        :send-disabled="store.chatting || store.interruptingChat"
                        :sending="sending"
                        @send="handleSend"
                    >
                        <template #leading>
                            <p v-if="store.chatPreviewSettled" class="composer-status" role="status">正在同步回复</p>
                            <p v-else-if="store.chatting" class="composer-status" role="status">回复中</p>
                            <div v-show="!store.chatting && !store.chatPreviewSettled" v-if="!showWelcome"
                                ref="planActionTarget" class="composer-plan-slot"></div>
                            <FirstDraftConfirmation v-if="firstDraftProposal"
                                :key="firstDraftProposal.id" :proposal="firstDraftProposal.payload"
                                :disabled="inputDisabled || sending || store.chatting" />
                            <ProjectCandidateDialog v-if="store.writingNotebook?.mode === 'WRITING' && store.draft?.draftId"
                                :instruction="projectProposal?.instruction ?? inputValue" :suggested="Boolean(projectProposal)"
                                :disabled="inputDisabled || sending || store.chatting || store.revisingDraft" />
                            <UiDropdown v-if="showWelcome" placement="top-start" @command="applyWritingStarter">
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
                                            :data-tone="starter.tone"
                                            :command="starter.instruction"
                                            :disabled="inputDisabled || inputValue.length + starter.instruction.length + 2 > messageMaxLength"
                                        >
                                            <span class="writing-starter-icon" aria-hidden="true"><UiIcon><component :is="starter.icon" /></UiIcon></span>
                                            <span>{{ starter.label }}</span>
                                        </UiDropdownItem>
                                    </div>
                                </template>
                            </UiDropdown>
                        </template>
                        <template #trailing><ModelPicker /></template>
                        <template v-if="store.chatting" #send-button>
                            <UiButton
                                class="composer-action interrupt-btn"
                                round
                                aria-label="打断回复"
                                title="打断回复"
                                :loading="store.interruptingChat"
                                @click="handleInterrupt"
                            >
                                <UiIcon v-if="!store.interruptingChat" aria-hidden="true"><Square /></UiIcon>
                            </UiButton>
                        </template>
                    </MessageComposer>
                    <!-- 输入框下方只保留 AI 提醒。发送快捷键由 MessageComposer 处理。 -->
                    <p class="footer-hint">AI 也可能出错，请核查重要信息</p>
                </div>
            </footer>
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { UiIcon, UiSkeleton } from '@/components/ui/primitives.js';
import { computed, ref, watch, nextTick, onBeforeUnmount } from 'vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import MessageComposer from '@/components/common/MessageComposer.vue';
import ModelPicker from '@/views/creator/components/agent/ModelPicker.vue';
import WritingPlanPanel from '@/views/creator/components/agent/WritingPlanPanel.vue';
import InteractiveFormCard from '@/views/creator/components/agent/InteractiveFormCard.vue';
import FirstDraftConfirmation from '@/views/creator/components/agent/FirstDraftConfirmation.vue';
import ProjectCandidateDialog from '@/views/creator/components/agent/ProjectCandidateDialog.vue';
import StreamingMessageRenderer from '@/views/creator/components/agent/StreamingMessageRenderer.vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import Copy from '@lucide/vue/dist/esm/icons/copy.mjs';
import { notify } from '@/utils/feedback.js';
import { AGENT_MESSAGE_TYPE } from '@/views/creator/_domain/agent-interaction.js';
import { SECTIONAL_FIRST_DRAFT_MODE } from '@/views/creator/_domain/agent.js';
import { ArrowDown, Compass, List, Plus, Square, WandSparkles } from '@/components/ui/icons.js';

const store = useAgentStudioStore();
const inputValue = ref('');
const generatingPlan = ref(false);
watch(() => store.sessionId, () => { generatingPlan.value = false; });
const chatBodyRef = ref(null);
const composerColumn = ref(null);
const planActionTarget = ref(null);
const messageList = ref(null);
const sending = ref(false);
const copiedMessageId = ref(null);
const shouldAutoFollow = ref(true);
const scrollbarInset = ref(0);
let scheduledScrollFrame = null;
const AUTO_SCROLL_THRESHOLD_PX = 40;
const messageMaxLength = 1200;
const writingStarters = [
    { label: '梳理思路', icon: WandSparkles, tone: 'violet', instruction: '帮我梳理值得展开的观点和需要补充的证据。' },
    { label: '找切入点', icon: Compass, tone: 'teal', instruction: '给我几个适合开篇的切入点，帮我选一个值得写的角度。' },
    { label: '讨论结构', icon: List, tone: 'blue', instruction: '和我聊聊文章可以怎么展开。' }
];
const showWelcome = computed(() => !store.hasMessages && !store.loadingSession);
const latestDirectReply = computed(() => {
    const latest = store.visibleMessages?.at(-1);
    return latest?.role === 'assistant' && latest.payload?.directReply === true;
});
const showDraftAction = computed(() => store.canGenerateFirstDraft || store.generatingDraft);
const deletingActiveSession = computed(() => Boolean(store.deletingSessionId && store.deletingSessionId === store.sessionId));
const draftActionLocked = computed(() => store.chatting || store.loadingSession || deletingActiveSession.value
    || !store.canGenerateFirstDraft);
const inputDisabled = computed(() => (
    store.loadingSession || store.creatingSession || store.generatingDraft || generatingPlan.value || store.hasPendingInteractiveForm || deletingActiveSession.value
));
const projectProposal = computed(() => {
    if (inputValue.value.trim()) return null;
    const latest = store.visibleMessages?.at(-1);
    const proposal = latest?.payload;
    if (latest?.role !== 'assistant' || latest.streaming || latest.messageType !== AGENT_MESSAGE_TYPE.PROJECT_CANDIDATE
        || !proposal?.instruction || proposal.sessionId !== store.sessionId || proposal.draftId !== store.draft?.draftId
        || proposal.baseVersionNo !== store.draft?.versionNo) return null;
    return proposal;
});
const firstDraftProposal = computed(() => {
    if (inputValue.value.trim() || store.draft?.draftId || store.loadingSession) return null;
    const latest = store.visibleMessages?.at(-1);
    const proposal = latest?.payload;
    const notebook = store.writingNotebook;
    if (latest?.role !== 'assistant' || latest.streaming || latest.messageType !== AGENT_MESSAGE_TYPE.FIRST_DRAFT_PROPOSAL
        || !proposal || proposal.sessionId !== store.sessionId || proposal.planVersion !== notebook?.planVersion
        || !notebook?.plan?.outline?.length) return null;
    return latest;
});
const inputPlaceholder = computed(() => {
    if (store.hasPendingInteractiveForm) return '请先完成上方问题卡片';
    return showWelcome.value ? '写下你想探讨的主题或问题…' : '继续你的讨论…';
});

const handleSend = async () => {
    if (sending.value || !inputValue.value.trim()) return;

    const content = inputValue.value;
    const originalSessionId = store.sessionId;
    sending.value = true;
    inputValue.value = '';
    shouldAutoFollow.value = true;
    scheduleAutoScroll();

    try {
        const sent = await store.sendMessage(content);
        if (sent === false && (!originalSessionId || originalSessionId === store.sessionId) && !inputValue.value) {
            inputValue.value = content;
        }
    } finally {
        sending.value = false;
    }
};

const copyReply = async (message) => {
    try {
        await navigator.clipboard.writeText(message.content);
        copiedMessageId.value = message.id;
    } catch {
        notify.error('复制失败，请选中文字后手动复制');
    }
};

const applyWritingStarter = async (instruction) => {
    const textarea = composerColumn.value?.querySelector('textarea');
    if (!textarea) return;

    const topic = '写作主题';
    const draft = inputValue.value;
    const hasDraft = Boolean(draft.trim());
    const message = hasDraft ? `${draft}\n\n${instruction}` : `我想写一篇关于「${topic}」的文章。${instruction}`;
    const selectionStart = hasDraft ? message.length : message.indexOf(topic);
    const selectionEnd = hasDraft ? selectionStart : selectionStart + topic.length;

    inputValue.value = message;
    textarea.focus();
    await nextTick();
    textarea.setSelectionRange(selectionStart, selectionEnd);
};

const handleInterrupt = async () => {
    if (!inputValue.value.trim() && store.latestUserEditableMessage) {
        inputValue.value = store.latestUserEditableMessage;
    }
    await store.interruptChat();
};

const renderHtml = (content) => buildRichTextHtml(content || '', 'markdown');
const handleInteractiveSubmit = (message, answers) => store.submitInteractiveForm(message, answers);

const cancelScheduledAutoScroll = () => {
    if (scheduledScrollFrame == null) return;
    cancelAnimationFrame(scheduledScrollFrame);
    scheduledScrollFrame = null;
};

const handleChatScroll = () => {
    const body = chatBodyRef.value;
    if (!body) return;
    shouldAutoFollow.value = body.scrollHeight - body.scrollTop - body.clientHeight <= AUTO_SCROLL_THRESHOLD_PX;
    if (!shouldAutoFollow.value) cancelScheduledAutoScroll();
};

const scrollToBottom = () => {
    const body = chatBodyRef.value;
    if (body) body.scrollTop = body.scrollHeight;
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

onBeforeUnmount(cancelScheduledAutoScroll);
</script>

<style scoped>
.chat-controller {
    --chat-column-width: 720px;
    --chat-ui-font-size: 0.875rem;
    --message-composer-font-size: var(--chat-ui-font-size);
    --message-composer-radius: 16px;
    --message-composer-surface: color-mix(in srgb, var(--bg-color-white) 94%, var(--color-primary));
    --chat-gutter: clamp(16px, 4vw, 48px);
    --chat-accent-surface: color-mix(in srgb, var(--color-primary) 8%, var(--bg-color-white));
    --chat-accent-border: color-mix(in srgb, var(--color-primary) 18%, var(--border-color-base));
    --chat-accent-text: color-mix(in srgb, var(--color-primary) 75%, var(--text-color-primary));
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
    padding-inline: clamp(16px, 3vw, 32px);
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

.primary-action-btn {
    flex: none;
    margin: 0;
    margin-inline-start: auto;
    border-radius: 8px;
}

.draft-actions { display: flex; flex-wrap: wrap; gap: 0.5rem; justify-content: flex-end; margin-inline-start: auto; }

.primary-action-btn,
.send-btn {
    --control-bg: var(--color-primary);
    --control-border: var(--color-primary);
    --control-hover-bg: var(--color-primary-hover);
    --control-hover-border: var(--color-primary-hover);
    --control-active-bg: var(--color-primary-active);
    --control-active-border: var(--color-primary-active);
}

.primary-action-btn:disabled {
    --control-disabled-bg: var(--bg-color-base);
    --control-disabled-border: var(--border-color-base);
    --control-disabled-color: var(--text-color-secondary);
}

.chat-main {
    min-height: 0;
    flex: 1;
    display: flex;
    flex-direction: column;
}

.chat-main.is-empty {
    overflow-y: auto;
    background:
        radial-gradient(ellipse min(55vw, 600px) 340px at 42% 38%, rgba(var(--color-primary-rgb), 0.09), transparent),
        radial-gradient(ellipse min(40vw, 440px) 270px at 63% 53%, rgb(23 145 149 / 8%), transparent);
}

.chat-body {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    overscroll-behavior-y: contain;
    scrollbar-gutter: stable both-edges;
    padding: 28px var(--chat-gutter) 12px;
}

.chat-body:focus-visible {
    outline: 2px solid var(--chat-accent-border);
    outline-offset: -2px;
}

.is-empty .chat-body {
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
    font-size: clamp(24px, 6vw, 42px);
    font-weight: 700;
    line-height: 1.2;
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

.chat-list {
    display: flex;
    flex-direction: column;
    gap: 0;
}

.chat-context {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
    gap: 4px 16px;
    padding: 0 0 12px;
    border-bottom: 1px solid var(--border-color-base);
    color: var(--text-color-secondary);
    font-size: 12px;
    line-height: 1.6;
}

.chat-context p {
    margin: 0;
}

.chat-next {
    color: var(--chat-accent-text);
}

.chat-reason {
    flex-basis: 100%;
}

.chat-msg {
    position: relative;
    display: flex;
    align-items: flex-start;
    gap: 12px;
    min-width: 0;
}

.chat-msg + .chat-msg { margin-top: 20px; }
.msg-assistant:has(.reply-copy) + .chat-msg { margin-top: 32px; }
.msg-assistant:last-child:has(.reply-copy) { margin-bottom: 24px; }
.chat-context + .chat-msg { margin-top: 20px; }

.msg-user {
    justify-content: flex-end;
}

.msg-system {
    justify-content: center;
}

.msg-bubble {
    min-width: 0;
    max-width: 100%;
    font-size: 15px;
    line-height: 1.8;
    overflow-wrap: anywhere;
    overflow-x: auto;
}

.msg-assistant .msg-bubble {
    flex: 1;
    padding: 0;
}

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
    max-width: 86%;
    padding: 6px 13px;
    border-radius: 11px 11px 4px 11px;
    background: var(--chat-accent-surface);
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

.msg-interactive-card {
    flex: 1;
    min-width: 0;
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

.is-empty .chat-footer {
    --message-composer-border: var(--chat-accent-border);
    margin-bottom: auto;
    padding-top: 24px;
    padding-bottom: clamp(36px, 9dvh, 100px);
}

.writing-starters-trigger {
    --control-bg: transparent;
    --control-hover-bg: transparent;
    --control-hover-border: transparent;
    width: 30px;
    min-height: 30px;
    padding: 0;
    color: var(--chat-accent-text);
}

.writing-starters-trigger .ui-icon {
    font-size: 14px;
}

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
    --starter-accent: #6852b8;
    display: flex;
    align-items: center;
    gap: 8px;
    min-height: 40px;
    padding: 6px 8px;
    border-radius: 8px;
    font-size: 13px;
    cursor: pointer;
}

.writing-starter[data-tone='teal'] { --starter-accent: #168580; }
.writing-starter[data-tone='blue'] { --starter-accent: #4470bf; }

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
    background: color-mix(in srgb, var(--starter-accent) 13%, var(--bg-color-white));
    color: color-mix(in srgb, var(--starter-accent) 76%, var(--text-color-primary));
    font-size: 15px;
}

.composer-column { position: relative; }
.composer-plan-slot:empty { display: none; }

.jump-to-latest, .reply-copy {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    border: 1px solid transparent;
    color: var(--text-color-secondary);
    background: transparent;
    font: inherit;
    font-size: 12px;
    cursor: pointer;
}

.reply-copy {
    position: absolute;
    inset-inline-start: 0;
    top: 100%;
    width: 28px;
    height: 24px;
    justify-content: center;
    padding: 0;
    border-radius: 7px;
}

@media (hover: hover) and (pointer: fine) {
    .reply-copy { opacity: 0; }
    .msg-assistant:hover .reply-copy,
    .msg-assistant:focus-within .reply-copy { opacity: 1; }
}

.reply-copy:hover { background: var(--bg-color-base); color: var(--text-color-primary); }

.jump-to-latest {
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
    padding-inline: 4px;
    color: var(--chat-accent-text);
    font-size: 12px;
    white-space: nowrap;
}

@media (pointer: coarse) {
    .writing-starters-trigger {
        min-height: 36px;
    }
}

@media (max-width: 480px) {
    .msg-assistant :deep(.content-theme[data-content-variant="chat"]) {
        --content-block-gap: 0.875rem;
    }

    .chat-body {
        padding-top: 16px;
    }

    .chat-msg {
        gap: 8px;
    }

    .chat-footer {
        padding-bottom: max(8px, env(safe-area-inset-bottom));
    }
}

@media (max-height: 480px) {
    .is-empty .chat-body,
    .is-empty .chat-footer {
        padding-block: 16px 12px;
    }
}
</style>
