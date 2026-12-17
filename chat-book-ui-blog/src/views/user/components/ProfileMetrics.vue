<template>
    <dl class="profile-metrics" :aria-label="interactive ? '个人数据' : '作者数据'">
        <div v-for="metric in metrics" :key="metric.key" :class="{ 'is-interactive': interactive && metric.list }">
            <dt>{{ metric.label }}</dt>
            <dd :title="statistics[metric.key]?.toLocaleString('zh-CN')">
                <button v-if="interactive && metric.list" type="button" aria-haspopup="dialog"
                    :aria-label="`${metric.label} ${statistics[metric.key] ?? '暂无数据'}`"
                    @click="$emit('show-list', metric.list)">{{ formatCount(statistics[metric.key]) }}</button>
                <template v-else>{{ formatCount(statistics[metric.key]) }}</template>
            </dd>
        </div>
    </dl>
</template>

<script setup>
defineProps({ statistics: { type: Object, required: true }, interactive: Boolean });
defineEmits(['show-list']);
const metrics = [
    { key: 'followCount', label: '关注', list: 'following' },
    { key: 'fansCount', label: '粉丝', list: 'fans' },
    { key: 'articleCount', label: '已发布' },
    { key: 'praiseCount', label: '获赞' },
    { key: 'viewCount', label: '阅读' }
];
const compactNumber = new Intl.NumberFormat('zh-CN', { notation: 'compact', maximumFractionDigits: 1 });
const formatCount = value => value == null ? '—' : compactNumber.format(value);
</script>
