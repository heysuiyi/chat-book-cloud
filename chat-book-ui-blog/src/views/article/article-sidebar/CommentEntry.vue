<template>
    <article class="discussion-entry">
        <UiAvatar :size="compact ? 24 : 32" :src="comment.headerImg || undefined" aria-hidden="true">
            {{ comment.username?.slice(0, 1) || '读' }}
        </UiAvatar>
        <div class="entry-copy">
            <header>
                <strong>{{ comment.username || '读者' }}</strong>
            </header>
            <p v-if="compact && comment.replyToUser" class="reply-to">回复 {{ comment.replyToUser }}</p>
            <p class="entry-text">{{ comment.content }}</p>
            <footer class="entry-actions">
                <time v-if="date" :datetime="date.toISOString()">{{ fullDate }}</time>
                <slot />
            </footer>
        </div>
    </article>
</template>

<script setup>
import { computed } from 'vue';
import UiAvatar from '@/components/ui/UiAvatar.vue';

const props = defineProps({ comment: { type: Object, required: true }, compact: Boolean });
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
.entry-actions :deep(button) { min-height: var(--control-height-small); font-size: var(--font-size-small); }
</style>
