<template>
    <details v-if="items.length" class="message-activity">
        <summary class="activity-summary">
            {{ heading }}<ChevronRight :size="14" aria-hidden="true" />
        </summary>
        <ol class="activity-items">
            <li v-for="item in items" :key="item.id" class="activity-item">
                <div v-if="(item.kind === 'reasoning' || item.kind === 'thinking') && item.detail" class="reasoning">
                    <div>{{ item.title }}<span v-if="item.status !== 'completed'"> · {{ statuses[item.status] }}</span></div>
                    <p class="activity-detail">{{ item.detail }}</p>
                </div>
                <template v-else>
                    <div class="activity-row">
                        <span aria-hidden="true" :class="['status-icon', item.status]">{{ icons[item.status] || '·' }}</span>
                        <span>{{ item.title }}</span>
                        <span class="activity-status">{{ statuses[item.status] }}</span>
                    </div>
                    <p v-if="item.detail" class="activity-detail tool-detail">{{ item.detail }}</p>
                    <p v-else-if="item.kind === 'thinking' && item.status === 'completed'"
                        class="activity-detail tool-detail">本轮未保存思考内容</p>
                    <button v-if="item.status === 'awaiting_approval' && item.approvalId === actionableApprovalId"
                        type="button" class="approval-link" @click="$emit('open-approval', item.approvalId)">
                        前往确认
                    </button>
                </template>
            </li>
        </ol>
    </details>
</template>

<script setup>
import { computed } from 'vue';
import ChevronRight from '@lucide/vue/dist/esm/icons/chevron-right.mjs';

const props = defineProps({
    activity: { type: Object, required: true },
    streaming: Boolean,
    actionableApprovalId: String
});
defineEmits(['open-approval']);

const statuses = {
    running: '进行中',
    awaiting_approval: '等待确认',
    approved: '已批准',
    completed: '已完成',
    failed: '失败',
    rejected: '已拒绝',
    stopped: '已停止'
};
const icons = { completed: '✓', failed: '!', rejected: '×', stopped: '■' };
const items = computed(() => props.activity.items ?? []);
const heading = computed(() => {
    const pending = items.value.find(item => item.status === 'awaiting_approval');
    if (pending) return `等待确认 · ${pending.title}`;
    const running = items.value.findLast(item => item.status === 'running');
    if (running?.kind === 'thinking') return '正在思考…';
    if (running) return running.kind === 'reasoning' ? '正在生成思考摘要…' : `正在${running.title}…`;
    const approved = items.value.findLast(item => item.status === 'approved');
    if (approved) return `已批准 · ${approved.title}`;
    const issue = items.value.findLast(item => ['failed', 'stopped', 'rejected'].includes(item.status));
    if (issue) return `${issue.title} · ${statuses[issue.status]}`;
    const completed = items.value.findLast(item => (item.approvalId || item.id === 'operation') && item.status === 'completed');
    if (completed) return `${completed.title} · 已完成`;
    if (items.value.length > 0 && items.value.every(item => item.kind === 'thinking' && item.status === 'completed')) {
        return '已完成思考';
    }
    if (props.streaming) return '本轮过程';
    if (Number.isFinite(props.activity.durationMs)) {
        const duration = props.activity.durationMs < 1000 ? '不到 1 秒' : `${Math.round(props.activity.durationMs / 1000)} 秒`;
        return `用时 ${duration}`;
    }
    return '本轮过程';
});
</script>

<style scoped>
.message-activity {
    margin: 0 0 0.9rem;
    color: var(--text-color-secondary);
    font-size: 0.875rem;
    line-height: 1.55;
}

.activity-summary {
    display: flex;
    align-items: center;
    gap: 5px;
    min-height: 26px;
    width: fit-content;
    max-width: 100%;
    overflow-wrap: anywhere;
    cursor: pointer;
    list-style: none;
}
.activity-summary::-webkit-details-marker { display: none; }
.activity-summary:hover { color: var(--text-color-primary); }
.activity-summary svg { flex: none; }
.message-activity[open] .activity-summary svg { transform: rotate(90deg); }

.activity-items {
    display: grid;
    gap: 0.4rem;
    margin: 0.5rem 0 0 0.25rem;
    padding: 0 0 0 0.75rem;
    border-inline-start: 1px solid var(--border-color-base);
    list-style: none;
}

.activity-row {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: 0.2rem 0.45rem;
}

.status-icon { min-width: 0.9rem; text-align: center; }
.activity-status { font-size: 0.8rem; }
.activity-detail {
    margin: 0.15rem 0 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}

.tool-detail, .approval-link { margin-inline-start: 1.35rem; }
.approval-link {
    padding: 0;
    border: 0;
    background: transparent;
    color: var(--color-primary);
    cursor: pointer;
    font: inherit;
    text-decoration: underline;
}
</style>
