<template>
    <div class="workspace-layout u-animate-fade-in">
        <Teleport to="#workspace-agent-sessions" defer>
            <SessionSidebar />
        </Teleport>
        <div class="workspace-content">
            <ChatController />
            <aside v-if="planDocument" class="plan-document" aria-label="写作计划">
                <header class="plan-document-header">
                    <h2>写作计划</h2>
                    <span v-if="planDocument.version">v{{ planDocument.version }}</span>
                    <UiButton text size="small" aria-label="关闭计划" @click="store.openPlanDocument = null">关闭</UiButton>
                </header>
                <RichTextViewer :html="planHtml" variant="article" />
            </aside>
        </div>
    </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useAgentModelsStore } from '@/store/agentModels.js';
import { useAgentStudioStore } from '@/store/agentStudio.js';
import SessionSidebar from '@/views/creator/components/agent/SessionSidebar.vue';
import ChatController from '@/views/creator/components/agent/ChatController.vue';
import RichTextViewer from '@/components/common/rich-text/RichTextViewer.vue';
import { buildRichTextHtml } from '@/components/common/rich-text/content-pipeline.js';
import UiButton from '@/components/ui/UiButton.vue';

const route = useRoute();
const store = useAgentStudioStore();
const planDocument = computed(() => store.openPlanDocument?.sessionId === store.sessionId ? store.openPlanDocument : null);
const planHtml = computed(() => buildRichTextHtml(planDocument.value?.markdown || '', 'markdown'));
const modelPreferences = useAgentModelsStore();

// --- Hydrate Logic ---
// Watch Route for session ID changes
watch(
    () => route.params.sessionId,
    async (nextSessionId, previousSessionId) => {
        const parsedId = nextSessionId ? Number(nextSessionId) : null;
        if (!parsedId) {
            store.resetStudioState();
            return;
        }
        // 从编辑器返回时重读同一会话，包含编辑器刚写入的消息。
        if (previousSessionId !== undefined && store.sessionId === parsedId) {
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

.workspace-content {
    display: flex;
    flex: 1;
    min-height: 0;
}

.workspace-content > :first-child { flex: 1; min-width: 0; }
.plan-document {
    width: clamp(18rem, 34%, 34rem);
    flex: none;
    overflow: auto;
    padding: 0 1rem 1rem;
    border-inline-start: 1px solid var(--border-color-base);
    background: var(--bg-color-white);
}
.plan-document-header { display: flex; align-items: center; gap: 0.6rem; padding-block: 0.7rem; }
.plan-document-header h2 { margin: 0; font-size: 1rem; }
.plan-document-header > :last-child { margin-inline-start: auto; }
@media (max-width: 760px) {
    .workspace-content { flex-direction: column; }
    .plan-document { width: 100%; max-height: 42%; border-inline-start: 0; border-block-start: 1px solid var(--border-color-base); }
}
</style>
