<template>
    <button class="conversation-link" type="button" :aria-pressed="active">
        <el-avatar :size="36" :src="friend.photo">{{ friend.username?.slice(0, 1) }}</el-avatar>
        <span class="conversation-copy">
            <span class="conversation-name">{{ friend.username }}</span>
            <span class="conversation-preview">{{ friend.lastChat || friend.profile || '暂无消息' }}</span>
        </span>
        <span v-if="lastTime" class="conversation-time">{{ lastTime }}</span>
    </button>
</template>

<script setup>
import { computed } from 'vue';

const props = defineProps({
    friend: { type: Object, required: true },
    active: { type: Boolean, default: false }
});

const timeFormat = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false });
const lastTime = computed(() => {
    const value = props.friend.lastTime;
    if (value instanceof Date) return timeFormat.format(value);
    return typeof value === 'string' ? value.slice(11, 16) : '';
});
</script>

<style scoped>
.conversation-link {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    gap: 8px;
    width: 100%;
    padding: 9px;
    border: 0;
    border-radius: 10px;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    text-align: left;
}
.conversation-link:hover { background: var(--workspace-hover); }
.conversation-link[aria-pressed='true'] { background: var(--workspace-selection); }
.conversation-link:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.conversation-copy { display: grid; min-width: 0; gap: 2px; }
.conversation-name, .conversation-preview { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.conversation-name { font-size: 14px; font-weight: 650; }
.conversation-preview, .conversation-time { font-size: 12px; color: var(--text-color-secondary); }
.conversation-time { align-self: start; padding-top: 2px; }
</style>
