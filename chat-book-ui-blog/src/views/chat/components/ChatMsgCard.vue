<template>
    <div class="thread-message" :class="{ 'thread-message--self': message.sender === 'self', 'thread-message--grouped': grouped }">
        <AccountAvatar v-if="!grouped && message.sender === 'self'" class="message-avatar" :size="32"
            :profile="accountProfile" :fallback-src="message.avatar" aria-hidden="true" />
        <UiAvatar v-else-if="!grouped" class="message-avatar" :size="32" :src="message.avatar" aria-hidden="true">
            {{ message.name?.slice(0, 1) }}
        </UiAvatar>
        <div class="message-content">
            <span class="visually-hidden">{{ message.sender === 'self' ? '我' : message.name }}</span>
            <p class="thread-bubble">{{ message.content }}</p>
            <time v-if="clock" class="message-time">{{ clock }}</time>
        </div>
    </div>
</template>

<script setup>
import UiAvatar from '@/components/ui/UiAvatar.vue';
import AccountAvatar from '@/components/common/AccountAvatar.vue';
defineProps({
    message: { type: Object, required: true },
    accountProfile: Object,
    grouped: Boolean,
    clock: { type: String, default: '' }
});
</script>

<style scoped>
.thread-message { display: flex; align-items: flex-start; gap: 9px; margin-top: 18px; }
.thread-message--self { flex-direction: row-reverse; }
.thread-message--grouped { margin-top: 5px; padding-left: 41px; }
.thread-message--grouped.thread-message--self { padding: 0 41px 0 0; }
.thread-message:not(.thread-message--self) .message-avatar {
    background: var(--chat-tint);
    color: var(--chat-accent);
    font-size: 13px;
    font-weight: 700;
}
.message-content { display: flex; flex-direction: column; align-items: flex-start; min-width: 0; max-width: min(78%, 650px); }
.thread-message--self .message-content { align-items: flex-end; }
.thread-bubble {
    max-width: 100%;
    margin: 0;
    padding: 9px 13px;
    border: 1px solid var(--chat-border);
    border-radius: 5px 14px 14px;
    background: var(--chat-paper);
    color: var(--text-color-primary);
    font-size: 14px;
    line-height: 1.6;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}
.thread-message--self .thread-bubble {
    border-color: color-mix(in srgb, var(--color-primary) 14%, transparent);
    border-radius: 14px 5px 14px 14px;
    background: var(--chat-tint);
}
.thread-message--grouped .thread-bubble { border-radius: 14px; }
.message-time { margin: 4px 2px 0; color: var(--text-color-secondary); font-size: 11px; font-variant-numeric: tabular-nums; }
.visually-hidden { position: absolute; width: 1px; height: 1px; padding: 0; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
</style>
