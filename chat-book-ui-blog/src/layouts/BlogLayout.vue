<template>
    <div class="app-layout" :class="{ 'agent-layout': route.name === 'AgentStudio', 'full-workspace': fullWorkspace }">
        <a class="workspace-skip" href="#workspace-main" @click.prevent="mainContent?.focus()">跳到主要内容</a>
        <WorkspaceNavigation v-show="!fullWorkspace" ref="navigation" :canvas-visible="canvasVisible" />
        <div class="workspace-content">
            <main id="workspace-main" ref="mainContent" class="workspace-view" tabindex="-1">
                <RouterView v-slot="{ Component }">
                    <component :is="Component" class="route-view" />
                </RouterView>
            </main>
            <SiteFooter v-if="route.meta.showFooter !== false" class="layout-footer" />
        </div>
    </div>
</template>

<script setup>
import { computed, provide, ref, shallowRef, watch } from 'vue';
import { useRoute } from 'vue-router';
import SiteFooter from '@/components/common/SiteFooter.vue';
import WorkspaceNavigation from './WorkspaceNavigation.vue';

const route = useRoute();
const navigation = ref(null);
const mainContent = ref(null);
const fullWorkspace = ref(false);
const canvasVisible = ref(false);
const studioReturn = shallowRef(null);
provide('studioReturn', studioReturn);
watch(() => route.meta.section, section => {
    if (section !== 'agent') studioReturn.value = null;
});
provide('agentCanvasVisible', canvasVisible);
provide('fullWorkspace', fullWorkspace);
provide('workspaceMobilePanel', {
    open: () => navigation.value?.openMobilePanel(),
    close: () => navigation.value?.closeMobilePanel()
});
provide('refreshChatUnread', () => navigation.value?.refreshChatUnread());
provide('workspaceAccountProfile', computed(() => navigation.value?.profile));
provide('updateWorkspaceAccountProfile', profile => {
    if (navigation.value) navigation.value.profile = profile;
});
</script>

<style scoped>
.app-layout {
    --workspace-rail-width: 56px;
    --workspace-panel-width: 256px;
    --workspace-bottom-inset: 0px;
    --workspace-viewport-height: calc(100dvh - var(--workspace-bottom-inset));
    --workspace-rail-surface: color-mix(in srgb, var(--text-color-primary) 7%, var(--bg-color-base));
    --workspace-panel-surface: color-mix(in srgb, var(--text-color-primary) 3%, var(--bg-color-base));
    --workspace-content-surface: color-mix(in srgb, var(--bg-color-white) 30%, var(--bg-color-base));
    --workspace-selection: color-mix(in srgb, var(--color-primary) 12%, var(--bg-color-base));
    --workspace-hover: color-mix(in srgb, var(--text-color-primary) 7%, var(--workspace-panel-surface));
    display: flex;
    min-height: 100dvh;
    background: var(--workspace-panel-surface);
}

.agent-layout {
    --workspace-panel-width: clamp(200px, 18vw, 252px);
    --workspace-panel-surface: color-mix(in srgb, var(--text-color-primary) 2%, var(--bg-color-white));
    --workspace-rail-surface: var(--workspace-panel-surface);
    --workspace-selection: color-mix(in srgb, var(--color-primary) 10%, var(--bg-color-white));
    --workspace-hover: color-mix(in srgb, var(--text-color-primary) 4%, var(--workspace-panel-surface));
}

@media (min-width: 821px) {
    .agent-layout .workspace-content { border-inline-start: 1px solid var(--border-color-light); }
    .workspace-content {
        border-top-left-radius: 8px;
        border-bottom-left-radius: 8px;
        overflow: clip;
    }
}

.workspace-content, .workspace-view {
    flex: 1;
    display: flex;
    min-width: 0;
    flex-direction: column;
}

.workspace-content {
    background: var(--workspace-content-surface);
}

.route-view {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
}

.layout-footer {
    flex-shrink: 0;
}

.layout-footer :deep(.site-footer__inner) { border-top: 0; padding-top: 0; }

@media (max-width: 820px) {
    .app-layout {
        --workspace-dock-height: 58px;
        --workspace-dock-bottom: max(64px, calc(env(safe-area-inset-bottom) + 14px));
        --workspace-bottom-inset: calc(var(--workspace-dock-height) + var(--workspace-dock-bottom) + 8px);
        padding-bottom: var(--workspace-bottom-inset);
    }

    @supports (height: 100svh) {
        .app-layout {
            /* Reserve space for browser controls that do not resize the viewport. */
            --workspace-dock-bottom: max(
                calc(env(safe-area-inset-bottom) + 14px),
                calc(64px - (100lvh - 100svh))
            );
        }
    }
}

@media (max-width: 820px) and (display-mode: standalone), (max-width: 820px) and (display-mode: fullscreen) {
    .app-layout { --workspace-dock-bottom: calc(env(safe-area-inset-bottom) + 14px); }
}
@media (max-width: 820px) {
    .app-layout.agent-layout {
        --workspace-dock-bottom: 0px;
        --workspace-dock-height: calc(58px + env(safe-area-inset-bottom));
        --workspace-bottom-inset: var(--workspace-dock-height);
    }
}
.app-layout.full-workspace {
    --workspace-bottom-inset: 0px;
    padding-bottom: 0;
}
</style>
