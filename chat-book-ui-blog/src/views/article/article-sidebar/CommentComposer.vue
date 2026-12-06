<template>
    <form ref="form" class="discussion-composer" :class="{ 'is-reply': reply }" @submit.prevent="submit">
        <div class="composer-heading">
            <label :for="inputId">{{ label }}</label>
            <button v-if="reply" type="button" class="ui-link" :disabled="busy" @click="$emit('cancel')">取消</button>
        </div>
        <UiInput :id="inputId" v-model="content" type="textarea" :rows="reply ? 2 : 3"
            :placeholder="reply ? '写下你的回复' : '分享你的看法，或提出一个问题'"
            :disabled="busy" :aria-describedby="error ? `${inputId}-error ${inputId}-hint` : `${inputId}-hint`"
            @keydown="handleKeydown" />
        <p v-if="error" :id="`${inputId}-error`" class="composer-error" role="alert">{{ error }}</p>
        <div class="composer-actions">
            <small :id="`${inputId}-hint`">Enter 发送 · Shift+Enter 换行</small>
            <UiButton type="primary" native-type="submit" :loading="busy" :disabled="locked || !content.trim()">
                {{ reply ? '发送回复' : '发布评论' }}
            </UiButton>
        </div>
    </form>
</template>

<script setup>
import { onMounted, ref, useId } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';

const props = defineProps({ label: String, reply: Boolean, busy: Boolean, locked: Boolean, error: String });
const content = defineModel({ type: String, required: true });
const emit = defineEmits(['submit', 'cancel']);
const form = ref(null);
const inputId = useId();

onMounted(() => { if (props.reply) form.value?.querySelector('textarea')?.focus(); });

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
.composer-heading, .composer-actions { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); flex-wrap: wrap; }
.composer-heading label { font-size: var(--font-size-base); font-weight: 650; overflow-wrap: anywhere; }
.composer-actions small { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.composer-actions :deep(.ui-button) { margin-inline-start: auto; }
.composer-error { color: var(--text-color-primary); background: color-mix(in srgb, var(--color-danger) 12%, var(--bg-color-white)); padding: var(--space-2); border-radius: var(--border-radius-base); overflow-wrap: anywhere; }
.discussion-composer :deep(textarea) { min-height: 5.25rem; resize: vertical; }
.is-reply :deep(textarea) { min-height: 3.75rem; }
</style>
