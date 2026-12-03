<template>
    <div class="workspace-layout u-animate-fade-in">
        <Teleport to="#workspace-agent-sessions" defer>
            <SessionSidebar />
        </Teleport>
        <ChatController>
            <template #header-actions>
                <UiButton class="new-session-action" plain aria-label="新建对话" @click="store.openFreshSession">
                    <UiIcon aria-hidden="true"><Plus /></UiIcon>
                    <span class="new-session-label">新建对话</span>
                </UiButton>
            </template>
        </ChatController>
    </div>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { onBeforeUnmount, onMounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import SessionSidebar from '@/views/creator/components/agent/SessionSidebar.vue';
import ChatController from '@/views/creator/components/agent/ChatController.vue';
import { Plus } from '@/components/ui/icons.js';

const route = useRoute();
const store = useAgentStudioStore();

// --- Hydrate Logic ---
// Watch Route for session ID changes
watch(
    () => route.params.sessionId,
    async (nextSessionId) => {
        const parsedId = nextSessionId ? Number(nextSessionId) : null;
        if (!parsedId) {
            store.resetStudioState();
            return;
        }
        if (store.sessionId === parsedId) {
            return;
        }
        await store.hydrateSession(parsedId);
    },
    { immediate: true }
);

onMounted(() => {
    store.refreshSessionHistory();
    store.connectWebSocket();
});

onBeforeUnmount(() => {
    store.disconnectWebSocket();
});
</script>

<style scoped>
.workspace-layout {
    width: 100%;
    height: var(--workspace-viewport-height, 100dvh);
    max-height: var(--workspace-viewport-height, 100dvh);
    display: flex;
    flex-direction: column;
    overflow: hidden;
    background: var(--bg-color-white);
}

.new-session-action {
    gap: 6px;
    margin: 0;
    border-radius: 8px;
}

@media (max-width: 480px) {
    .new-session-action {
        width: 36px;
        padding: 0;
    }

    .new-session-label {
        display: none;
    }
}
</style>
