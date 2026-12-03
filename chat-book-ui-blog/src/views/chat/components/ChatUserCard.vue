<template>
    <button class="conversation-link" type="button" :aria-pressed="active">
        <UiAvatar class="conversation-avatar" :size="40" :src="friend.photo">{{ friend.username?.slice(0, 1) }}</UiAvatar>
        <span class="conversation-copy">
            <span class="conversation-name">{{ friend.username }}</span>
            <span class="conversation-preview">{{ friend.lastChat || '暂无消息' }}</span>
        </span>
        <span v-if="lastTime || friend.unreadCount" class="conversation-meta">
            <time v-if="lastTime" class="conversation-time" :datetime="sentDate.toISOString()">{{ lastTime }}</time>
            <span v-if="friend.unreadCount" class="conversation-unread" :aria-label="friend.unreadCount + ' 条未读消息'">
                {{ friend.unreadCount > 99 ? '99+' : friend.unreadCount }}
            </span>
        </span>
    </button>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import { computed } from 'vue';
import { formatConversationTime, parseMessageTime } from '../Chat/_utils/messageTime.js';

const props = defineProps({
    friend: { type: Object, required: true },
    active: { type: Boolean, default: false }
});

const sentDate = computed(() => parseMessageTime(props.friend.lastTime));
const lastTime = computed(() => sentDate.value ? formatConversationTime(sentDate.value) : '');
</script>

<style scoped>
.conversation-link {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    align-items: center;
    gap: 9px;
    width: 100%;
    min-height: 62px;
    padding: 8px;
    border: 1px solid transparent;
    border-radius: 11px;
    background: transparent;
    color: var(--text-color-primary);
    font: inherit;
    text-align: left;
    cursor: pointer;
}
.conversation-link:hover { background: var(--workspace-hover); }
.conversation-link[aria-pressed='true'] {
    border-color: color-mix(in srgb, var(--color-primary) 22%, transparent);
    background: var(--workspace-selection);
}
.conversation-link:focus-visible { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.conversation-avatar {
    background: color-mix(in srgb, var(--color-primary) 13%, var(--bg-color-white));
    color: var(--color-primary-active);
    font-weight: 700;
}
.conversation-copy { display: grid; min-width: 0; gap: 4px; }
.conversation-name, .conversation-preview { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.conversation-name { font-size: 14px; font-weight: 650; }
.conversation-preview, .conversation-time { font-size: 12px; color: var(--text-color-secondary); }
.conversation-meta { display: grid; justify-items: end; align-self: start; gap: 4px; }
.conversation-time { font-size: 11px; font-variant-numeric: tabular-nums; white-space: nowrap; }
.conversation-unread {
    min-width: 18px;
    padding: 1px 4px;
    border-radius: 9px;
    background: var(--color-primary-active);
    color: #fff;
    font-size: 11px;
    text-align: center;
}
</style>
