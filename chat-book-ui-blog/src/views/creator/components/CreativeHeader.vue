<template>
    <header class="workspace-toolbar">
        <span class="workspace-toolbar-title">{{ route.name === 'AgentStudio' ? 'AI 创作' : route.name === 'EditModerationRevision' ? '文章修订' : '文章编辑' }}</span>
        <div class="workspace-toolbar-actions"><slot name="actions" /></div>
    </header>
</template>

<script setup>
import { useRoute } from 'vue-router';

const route = useRoute();
</script>

<style scoped>
.workspace-toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-shrink: 0;
    gap: 12px;
    min-height: 56px;
    padding: 10px clamp(12px, 2.5vw, 28px);
    background: var(--bg-color-white);
}

.workspace-toolbar-title {
    color: var(--text-color-primary);
    font-size: 14px;
    font-weight: 650;
}

.workspace-toolbar-actions {
    min-width: 0;
    display: flex;
    align-items: center;
}
</style>
