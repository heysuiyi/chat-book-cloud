<template>
    <div class="creator-statistics">
        <dl aria-label="已发布文章的累计互动">
            <div v-for="metric in metrics" :key="metric.key">
                <dt>{{ metric.label }}</dt>
                <dd>{{ dashboard.totals[metric.key]?.toLocaleString('zh-CN') ?? '—' }}</dd>
            </div>
        </dl>
        <CreatorDashboard :dashboard="dashboard" />
    </div>
</template>

<script setup>
import CreatorDashboard from './components/CreatorDashboard.vue';

defineProps({ dashboard: { type: Object, required: true } });
const metrics = [
    { key: 'viewCount', label: '累计阅读' },
    { key: 'commentCount', label: '收到评论' },
    { key: 'praiseCount', label: '获得点赞' },
    { key: 'collectCount', label: '被收藏' }
];
</script>

<style scoped>
.creator-statistics {
    --creator-gap: 12px;
    --creator-panel-radius: 14px;
    --creator-row-surface: var(--profile-subtle);
    container-type: inline-size;
    padding-top: 20px;
}
dl {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 10px;
    margin-bottom: 18px;
}
dl div { background: var(--profile-subtle); border-radius: 12px; padding: 14px 16px; }
dt { color: var(--text-color-secondary); font-size: 13px; }
dd { font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.creator-statistics :deep(.panel) { border: 1px solid var(--profile-line); }
@container (max-width: 560px) {
    dl { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
