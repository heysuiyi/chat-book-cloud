<template>
    <div class="thread-message" :class="{ 'thread-message--self': message.sender === 'self' }">
        <el-avatar :size="28" :src="message.avatar">{{ message.sender === 'self' ? '我' : message.name?.slice(0, 1) }}</el-avatar>
        <p class="thread-bubble">{{ message.content }}</p>
    </div>
</template>

<script setup>
defineProps({ message: { type: Object, required: true } });
</script>

<style scoped>
.thread-message { display: flex; align-items: flex-start; gap: 8px; margin-bottom: 14px; }
.thread-message--self { flex-direction: row-reverse; }
.thread-message .el-avatar { flex-shrink: 0; }
.thread-bubble {
    max-width: min(78%, 620px);
    padding: 8px 12px;
    border-radius: 4px 12px 12px;
    background: var(--workspace-content-surface);
    color: var(--text-color-primary);
    font-size: 14px;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}
.thread-message--self .thread-bubble { background: var(--chat-tint); border-radius: 12px 4px 12px 12px; }
</style>
