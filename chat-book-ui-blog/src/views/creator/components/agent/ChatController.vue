<template>
    <div class="chat-controller">
        <header class="chat-header">
            <div class="chat-header-inner">
                <div class="chat-heading">
                    <h1 class="chat-title">AI 创作</h1>
                    <span class="scene-badge">{{ store.currentSceneLabel }}</span>
                </div>
                <div class="chat-actions">
                    <UiButton
                        v-if="store.hasMessages || store.generatingDraft"
                        class="primary-action-btn"
                        type="primary"
                        :loading="store.generatingDraft"
                        :disabled="!store.hasMessages || store.chatting || store.loadingSession || store.hasPendingInteractiveForm || (!store.isDraftReady && store.currentScene !== 'EDIT')"
                        @click="store.createDraftFromSession"
                    >
                        {{ store.generateButtonLabel }}
                    </UiButton>
                    <slot name="header-actions" />
                </div>
            </div>
        </header>

        <div class="chat-main" :class="{ 'is-empty': showWelcome }">
            <div class="chat-body custom-scrollbar" ref="chatBodyRef" @scroll="handleChatScroll">
                <div v-if="store.loadingSession" class="chat-column chat-loading" role="status">
                    <p>{{ store.sessionStatusLabel }}</p>
                    <UiSkeleton :rows="6" animated />
                </div>

                <section v-else-if="showWelcome" class="chat-column chat-welcome" aria-labelledby="chat-welcome-title">
                    <span class="welcome-icon" aria-hidden="true"><UiIcon><EditPen /></UiIcon></span>
                    <h2 id="chat-welcome-title">今天想写点什么？</h2>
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
                    <div class="input-wrapper">
                        <UiInput
                            v-model="inputValue"
                            type="textarea"
                            resize="none"
                            :autosize="{ minRows: 2, maxRows: 6 }"
                            maxlength="1200"
                            aria-label="创作消息"
                            :placeholder="inputPlaceholder"
                            @keydown.ctrl.enter.prevent="handleSend"
                            :disabled="inputDisabled"
                        />
                        <div class="input-actions">
                            <span class="input-shortcut" aria-hidden="true">
                                <kbd>Ctrl</kbd><span>+</span><kbd>Enter</kbd>
                            </span>
                            <UiButton
                                v-if="store.chatting"
                                class="interrupt-btn"
                                text
                                :loading="store.interruptingChat"
                                @click="handleInterrupt"
                            >
                                打断回复
                            </UiButton>
                            <UiButton
                                class="send-btn"
                                type="primary"
                                aria-keyshortcuts="Control+Enter"
                                :loading="store.creatingSession"
                                :disabled="!canSend"
                                @click="handleSend"
                            >
                                <span>发送</span>
                                <UiIcon aria-hidden="true"><Position /></UiIcon>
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
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon, UiSkeleton } from '@/components/ui/primitives.js';
import { computed, ref, watch, nextTick, onBeforeUnmount } from 'vue';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import InteractiveFormCard from '@/views/creator/components/agent/InteractiveFormCard.vue';
import StreamingMessageRenderer from '@/views/creator/components/agent/StreamingMessageRenderer.vue';
import { PenLine as EditPen, Send as Position } from '@/components/ui/icons.js';

const store = useAgentStudioStore();
const inputValue = ref('');
const chatBodyRef = ref(null);
const shouldAutoFollow = ref(true);
let scheduledScrollTimer = null;
const AUTO_SCROLL_THRESHOLD_PX = 40;
const AUTO_SCROLL_INTERVAL_MS = 64;
const showWelcome = computed(() => !store.hasMessages && !store.loadingSession);
const inputDisabled = computed(() => (
    store.loadingSession || store.creatingSession || store.generatingDraft || store.hasPendingInteractiveForm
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

.chat-header {
    flex: none;
    padding-inline: var(--chat-gutter);
    border-bottom: 1px solid var(--border-color-base);
}

.chat-header-inner,
.chat-column {
    width: 100%;
    max-width: var(--chat-column-width);
    margin-inline: auto;
}

.chat-header-inner {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px 12px;
    flex-wrap: wrap;
    min-height: 64px;
    padding-block: 12px;
}

.chat-heading,
.chat-actions {
    display: flex;
    align-items: center;
    gap: 8px;
}

.chat-title {
    margin: 0;
    font-size: 17px;
    font-weight: 700;
    white-space: nowrap;
}

.scene-badge {
    padding: 3px 9px;
    border-radius: 6px;
    background: var(--chat-accent-surface);
    color: var(--chat-accent-text);
    font-size: 12px;
    font-weight: 600;
    white-space: nowrap;
}

.chat-actions {
    margin-inline-start: auto;
}

.primary-action-btn {
    margin: 0;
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
    background: radial-gradient(ellipse 520px 370px at 50% 40%, rgba(var(--color-primary-rgb), 0.065), transparent);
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

.welcome-icon,
.assistant-icon {
    display: inline-grid;
    place-items: center;
    background: var(--chat-accent-surface);
    border: 1px solid var(--chat-accent-border);
    color: var(--chat-accent-text);
}

.welcome-icon {
    width: 58px;
    height: 58px;
    border-radius: 18px;
    margin-bottom: 20px;
    font-size: 27px;
}

.chat-welcome h2 {
    margin: 0;
    font-size: clamp(24px, 3.2vw, 38px);
    font-weight: 700;
    line-height: 1.2;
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
    width: 32px;
    height: 32px;
    border-radius: 10px;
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
    border-radius: 16px;
    background: var(--bg-color-white);
    box-shadow: var(--box-shadow-base);
    transition: border-color 0.2s ease, box-shadow 0.2s ease;
}

.is-empty .input-wrapper {
    border-color: var(--chat-accent-border);
    box-shadow: var(--box-shadow-hover);
}

.input-wrapper:focus-within {
    border-color: var(--color-primary);
    box-shadow: 0 0 0 3px rgba(var(--color-primary-rgb), 0.14);
}

.input-wrapper :deep(.ui-textarea__inner) {
    max-height: 30dvh;
    padding: 4px;
    background: transparent;
    box-shadow: none;
    color: var(--text-color-primary);
    font-size: 14px;
    line-height: 1.6;
}

.input-wrapper :deep(.ui-textarea__inner::placeholder) {
    color: var(--text-color-secondary);
}

.input-actions {
    display: flex;
    justify-content: flex-end;
    align-items: center;
    gap: 8px;
    margin-top: 5px;
}

.input-shortcut {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin-inline-end: auto;
    color: var(--text-color-secondary);
    font-size: 11px;
}

.input-shortcut kbd {
    padding: 1px 5px;
    border: 1px solid var(--border-color-base);
    border-radius: 4px;
    font: inherit;
}

.interrupt-btn,
.send-btn {
    margin: 0;
}

.send-btn {
    border-radius: 8px;
}

.send-btn .ui-icon {
    margin-inline-start: 5px;
}

.send-btn:disabled {
    border-color: transparent;
    background: var(--bg-color-base);
    color: var(--text-color-secondary);
}

.footer-hint {
    margin: 8px 2px 0;
    color: var(--text-color-secondary);
    font-size: 12px;
    line-height: 1.5;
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

@media (pointer: coarse) {
    .input-shortcut {
        display: none;
    }
}

@media (max-height: 480px) {
    .is-empty .chat-body,
    .is-empty .chat-footer {
        padding-block: 16px 12px;
    }

    .welcome-icon {
        width: 40px;
        height: 40px;
        margin-bottom: 10px;
        font-size: 20px;
    }
}
</style>
