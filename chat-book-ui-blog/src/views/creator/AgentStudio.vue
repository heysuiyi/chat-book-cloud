<template>
    <div class="workspace-layout u-animate-fade-in">
        <Teleport to="#workspace-agent-sessions" defer>
            <SessionSidebar />
        </Teleport>
        <WritingPlanPanel />
        <DraftRevisionPanel :key="store.sessionId" />
        <ChatController />
    </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useAgentModelsStore } from '@/store/agentModels.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import SessionSidebar from '@/views/creator/components/agent/SessionSidebar.vue';
import DraftRevisionPanel from '@/views/creator/components/agent/DraftRevisionPanel.vue';
import WritingPlanPanel from '@/views/creator/components/agent/WritingPlanPanel.vue';
import ChatController from '@/views/creator/components/agent/ChatController.vue';

const route = useRoute();
const store = useAgentStudioStore();
const modelPreferences = useAgentModelsStore();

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
    modelPreferences.ensureProviders().then(() => {
        const providerId = modelPreferences.selection?.providerId || modelPreferences.defaultProviderId;
        if (providerId) modelPreferences.loadCatalog(providerId);
    });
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
</style>
