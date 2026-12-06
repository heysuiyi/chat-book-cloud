<template>
    <div class="management-status">
        <strong>{{ article.moderationId ? '治理下架' : statusLabel }}</strong>
        <span v-if="article.moderationId && article.status === 3">作者也已撤回</span>
        <time v-if="article.moderatedAt" :datetime="article.moderatedAt.replace(' ', 'T')">{{ article.moderatedAt }}</time>
        <p v-if="article.moderationReason">{{ article.moderationReason }}</p>
        <RouterLink v-if="article.moderationId" :to="{ name: 'Message' }">查看处置通知</RouterLink>
    </div>
</template>

<script setup>
import { computed } from 'vue';

const props = defineProps({ article: { type: Object, required: true } });
const statusLabel = computed(() => ({ 1: '待审核', 2: '已发布', 3: '作者已撤回' })[props.article.status]);
</script>

<style scoped>
.management-status { min-width: 0; overflow-wrap: anywhere; }
.management-status strong, .management-status span { display: inline-block; margin-right: 8px; }
.management-status p { margin: 4px 0; white-space: pre-wrap; }
.management-status a { color: var(--color-primary); }
</style>
