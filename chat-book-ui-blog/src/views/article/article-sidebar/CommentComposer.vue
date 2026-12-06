<template>
    <form ref="form" class="discussion-composer" @submit.prevent="submit">
        <div v-if="reply" class="composer-heading">
            <label :for="inputId">{{ label }}</label>
            <button type="button" class="ui-link" :disabled="busy" @click="$emit('cancel')">取消回复</button>
        </div>
        <div class="composer-row">
            <UiInput :id="inputId" v-model="content" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }"
                :aria-label="reply ? undefined : label" :placeholder="reply ? '写下你的回复' : '说说你的看法…'"
                :readonly="busy" enterkeyhint="send" :aria-describedby="error ? `${inputId}-error ${inputId}-hint` : `${inputId}-hint`"
                @keydown="handleKeydown" />
            <UiButton type="primary" native-type="submit" :loading="busy" :disabled="locked || !content.trim()"
                :aria-label="reply ? '发送回复' : '发布评论'">发送</UiButton>
        </div>
        <p v-if="error" :id="`${inputId}-error`" class="composer-error" role="alert">{{ error }}</p>
        <small :id="`${inputId}-hint`" class="composer-hint">Enter 发送 · Shift+Enter 换行</small>
    </form>
</template>

<script setup>
import { ref, useId } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';

const props = defineProps({ label: String, reply: Boolean, busy: Boolean, locked: Boolean, error: String });
const content = defineModel({ type: String, required: true });
const emit = defineEmits(['submit', 'cancel']);
const form = ref(null);
const inputId = useId();

defineExpose({ focus: () => form.value?.querySelector('textarea')?.focus({ preventScroll: true }) });

function submit() {
    if (!props.locked && content.value.trim()) emit('submit');
}

function handleKeydown(event) {
    if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return;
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
.composer-hint { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
@media (hover: hover) and (pointer: fine) {
    .discussion-composer:focus-within .composer-hint { position: static; width: auto; height: auto; clip-path: none; color: var(--text-color-secondary); font-size: var(--font-size-small); }
}
.composer-error { color: var(--text-color-primary); background: color-mix(in srgb, var(--color-danger) 12%, var(--bg-color-white)); padding: var(--space-2); border-radius: var(--border-radius-base); overflow-wrap: anywhere; }
.discussion-composer :deep(textarea) { border-radius: var(--border-radius-large); padding: 10px 12px; }
</style>
