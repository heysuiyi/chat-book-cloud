<template>
    <section class="editor-ai-panel" aria-label="AI 编辑助手">
        <header class="editor-ai-panel__header">
            <div class="editor-ai-panel__heading">
                <span class="editor-ai-panel__mark"><WandSparkles aria-hidden="true" /></span>
                <h2>AI 编辑助手</h2>
            </div>
            <button class="editor-ai-panel__close" type="button" aria-label="关闭 AI 编辑助手" @click="emit('close')">
                <Close aria-hidden="true" />
            </button>
        </header>

        <div class="editor-ai-panel__body">
            <div ref="messageListRef" class="editor-ai-panel__messages custom-scrollbar" role="log" aria-label="编辑对话">
                <p v-if="loadingHistory" class="editor-ai-panel__status" role="status">正在加载创作会话…</p>
                <p v-else-if="historyError" class="editor-ai-panel__status" role="status">{{ historyError }}</p>
                <div v-if="!loadingHistory && messages.length === 0" class="editor-ai-panel__empty">
                    <span class="editor-ai-panel__mark editor-ai-panel__mark--large"><WandSparkles aria-hidden="true" /></span>
                    <h3>需要我帮你改哪里？</h3>
                    <p>选中正文可修改指定内容，也可以直接提出整篇修改要求。</p>
                    <div class="editor-ai-panel__suggestions">
                        <button
                            class="editor-ai-panel__suggestion"
                            type="button"
                            :disabled="disabled || !hasEditor || Boolean(inputValue.trim())"
                            @click="useSuggestion"
                        >
                            <PenLine aria-hidden="true" />
                            <span>{{ suggestion.label }}</span>
                            <ArrowRight aria-hidden="true" />
                        </button>
                    </div>
                </div>

                <article
                    v-for="message in messages"
                    :key="message.id"
                    class="editor-ai-panel__message"
                    :class="`is-${message.role}`"
                    :aria-label="message.role === 'assistant' ? 'AI 回复' : message.role === 'user' ? '用户消息' : undefined"
                >
                    <p v-if="message.role === 'user' && message.targetLabel" class="editor-ai-panel__message-meta">
                        {{ message.targetLabel }}
                    </p>
                    <StreamingMessageRenderer v-if="message.role === 'assistant'" :content="message.content" />
                    <p v-else class="editor-ai-panel__message-text">{{ message.content }}</p>
                    <details
                        v-if="message.canApply"
                        class="editor-ai-panel__message-preview"
                    >
                        <summary>{{ message.applyTarget === APPLY_TARGET.REPLACE_DRAFT ? '整篇草稿预览' : '修改预览' }}</summary>
                        <StreamingMessageRenderer v-if="message.result" :content="message.result" />
                        <p v-else>删除选中的内容</p>
                    </details>
                    <div
                        v-if="message.role === 'assistant' && message.canApply && !message.applied"
                        class="editor-ai-panel__message-actions"
                    >
                        <UiButton size="small" type="primary" plain :disabled="disabled" @click="handleApplyMessage(message.id)">
                            {{ message.applyTarget === APPLY_TARGET.REPLACE_DRAFT ? '替换整篇正文' : '应用到选区' }}
                        </UiButton>
                    </div>
                    <p v-if="message.applied" class="editor-ai-panel__message-applied">
                        已应用到正文，可用 Ctrl+Z 撤销
                    </p>
                    <p v-if="message.applyError" class="editor-ai-panel__message-error">
                        {{ message.applyError }}
                    </p>
                </article>
                <p v-if="requesting" class="editor-ai-panel__pending" role="status">正在生成回复…</p>
            </div>

            <div class="editor-ai-panel__composer">
                <section
                    v-if="selectionState.hasSelection"
                    class="editor-ai-panel__selection-preview"
                    aria-label="待替换的正文"
                >
                    <div class="editor-ai-panel__selection-heading">
                        <FileText aria-hidden="true" />
                        <span>已选中 {{ selectionState.text.length }} 字</span>
                    </div>
                    <p tabindex="0">{{ selectionState.text }}</p>
                </section>

                <MessageComposer
                    ref="composerRef"
                    v-model="inputValue"
                    label="草稿修改要求"
                    :max-length="1000"
                    :placeholder="selectionState.hasSelection ? '描述你希望如何修改选中的内容…' : '描述你希望如何修改整篇草稿…'"
                    :disabled="requesting || loadingHistory || disabled || !hasEditor"
                    :sending="requesting"
                    @send="handleSendMessage"
                >
                    <template #leading>
                        <span class="editor-ai-panel__scope">
                            {{ disabled ? '正在生成首稿' : selectionState.hasSelection ? '精确修改' : '修改整篇草稿' }}
                        </span>
                    </template>
                </MessageComposer>
            </div>
        </div>
    </section>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import MessageComposer from '@/components/common/MessageComposer.vue';
import { computed, nextTick, onBeforeUnmount, ref, unref, watch } from 'vue';
import { notify } from '@/utils/feedback.js';
import { ArrowRight, FileText, PenLine, WandSparkles, X as Close } from '@/components/ui/icons.js';

import { buildRichTextEditorHtml } from '@/components/common/rich-text/content-pipeline.js';
import StreamingMessageRenderer from '@/views/creator/components/agent/StreamingMessageRenderer.vue';
import { assistEditorContent, getEditorConversation } from '@/views/creator/_domain/agent.js';

const APPLY_TARGET = Object.freeze({
    REPLACE_DRAFT: 'REPLACE_DRAFT',
    REPLACE_SELECTION: 'REPLACE_SELECTION'
});
const PRECISE_EDIT_TOOL = 'precise_edit_draft';

const props = defineProps({
    editor: {
        type: [Object, Function],
        default: null
    },
    title: {
        type: String,
        default: ''
    },
    summary: {
        type: String,
        default: ''
    },
    articleId: {
        type: Number,
        default: null
    },
    sessionId: {
        type: Number,
        default: null
    },
    disabled: {
        type: Boolean,
        default: false
    }
});

const emit = defineEmits(['close', 'conversation']);

const editorInstance = computed(() => unref(props.editor));
const hasEditor = computed(() => Boolean(editorInstance.value?.state?.doc));
const requesting = ref(false);
const inputValue = ref('');
const composerRef = ref(null);
const messageListRef = ref(null);
const messages = ref([]);
const conversationSessionId = ref(null);
const loadingHistory = ref(false);
const historyError = ref('');
let conversationRevision = 0;
const selectionState = ref({
    from: 0,
    to: 0,
    hasSelection: false,
    text: ''
});

const suggestion = computed(() => selectionState.value.hasSelection
    ? { label: '润色选区', prompt: '请把选中这段写得更清楚流畅，保留原意和关键细节。' }
    : { label: '润色整篇', prompt: '请润色整篇草稿，让行文更流畅，保留原有结构和关键细节。' }
);

const useSuggestion = () => {
    inputValue.value = suggestion.value.prompt;
    composerRef.value?.focusSelection(inputValue.value.length, inputValue.value.length);
};

const syncSelectionState = () => {
    const editor = editorInstance.value;
    if (!editor?.state?.selection || !editor?.state?.doc) {
        selectionState.value = {
            from: 0,
            to: 0,
            hasSelection: false,
            text: ''
        };
        return;
    }

    const { from, to } = editor.state.selection;
    const text = from !== to
        ? editor.state.doc.textBetween(from, to, '\n\n', '\n\n')
        : '';
    const hasSelection = Boolean(text.trim());

    selectionState.value = {
        from,
        to,
        hasSelection,
        text
    };

};

const detachEditorListeners = (editor) => {
    if (!editor?.off) {
        return;
    }
    editor.off('selectionUpdate', syncSelectionState);
    editor.off('transaction', syncSelectionState);
};

const attachEditorListeners = (editor) => {
    if (!editor?.on) {
        syncSelectionState();
        return;
    }
    editor.on('selectionUpdate', syncSelectionState);
    editor.on('transaction', syncSelectionState);
    syncSelectionState();
};

const scrollMessagesToBottom = async () => {
    await nextTick();
    if (!messageListRef.value) {
        return;
    }
    messageListRef.value.scrollTop = messageListRef.value.scrollHeight;
};

const createMessage = (role, content, extras = {}) => ({
    id: extras.id ?? `${Date.now()}-${Math.random()}`,
    role,
    content,
    targetLabel: extras.targetLabel || '',
    result: extras.result || '',
    applyTarget: extras.applyTarget || null,
    selectionSnapshot: extras.selectionSnapshot || null,
    draftSnapshot: extras.draftSnapshot || '',
    canApply: Boolean(extras.canApply),
    applied: Boolean(extras.applied),
    applyError: extras.applyError || ''
});

const getEditorPlainText = () => {
    const editor = editorInstance.value;
    if (!editor?.state?.doc) {
        return '';
    }
    if (typeof editor.getText === 'function') {
        const text = editor.getText({ blockSeparator: '\n\n' });
        if (typeof text === 'string' && text.trim()) {
            return text;
        }
    }
    return editor.state.doc.textBetween(0, editor.state.doc.content.size, '\n\n', '\n\n');
};

const applyResultToEditor = ({ result, applyTarget, selectionSnapshot }) => {
    const editor = editorInstance.value;
    if (!editor?.state?.doc) {
        return false;
    }

    const html = result ? buildRichTextEditorHtml(result, 'markdown') : '';
    if (result && !html) {
        return false;
    }

    if (applyTarget === APPLY_TARGET.REPLACE_SELECTION) {
        const currentSelection = editor.state.selection;
        if (!currentSelection || !selectionSnapshot.hasSelection
            || currentSelection.from !== selectionSnapshot.from || currentSelection.to !== selectionSnapshot.to) {
            return false;
        }
        const currentSelectedText = editor.state.doc.textBetween(currentSelection.from, currentSelection.to, '\n\n', '\n\n');
        if (currentSelectedText !== selectionSnapshot.text) {
            return false;
        }
        const range = {
            from: currentSelection.from,
            to: currentSelection.to
        };
        const chain = editor.chain().focus();
        return result ? chain.insertContentAt(range, html).run() : chain.deleteRange(range).run();
    }

    return editor.chain().focus().setContent(html).run();
};

const handleApplyMessage = (messageId) => {
    const messageIndex = messages.value.findIndex((message) => message.id === messageId);
    if (messageIndex < 0) {
        return;
    }

    const message = messages.value[messageIndex];
    if (props.disabled || !message?.canApply || message.applied) {
        return;
    }

    const draftChanged = message.applyTarget === APPLY_TARGET.REPLACE_DRAFT
        && editorInstance.value?.getHTML() !== message.draftSnapshot;
    if (draftChanged) {
        message.applyError = '草稿已变化，请基于当前正文重新生成整篇修改。';
        notify.warning(message.applyError);
        return;
    }

    const applied = applyResultToEditor(message);

    if (!applied) {
        messages.value[messageIndex] = {
            ...message,
            applyError: message.applyTarget === APPLY_TARGET.REPLACE_SELECTION
                ? '选区已经变化，请重新选中对应内容后重新发起这次修改。'
                : '这次候选修改没能成功应用到正文，请再试一次。'
        };
        notify.warning(messages.value[messageIndex].applyError);
        return;
    }

    messages.value[messageIndex] = {
        ...message,
        applied: true,
        applyError: ''
    };
    notify.success('已应用到正文');
};

const handleSendMessage = async () => {
    if (requesting.value || loadingHistory.value || props.disabled) {
        return;
    }
    if (!hasEditor.value) {
        notify.warning('编辑器还没有准备好，请稍后再试');
        return;
    }

    const instruction = inputValue.value.trim();
    if (!instruction) return;

    syncSelectionState();
    const selectionSnapshot = { ...selectionState.value };
    const replacesSelection = selectionSnapshot.hasSelection;
    const target = replacesSelection ? APPLY_TARGET.REPLACE_SELECTION : APPLY_TARGET.REPLACE_DRAFT;
    if (!replacesSelection && editorInstance.value.isEmpty) {
        notify.warning('请先输入草稿正文，再发起整篇修改');
        return;
    }
    const draftSnapshot = replacesSelection ? '' : editorInstance.value.getHTML();
    const fullContent = replacesSelection ? getEditorPlainText().trim() : draftSnapshot;
    const revision = conversationRevision;
    const articleId = props.articleId;
    const sessionId = conversationSessionId.value ?? props.sessionId;
    requesting.value = true;
    messages.value.push(createMessage('user', instruction, {
        targetLabel: replacesSelection ? '精确修改' : '修改整篇草稿'
    }));
    await scrollMessagesToBottom();
    if (revision !== conversationRevision) return;

    try {
        const response = await assistEditorContent({
            articleId,
            sessionId,
            mode: 'EDIT',
            applyTarget: target,
            instruction,
            title: props.title,
            summary: props.summary,
            content: fullContent,
            selectedText: replacesSelection ? selectionSnapshot.text : ''
        });
        if (revision !== conversationRevision) return;
        if (response?.sessionId) {
            conversationSessionId.value = response.sessionId;
            emit('conversation', response.sessionId);
        }
        const canApply = replacesSelection
            ? response?.tool === PRECISE_EDIT_TOOL && typeof response.result === 'string'
            : Boolean(response?.result?.trim());
        const resultMarkdown = canApply ? response.result : '';
        const replyText = String(response?.reply || '').trim()
            || (canApply ? '已生成候选修改，可预览后应用。' : '这次没有生成可应用的修改。');

        messages.value.push(createMessage(
            'assistant',
            replyText,
            {
                result: resultMarkdown,
                applyTarget: target,
                selectionSnapshot,
                draftSnapshot,
                canApply
            }
        ));
        inputValue.value = '';
        if (canApply) {
            notify.success('AI 已生成候选修改');
        }
    } catch (error) {
        if (revision !== conversationRevision) return;
        console.error('Failed to assist editor content:', error);
        messages.value.push(createMessage(
            'assistant',
            error?.message || '这次生成失败了，请换一种说法再试一次。'
        ));
        notify.error(error?.message || 'AI 编辑失败，请稍后重试');
    } finally {
        if (revision === conversationRevision) {
            requesting.value = false;
            await scrollMessagesToBottom();
            syncSelectionState();
        }
    }
};

watch([() => props.articleId, () => props.sessionId], async ([articleId, sessionId], previous = []) => {
    const [previousArticleId] = previous;
    if (sessionId && sessionId === conversationSessionId.value
        && (articleId === previousArticleId || !previousArticleId)) return;

    // 换文章时丢弃旧响应和待应用选区，消息统一由服务端会话恢复。
    const revision = ++conversationRevision;
    conversationSessionId.value = null;
    messages.value = [];
    requesting.value = false;
    historyError.value = '';
    loadingHistory.value = Boolean(articleId || sessionId);
    if (!loadingHistory.value) return;
    try {
        const history = await getEditorConversation(articleId, sessionId);
        if (revision !== conversationRevision) return;
        conversationSessionId.value = history?.sessionId ?? null;
        messages.value = (history?.messages ?? []).map((message) => createMessage(
            String(message.role).toLowerCase(), message.content, { id: message.id }
        ));
    } catch {
        if (revision === conversationRevision) historyError.value = '暂时无法加载创作会话。';
    } finally {
        if (revision === conversationRevision) loadingHistory.value = false;
    }
}, { immediate: true });

watch(editorInstance, (nextEditor, prevEditor) => {
    detachEditorListeners(prevEditor);
    attachEditorListeners(nextEditor);
}, { immediate: true });

watch(() => messages.value.length, () => {
    scrollMessagesToBottom();
});

onBeforeUnmount(() => {
    conversationRevision++;
    detachEditorListeners(editorInstance.value);
});
</script>

<style scoped>
.editor-ai-panel {
    --panel-accent: var(--color-primary-active);
    --panel-tint: color-mix(in srgb, var(--color-primary) 9%, var(--bg-color-white));
    --panel-line: var(--border-color-light);
    --panel-inset: clamp(10px, 4cqi, 24px);
    display: flex;
    flex: 1;
    min-height: 0;
    height: 100%;
    flex-direction: column;
    container-type: inline-size;
    color: var(--text-color-primary);
    background: var(--bg-color-white);
}

.editor-ai-panel__header,
.editor-ai-panel__heading {
    display: flex;
    align-items: center;
    gap: 10px;
}

.editor-ai-panel__header {
    flex: none;
    justify-content: space-between;
    padding: 12px var(--panel-inset);
    border-bottom: 1px solid var(--panel-line);
}

.editor-ai-panel__heading {
    min-width: 0;
}

.editor-ai-panel__heading h2 {
    margin: 0;
    font-size: 15px;
    font-weight: 700;
    line-height: 1.35;
}

.editor-ai-panel__mark {
    display: grid;
    flex: none;
    width: 32px;
    height: 32px;
    place-items: center;
    border: 1px solid color-mix(in srgb, var(--color-primary) 18%, var(--panel-line));
    border-radius: 10px;
    color: var(--panel-accent);
    background: var(--panel-tint);
}

.editor-ai-panel__mark svg,
.editor-ai-panel__close svg {
    width: 16px;
    height: 16px;
}

.editor-ai-panel__close {
    display: grid;
    flex: none;
    width: 34px;
    height: 34px;
    padding: 0;
    place-items: center;
    border: 0;
    border-radius: 9px;
    color: var(--text-color-secondary);
    background: transparent;
    cursor: pointer;
}

.editor-ai-panel__close:hover {
    color: var(--text-color-primary);
    background: var(--panel-tint);
}

.editor-ai-panel__body {
    display: flex;
    flex: 1;
    min-height: 0;
    flex-direction: column;
    padding: 12px var(--panel-inset) max(12px, env(safe-area-inset-bottom));
    overflow-y: auto;
}

.editor-ai-panel__messages {
    display: flex;
    flex: 1;
    flex-direction: column;
    gap: 14px;
    min-height: 56px;
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 16px 3px;
}

.editor-ai-panel__empty {
    width: min(100%, 390px);
    margin: auto;
    text-align: center;
}

.editor-ai-panel__mark--large {
    width: 54px;
    height: 54px;
    margin: 0 auto 14px;
    border-radius: 17px;
    background: linear-gradient(145deg, var(--bg-color-white), var(--panel-tint) 75%);
}

.editor-ai-panel__mark--large svg {
    width: 24px;
    height: 24px;
}

.editor-ai-panel__empty h3 {
    margin: 0;
    font-size: clamp(16px, 5cqi, 22px);
    font-weight: 700;
    line-height: 1.4;
}

.editor-ai-panel__empty > p {
    margin: 7px 0 16px;
    color: var(--text-color-secondary);
    font-size: 13px;
    line-height: 1.6;
}

.editor-ai-panel__suggestions {
    display: flex;
    flex-wrap: wrap;
    justify-content: center;
    gap: 7px;
}

.editor-ai-panel__suggestion {
    display: flex;
    align-items: center;
    gap: 7px;
    min-height: 35px;
    padding: 5px 9px;
    border: 1px solid var(--panel-line);
    border-radius: 9px;
    color: var(--text-color-regular);
    background: var(--bg-color-white);
    font: inherit;
    font-size: 12px;
    cursor: pointer;
}

.editor-ai-panel__suggestion svg {
    flex: none;
    width: 14px;
    height: 14px;
    color: var(--panel-accent);
}

.editor-ai-panel__suggestion svg:last-child {
    color: var(--text-color-secondary);
}

.editor-ai-panel__suggestion:hover:not(:disabled) {
    border-color: var(--color-primary);
    background: var(--panel-tint);
}

.editor-ai-panel__status,
.editor-ai-panel__pending {
    margin: 0;
    color: var(--text-color-secondary);
    font-size: 12px;
}

.editor-ai-panel__status {
    text-align: center;
}

.editor-ai-panel__message {
    min-width: 0;
}

.editor-ai-panel__message.is-user {
    align-self: flex-end;
    max-width: min(92%, 58ch);
    padding: 11px 13px;
    border-radius: 13px 4px 13px 13px;
    background: var(--panel-tint);
}

.editor-ai-panel__message-meta {
    margin: 0 0 5px;
    color: var(--text-color-secondary);
    font-size: 11px;
    font-weight: 600;
}

.editor-ai-panel__message-text {
    margin: 0;
    color: var(--text-color-primary);
    font-size: 13px;
    line-height: 1.7;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}

.editor-ai-panel__message-preview {
    margin-top: 10px;
    padding: 8px 10px;
    border-inline-start: 2px solid var(--color-primary);
    border-radius: 0 6px 6px 0;
    background: var(--bg-color-white);
    color: var(--text-color-secondary);
    font-size: 12px;
    line-height: 1.6;
    overflow-wrap: anywhere;
}

.editor-ai-panel__message-preview summary {
    color: var(--text-color-regular);
    font-weight: 600;
    cursor: pointer;
}

.editor-ai-panel__message-preview[open] summary {
    margin-bottom: 8px;
}

.editor-ai-panel__message-actions {
    margin-top: 10px;
}

.editor-ai-panel__message-applied,
.editor-ai-panel__message-error {
    margin: 8px 0 0;
    font-size: 12px;
    line-height: 1.5;
}

.editor-ai-panel__message-applied {
    color: var(--text-color-secondary);
}

.editor-ai-panel__message-error {
    color: var(--color-danger);
}

.editor-ai-panel__composer {
    --message-composer-radius: 14px;
    display: flex;
    flex: none;
    flex-direction: column;
    gap: 6px;
}

.editor-ai-panel__scope {
    color: var(--text-color-secondary);
    font-size: 12px;
}

.editor-ai-panel__selection-preview {
    min-width: 0;
    padding: 8px 10px;
    border: 1px solid var(--panel-line);
    border-inline-start: 2px solid var(--color-primary);
    border-radius: 8px;
    background: var(--panel-tint);
    color: var(--text-color-regular);
    font-size: 12px;
}

.editor-ai-panel__selection-heading {
    display: flex;
    align-items: center;
    gap: 6px;
    color: var(--panel-accent);
    font-weight: 600;
}

.editor-ai-panel__selection-heading svg {
    width: 14px;
    height: 14px;
}

.editor-ai-panel__selection-preview p {
    max-height: min(7rem, 19dvh);
    margin: 5px 0 0;
    overflow-y: auto;
    overscroll-behavior: contain;
    overflow-wrap: anywhere;
    white-space: pre-wrap;
    line-height: 1.6;
}

.editor-ai-panel .editor-ai-panel__suggestion:disabled {
    opacity: 0.52;
    cursor: not-allowed;
}

.editor-ai-panel :is(.editor-ai-panel__close, .editor-ai-panel__suggestion):focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: 1px;
}

@media (max-width: 768px) {
    .editor-ai-panel__composer {
        --message-composer-font-size: 16px;
    }
}
</style>
