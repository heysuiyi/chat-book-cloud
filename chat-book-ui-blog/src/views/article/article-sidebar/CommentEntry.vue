<template>
    <article class="discussion-entry">
        <UiAvatar :size="compact ? 24 : 32" :src="comment.headerImg || undefined" aria-hidden="true">
            {{ comment.username?.slice(0, 1) || '读' }}
        </UiAvatar>
        <div class="entry-copy">
            <header>
                <strong :class="{ 'ai-name': comment.ai }">{{ comment.username || '读者' }}</strong>
            </header>
            <p v-if="compact && comment.replyToUser" class="reply-to">回复 {{ comment.replyToUser }}</p>
            <p class="entry-text"><span v-if="comment.aiStatus" class="mention-text">@AI </span>{{ comment.content }}</p>
            <ol v-if="comment.citations?.length" class="entry-sources" aria-label="文章出处">
                <li v-for="source in comment.citations" :key="source.paragraph">
                    <button class="ui-link" type="button" @click="$emit('citation', source)">原文第 {{ source.paragraph }} 段</button>
                    <q>{{ source.quote }}</q>
                </li>
            </ol>
            <p v-if="status" class="ai-status" role="status">{{ status }}</p>
            <footer class="entry-actions">
                <time v-if="date" :datetime="date.toISOString()">{{ fullDate }}</time>
                <slot />
                <button v-if="comment.aiRetryable" type="button" class="ui-link" :disabled="retrying !== null"
                    @click="$emit('retry', comment.id)">{{ retrying === comment.id ? '正在重试…' : '重试 AI 回答' }}</button>
            </footer>
            <p v-if="retryError?.id === comment.id" class="ai-status" role="alert">{{ retryError.text }}</p>
        </div>
    </article>
</template>

<script setup>
import { computed } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';

const props = defineProps({
    comment: { type: Object, required: true }, compact: Boolean,
    retrying: { type: Number, default: null }, retryError: Object
});
defineEmits(['citation', 'retry']);
const statuses = {
    PENDING: 'AI 正在排队',
    RUNNING: 'AI 正在查找出处',
    FAILED: 'AI 回答失败',
    CANCELLED: 'AI 回答已取消'
};
const status = computed(() => statuses[props.comment.aiStatus]);
const dateFormatter = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' });
const date = computed(() => {
    if (!props.comment.createTime) return null;
    const value = new Date(String(props.comment.createTime).replace(' ', 'T'));
    return Number.isNaN(value.getTime()) ? null : value;
});
const fullDate = computed(() => date.value ? dateFormatter.format(date.value) : '');
</script>

<style scoped>
.discussion-entry { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: var(--space-2); }
.entry-copy { min-width: 0; overflow-wrap: anywhere; }
.entry-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 3px var(--space-3); }
header strong, .entry-text { font-size: var(--font-size-base); }
time, .reply-to { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.entry-text { margin-block: var(--space-1); white-space: pre-wrap; line-height: 1.6; }
.ai-name, .mention-text { color: var(--color-primary-active); }
.mention-text { font-weight: 650; }
.ai-status, .entry-sources { color: var(--text-color-secondary); font-size: var(--font-size-small); }
.entry-sources {
    display: grid;
    gap: var(--space-2);
    margin-block: var(--space-2);
    padding: var(--space-2) var(--space-3);
    border-inline-start: 2px solid var(--color-primary);
    background: color-mix(in srgb, var(--color-primary) 6%, var(--bg-color-white));
    border-radius: 0 var(--border-radius-base) var(--border-radius-base) 0;
    list-style: none;
}
.entry-sources q { display: block; white-space: pre-wrap; }
.entry-actions :deep(button) { min-height: var(--control-height-small); font-size: var(--font-size-small); }
</style>
