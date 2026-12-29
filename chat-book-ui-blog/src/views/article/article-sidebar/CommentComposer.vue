<template>
    <form ref="form" class="discussion-composer" @submit.prevent="submit">
        <div v-if="reply" class="composer-heading">
            <label :for="inputId">{{ label }}</label>
            <button type="button" class="ui-link" :disabled="busy" @click="$emit('cancel')">取消回复</button>
        </div>
        <div class="composer-row">
            <div ref="field" class="composer-field" @focusout="handleBlur" @keydown.esc="dismissSuggestion">
                <button v-if="mention" type="button" class="mention-text" :disabled="locked"
                    aria-label="移除 @AI 提及" title="移除 @AI 提及" @click="removeMention">
                    @AI<X aria-hidden="true" :size="13" />
                </button>
                <UiInput :id="inputId" v-model="content" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }"
                    :maxlength="mention ? questionLimit : undefined"
                    :aria-label="reply ? undefined : label" :placeholder="placeholder"
                    :readonly="busy" enterkeyhint="send" :aria-describedby="description"
                    :aria-controls="suggestion ? suggestionId : undefined"
                    @input="updateSuggestion" @select="updateSuggestion" @click="updateSuggestion"
                    @keyup="handleCaretMove" @compositionstart="startComposition" @compositionend="finishComposition"
                    @keydown="handleKeydown" />
                <button v-if="suggestion && !locked" :id="suggestionId" ref="option" type="button"
                    class="mention-suggestion" @mousedown.prevent @click="selectMention">
                    <span><span class="mention-text">@AI</span> 阅读助手</span>
                    <small>{{ publicNotice }}</small>
                </button>
            </div>
            <UiButton type="primary" native-type="submit" :loading="busy" :disabled="locked || !canSend"
                :aria-label="reply ? '发送回复' : '发布评论'">发送</UiButton>
        </div>
        <small :id="assistId" class="composer-assist" role="status">
            <template v-if="mention">{{ publicNotice }} · 最多 {{ questionLimit }} 字</template>
            <template v-else>输入 @ 可选择 AI 阅读助手</template>
        </small>
        <p v-if="error" :id="`${inputId}-error`" class="composer-error" role="alert">{{ error }}</p>
    </form>
</template>

<script setup>
import { computed, nextTick, ref, useId } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { X } from '@/components/ui/icons.js';

const props = defineProps({ label: String, reply: Boolean, busy: Boolean, locked: Boolean, error: String });
const content = defineModel({ type: String, required: true });
const mention = defineModel('mention', { type: Boolean, default: false });
const emit = defineEmits(['submit', 'cancel']);
const form = ref(null);
const field = ref(null);
const option = ref(null);
const suggestion = ref(null);
let composing = false;
const inputId = useId();
const suggestionId = `${inputId}-mention`;
const assistId = `${inputId}-assist`;
const questionLimit = 2000;
const publicNotice = '提问和 AI 回答将在评论区公开';
const placeholder = computed(() => {
    if (mention.value) return '写下你的问题…';
    return props.reply ? '写下你的回复…' : '说说你的看法…';
});
const canSend = computed(() => Boolean(content.value.trim()) && (!mention.value || content.value.trim().length <= questionLimit));
const description = computed(() => props.error ? `${inputId}-error ${assistId}` : assistId);

function focus() {
    form.value?.querySelector('textarea')?.focus({ preventScroll: true });
}

defineExpose({ focus });

function updateSuggestion() {
    const input = field.value?.querySelector('textarea');
    suggestion.value = null;
    if (!input || composing || mention.value || props.locked || input.selectionStart !== input.selectionEnd) return;
    const end = input.selectionEnd;
    const before = input.value.slice(0, end);
    const line = before.slice(before.lastIndexOf('\n') + 1);
    const match = line.match(/(?:^|[^a-z\d_@＠])([@＠](?:ai?)?)$/i);
    const inFence = (before.match(/^\s*```/gm)?.length ?? 0) % 2 === 1;
    if (!match || inFence || /^\s*>/.test(line) || (line.match(/`/g)?.length ?? 0) % 2 === 1
        || /^[a-z\d_]/i.test(input.value.slice(end))) return;
    suggestion.value = { start: end - match[1].length, end };
}

function startComposition() {
    composing = true;
    suggestion.value = null;
}

function finishComposition() {
    composing = false;
    updateSuggestion();
}

function handleCaretMove(event) {
    if (['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) updateSuggestion();
}

function selectMention() {
    if (!suggestion.value || props.locked) return;
    const { start, end } = suggestion.value;
    content.value = content.value.slice(0, start) + content.value.slice(end);
    mention.value = true;
    suggestion.value = null;
    void nextTick(() => {
        focus();
        field.value?.querySelector('textarea')?.setSelectionRange(start, start);
    });
}

function removeMention() {
    mention.value = false;
    focus();
}

function handleBlur(event) {
    if (!field.value?.contains(event.relatedTarget)) suggestion.value = null;
}

function dismissSuggestion(event) {
    if (!suggestion.value) return;
    event.preventDefault();
    event.stopPropagation();
    suggestion.value = null;
    focus();
}

function submit() {
    if (props.locked || !canSend.value) return;
    suggestion.value = null;
    emit('submit');
}

function handleKeydown(event) {
    if (event.isComposing || event.keyCode === 229) return;
    if (suggestion.value && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
        event.preventDefault();
        option.value?.focus();
        return;
    }
    if (event.key === 'Backspace' && mention.value && !props.locked && event.target.selectionEnd === 0) {
        event.preventDefault();
        removeMention();
        return;
    }
    if (event.key !== 'Enter' || event.shiftKey) return;
    event.preventDefault();
    submit();
}
</script>

<style scoped>
.discussion-composer { display: grid; min-width: 0; gap: var(--space-2); }
.composer-heading { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); flex-wrap: wrap; }
.composer-heading label { font-size: var(--font-size-small); font-weight: 650; overflow-wrap: anywhere; }
.composer-heading button { min-block-size: var(--control-height-small); }
.composer-row { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: end; gap: var(--space-2); }
.composer-row :deep(.ui-button) { min-block-size: var(--control-height-large); }
.composer-assist { color: var(--text-color-secondary); font-size: 12px; line-height: 1.6; }
.composer-field { position: relative; display: flex; min-width: 0; align-items: flex-start; border: 1px solid var(--border-color-light); border-radius: var(--border-radius-large); background: var(--bg-color-white); }
.composer-field:focus-within { border-color: var(--color-primary); }
.composer-field :deep(.ui-textarea) { flex: 1; min-width: 0; }
.mention-text { padding: 0; border: 0; background: none; color: var(--color-primary-active); font: inherit; font-weight: 650; }
.composer-field > .mention-text {
    display: inline-flex;
    align-items: center;
    gap: 3px;
    flex: none;
    margin: 6px 0 6px 6px;
    padding: 0 7px;
    min-height: 28px;
    font-size: 13px;
    border-radius: 7px;
    background: color-mix(in srgb, var(--color-primary) 10%, var(--bg-color-white));
    cursor: pointer;
}
.mention-suggestion { position: absolute; z-index: 2; inset: auto 0 calc(100% + var(--space-1)); display: grid; gap: var(--space-1); padding: var(--space-2) var(--space-3); border: 1px solid var(--border-color-light); border-radius: var(--border-radius-base); background: var(--bg-color-white); color: var(--text-color-primary); text-align: start; font: inherit; cursor: pointer; }
.mention-suggestion small { color: var(--text-color-secondary); }
.mention-suggestion { box-shadow: var(--box-shadow-base); }
.mention-suggestion:hover, .mention-suggestion:focus-visible, .composer-field > .mention-text:hover {
    background: color-mix(in srgb, var(--color-primary) 14%, var(--bg-color-white));
}
.mention-suggestion:focus-visible, button.mention-text:focus-visible { outline: var(--focus-ring-width) solid var(--color-primary); outline-offset: 2px; }
.composer-error { color: var(--text-color-primary); background: color-mix(in srgb, var(--color-danger) 12%, var(--bg-color-white)); padding: var(--space-2); border-radius: var(--border-radius-base); overflow-wrap: anywhere; }
.composer-field :deep(.ui-textarea__inner) { border: 0; box-shadow: none; outline: none; background: transparent; border-radius: var(--border-radius-large); padding: 10px 12px; }
.composer-field > .mention-text + :deep(.ui-textarea .ui-textarea__inner) { padding-inline-start: var(--space-1); }
</style>
