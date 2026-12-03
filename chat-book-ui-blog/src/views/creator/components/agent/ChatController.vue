<template>
    <div class="chat-controller">
        <div v-if="store.sessionHeading || showDraftAction" class="chat-toolbar">
            <h1 v-if="store.sessionHeading" class="chat-title" :title="store.sessionHeading">{{ store.sessionHeading }}</h1>
            <UiButton
                v-if="showDraftAction"
                class="primary-action-btn"
                type="primary"
                :loading="store.generatingDraft"
                :disabled="store.chatting || store.loadingSession || deletingActiveSession || !store.canGenerateFirstDraft"
                @click="store.createDraftFromSession"
            >
                按计划生成首稿
            </UiButton>
        </div>

        <div class="chat-main" :class="{ 'is-empty': showWelcome }">
            <div class="chat-body custom-scrollbar" ref="chatBodyRef" @scroll="handleChatScroll">
                <div v-if="store.loadingSession" class="chat-column chat-loading" role="status">
                    <p>{{ store.sessionStatusLabel }}</p>
                    <UiSkeleton :rows="6" animated />
                </div>

                <section v-else-if="showWelcome" class="chat-column chat-welcome" aria-labelledby="chat-welcome-title">
                    <component :is="store.sessionHeading ? 'h2' : 'h1'" id="chat-welcome-title" class="welcome-title" :style="{ '--welcome-title-length': welcomeTitle.length }">
                        <span class="welcome-title-line">
                            <span class="welcome-title-text">{{ welcomeTitle }}</span>
                            <span class="welcome-pen" aria-hidden="true"><UiIcon><EditPen /></UiIcon></span>
                        </span>
                    </component>
                    <p>从一个主题、问题或观点开始，和 AI 一起梳理思路、补充证据，找到值得写的方向。</p>
                </section>

                <div v-else class="chat-column chat-list">
                    <div class="chat-context">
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
                    >
                        <span v-if="msg.role === 'assistant'" class="assistant-icon" aria-label="AI 助手" role="img">
                            <UiIcon aria-hidden="true"><EditPen /></UiIcon>
                        </span>
                        <InteractiveFormCard
                            v-if="msg.role === 'assistant' && msg.messageType === 'interactive_form'"
                            class="msg-interactive-card"
                            :message="msg"
                            :disabled="store.chatting || store.generatingDraft"
                            @submit="handleInteractiveSubmit(msg, $event)"
                        />
                        <div v-else class="msg-bubble">
                            <p v-if="msg.streaming && !msg.content" class="streaming-hint">
                                <span class="typing-dot"></span> 正在思考...
                            </p>
                            <StreamingMessageRenderer
                                v-else-if="msg.role === 'assistant' && msg.messageType === 'text'"
                                :content="msg.previewText || msg.content"
                                :streaming="msg.streaming && !store.chatPreviewSettled"
                            />
                            <RichTextViewer v-else :html="renderHtml(msg.content)" variant="chat" />
                        </div>
                    </article>
                </div>
            </div>

            <footer class="chat-footer">
                <div class="chat-column">
                    <div ref="composerRef" class="input-wrapper">
                        <UiInput
                            v-model="inputValue"
                            type="textarea"
                            resize="none"
                            :autosize="{ minRows: 2, maxRows: 6 }"
                            :maxlength="messageMaxLength"
                            aria-label="创作消息"
                            :placeholder="inputPlaceholder"
                            @keydown.enter="handleInputEnter"
                            :disabled="inputDisabled"
                        />
                        <div class="input-actions">
                            <UiDropdown v-if="showWelcome" placement="top-start" @command="applyWritingStarter">
                                <UiButton
                                    class="writing-starters-trigger"
                                    text
                                    aria-haspopup="menu"
                                    :disabled="inputDisabled"
                                >
                                    <UiIcon aria-hidden="true"><Plus /></UiIcon>
                                    <span>写作起点</span>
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
                            <ModelPicker />
                            <UiButton
                                v-if="store.chatting"
                                class="composer-action interrupt-btn"
                                round
                                aria-label="打断回复"
                                title="打断回复"
                                :loading="store.interruptingChat"
                                @click="handleInterrupt"
                            >
                                <UiIcon v-if="!store.interruptingChat" aria-hidden="true"><Square /></UiIcon>
                            </UiButton>
                            <UiButton
                                v-else
                                class="composer-action send-btn"
                                type="primary"
                                round
                                aria-label="发送"
                                title="发送"
                                :loading="store.creatingSession"
                                :disabled="!canSend"
                                @click="handleSend"
                            >
                                <UiIcon v-if="!store.creatingSession" aria-hidden="true"><ArrowUp /></UiIcon>
                            </UiButton>
                        </div>
                    </div>
                    <p v-if="footerHint" class="footer-hint" role="status">{{ footerHint }}</p>
                </div>
            </footer>
        </div>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon, UiSkeleton } from '@/components/ui/primitives.js';
import { computed, ref, watch, nextTick, onBeforeUnmount } from 'vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import ModelPicker from '@/views/creator/components/agent/ModelPicker.vue';
import InteractiveFormCard from '@/views/creator/components/agent/InteractiveFormCard.vue';
import StreamingMessageRenderer from '@/views/creator/components/agent/StreamingMessageRenderer.vue';
import { ArrowUp, Compass, List, PenLine as EditPen, Plus, Square, WandSparkles } from '@/components/ui/icons.js';

const store = useAgentStudioStore();
const inputValue = ref('');
const chatBodyRef = ref(null);
const composerRef = ref(null);
const shouldAutoFollow = ref(true);
let scheduledScrollTimer = null;
const AUTO_SCROLL_THRESHOLD_PX = 40;
const AUTO_SCROLL_INTERVAL_MS = 64;
const welcomeTitle = '今天想写点什么？';
const messageMaxLength = 1200;
const writingStarters = [
    { label: '梳理思路', icon: WandSparkles, tone: 'violet', instruction: '帮我梳理值得展开的观点和需要补充的证据。' },
    { label: '找切入点', icon: Compass, tone: 'teal', instruction: '给我几个适合开篇的切入点，帮我选一个值得写的角度。' },
    { label: '搭建提纲', icon: List, tone: 'blue', instruction: '帮我搭一个文章提纲，说明每一节要解决什么问题。' }
];
const showWelcome = computed(() => !store.hasMessages && !store.loadingSession);
const showDraftAction = computed(() => store.canGenerateFirstDraft || store.generatingDraft);
const deletingActiveSession = computed(() => Boolean(store.deletingSessionId && store.deletingSessionId === store.sessionId));
const inputDisabled = computed(() => (
    store.loadingSession || store.creatingSession || store.generatingDraft || store.hasPendingInteractiveForm || deletingActiveSession.value
));
const canSend = computed(() => (
    !inputDisabled.value && !store.chatting && !store.interruptingChat && Boolean(inputValue.value.trim())
));
const inputPlaceholder = computed(() => {
    if (store.hasPendingInteractiveForm) return '请先完成上方问题卡片';
    return showWelcome.value ? '写下你想探讨的主题或问题…' : '继续你的讨论…';
});
const footerHint = computed(() => {
    if (store.hasPendingInteractiveForm) return '请先完成上方问题卡片，AI 会根据你的回答继续。';
    if (store.chatting && store.chatPreviewSettled) return '可见回复已完成，正在同步最终结果。';
    if (store.chatting) return '正在回复。你可以先编辑下一条消息，也可以打断当前回复。';
    if (store.generatingDraft || store.optimizingDraft) return store.sessionStatusLabel;
    return showWelcome.value || store.loadingSession ? '' : store.sceneFooterHint;
});

const handleSend = () => {
    if (!canSend.value) return;
    
    const content = inputValue.value;
    inputValue.value = '';

    store.sendMessage(content);
};

const handleInputEnter = (event) => {
    if (event.isComposing || event.keyCode === 229 || event.altKey || event.metaKey || event.shiftKey) return;

    event.preventDefault();
    if (!event.ctrlKey) {
        handleSend();
        return;
    }

    const textarea = event.currentTarget;
    const { value, selectionStart, selectionEnd, maxLength } = textarea;
    if (value.length - (selectionEnd - selectionStart) >= maxLength) return;

    textarea.setRangeText('\n', selectionStart, selectionEnd, 'end');
    inputValue.value = textarea.value;
};

const applyWritingStarter = async (instruction) => {
    const textarea = composerRef.value?.querySelector('textarea');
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
    if (scheduledScrollTimer == null) {
        return;
    }
    clearTimeout(scheduledScrollTimer);
    scheduledScrollTimer = null;
};

const syncAutoFollowState = () => {
    if (!chatBodyRef.value) {
        shouldAutoFollow.value = true;
        return;
    }
    const { scrollHeight, scrollTop, clientHeight } = chatBodyRef.value;
    shouldAutoFollow.value = scrollHeight - scrollTop - clientHeight <= AUTO_SCROLL_THRESHOLD_PX;
};

const scrollToBottom = () => {
    if (!chatBodyRef.value) {
        return;
    }
    chatBodyRef.value.scrollTop = chatBodyRef.value.scrollHeight;
    shouldAutoFollow.value = true;
};

const scheduleAutoScroll = ({ force = false } = {}) => {
    if (!chatBodyRef.value || (!force && !shouldAutoFollow.value)) {
        return;
    }
    if (scheduledScrollTimer != null) {
        return;
    }
    scheduledScrollTimer = setTimeout(() => {
        scheduledScrollTimer = null;
        scrollToBottom();
    }, AUTO_SCROLL_INTERVAL_MS);
};

const handleChatScroll = () => {
    syncAutoFollowState();
};

watch(() => {
    const lastMessage = store.visibleMessages[store.visibleMessages.length - 1];
    return [
        store.visibleMessages.length,
        lastMessage?.id ?? '',
        lastMessage?.content ?? '',
        lastMessage?.previewText ?? ''
    ];
}, async () => {
    await nextTick();
    scheduleAutoScroll();
}, {
    flush: 'post'
});

onBeforeUnmount(() => {
    cancelScheduledAutoScroll();
});
</script>

<style scoped>
.chat-controller {
    --chat-column-width: 784px;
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
    font-size: 15px;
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
    padding: 24px var(--chat-gutter) 12px;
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
    --welcome-typing-duration: calc(var(--welcome-title-length) * 105ms);
    --welcome-typing-steps: steps(var(--welcome-title-length));
    display: inline-block;
    margin: 0;
    padding-inline-end: 0.85em;
    font-size: clamp(18px, 6.5vw, 38px);
    font-weight: 700;
    line-height: 1.2;
}

.welcome-title-line {
    position: relative;
    display: block;
    white-space: nowrap;
}

.welcome-title-text {
    display: block;
}

.welcome-pen {
    position: absolute;
    inset-block: 0;
    inset-inline-start: 100%;
    display: flex;
    align-items: center;
    margin-inline-start: 0.16em;
    font-size: 0.68em;
    color: var(--chat-accent-text);
}

@media (prefers-reduced-motion: no-preference) {
    .welcome-title-text {
        animation: welcome-type var(--welcome-typing-duration) var(--welcome-typing-steps) 160ms both;
    }

    .welcome-pen {
        animation: welcome-pen-move var(--welcome-typing-duration) var(--welcome-typing-steps) 160ms both;
    }
}

@keyframes welcome-type {
    from { clip-path: inset(0 100% 0 0); }
    to { clip-path: inset(0); }
}

@keyframes welcome-pen-move {
    from { inset-inline-start: 0%; }
    to { inset-inline-start: 100%; }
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
    gap: 20px;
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
    display: flex;
    align-items: flex-start;
    gap: 12px;
    min-width: 0;
}

.assistant-icon {
    display: inline-grid;
    place-items: center;
    width: 32px;
    height: 32px;
    border-radius: 10px;
    background: var(--chat-accent-surface);
    border: 1px solid var(--chat-accent-border);
    color: var(--chat-accent-text);
    flex: none;
    font-size: 16px;
}

.msg-user {
    justify-content: flex-end;
}

.msg-system {
    justify-content: center;
}

.msg-bubble {
    min-width: 0;
    max-width: 100%;
    font-size: 14px;
    line-height: 1.65;
    overflow-wrap: anywhere;
    overflow-x: auto;
}

.msg-assistant .msg-bubble {
    flex: 1;
    padding: 4px 0;
}

.msg-user .msg-bubble {
    max-width: 86%;
    padding: 8px 14px;
    border: 1px solid var(--chat-accent-border);
    border-radius: 14px 14px 4px 14px;
    background: var(--chat-accent-surface);
}

.msg-user :deep(.rich-text-viewer__body > :first-child) {
    margin-top: 0;
}

.msg-user :deep(.rich-text-viewer__body > :last-child) {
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
    padding: 10px var(--chat-gutter) 18px;
}

.is-empty .chat-footer {
    margin-bottom: auto;
    padding-top: 24px;
    padding-bottom: clamp(36px, 9dvh, 100px);
}

.input-wrapper {
    padding: 10px 12px;
    border: 1px solid var(--border-color-base);
    border-radius: 18px;
    background: var(--bg-color-white);
    box-shadow: var(--box-shadow-base);
    transition: border-color 0.2s ease;
}

.is-empty .input-wrapper {
    border-color: var(--chat-accent-border);
}

.input-wrapper:has(textarea:focus) {
    border-color: var(--color-primary);
}

.input-wrapper :deep(.ui-textarea__inner) {
    max-height: 30dvh;
    padding: 4px;
    border: 0;
    background: transparent;
    box-shadow: none;
    color: var(--text-color-primary);
    font-size: 14px;
    line-height: 1.6;
}

.input-wrapper :deep(.ui-textarea__inner:focus-visible) {
    outline: none;
}

@media (forced-colors: active) {
    .input-wrapper:has(textarea:focus) {
        border-color: Highlight;
    }
}

.input-wrapper :deep(.ui-textarea__inner::placeholder) {
    color: var(--text-color-secondary);
}

.input-actions {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 5px;
}

.writing-starters-trigger {
    --control-bg: var(--chat-accent-surface);
    --control-hover-bg: var(--color-primary-light);
    --control-hover-border: var(--chat-accent-border);
    gap: 5px;
    min-height: 30px;
    padding-inline: 8px;
    border-radius: 8px;
    color: var(--chat-accent-text);
    font-size: 13px;
    font-weight: 600;
}

.writing-starters-trigger .ui-icon {
    font-size: 14px;
}

.composer-action {
    flex: none;
    width: 32px;
    min-height: 32px;
    margin: 0;
    margin-inline-start: auto;
    padding: 0;
    font-size: 16px;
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

.send-btn:disabled {
    border-color: transparent;
    background: var(--bg-color-base);
    color: var(--text-color-secondary);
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

.footer-hint {
    margin: 8px 2px 0;
    color: var(--text-color-secondary);
    font-size: 12px;
    line-height: 1.5;
}

@media (pointer: coarse) {
    .writing-starters-trigger,
    .composer-action {
        min-height: 36px;
    }

    .composer-action {
        width: 36px;
    }
}

@media (max-width: 480px) {
    .chat-body {
        padding-top: 16px;
    }

    .chat-msg {
        gap: 8px;
    }

    .chat-footer {
        padding-bottom: max(12px, env(safe-area-inset-bottom));
    }
}

@media (max-height: 480px) {
    .is-empty .chat-body,
    .is-empty .chat-footer {
        padding-block: 16px 12px;
    }
}
</style>
