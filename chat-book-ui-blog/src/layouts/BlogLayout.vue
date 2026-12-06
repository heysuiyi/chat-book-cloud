<template>
    <div class="app-layout">
        <a class="workspace-skip" href="#workspace-main" @click.prevent="mainContent?.focus()">跳到主要内容</a>
        <WorkspaceNavigation ref="navigation" />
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
import { computed, provide, ref } from 'vue';
import { useRoute } from 'vue-router';
import SiteFooter from '@/components/common/SiteFooter.vue';
import WorkspaceNavigation from './WorkspaceNavigation.vue';

const route = useRoute();
const navigation = ref(null);
const mainContent = ref(null);
provide('workspaceMobilePanel', {
    open: () => navigation.value?.openMobilePanel(),
    close: () => navigation.value?.closeMobilePanel()
});
provide('refreshChatUnread', () => navigation.value?.refreshChatUnread());
provide('workspaceAccountProfile', computed(() => navigation.value?.profile));
</script>

<style scoped>
.app-layout {
    --workspace-rail-width: 56px;
    --workspace-panel-width: 256px;
    --workspace-frame-gap: 0px;
    --workspace-bottom-inset: 0px;
    --workspace-viewport-height: calc(100dvh - 2 * var(--workspace-frame-gap) - var(--workspace-bottom-inset));
    --workspace-rail-surface: color-mix(in srgb, var(--text-color-primary) 7%, var(--bg-color-base));
    --workspace-panel-surface: color-mix(in srgb, var(--text-color-primary) 3%, var(--bg-color-base));
    --workspace-content-surface: color-mix(in srgb, var(--bg-color-white) 30%, var(--bg-color-base));
    --workspace-selection: color-mix(in srgb, var(--color-primary) 12%, var(--bg-color-base));
    --workspace-hover: color-mix(in srgb, var(--text-color-primary) 7%, var(--workspace-panel-surface));
    display: flex;
    min-height: 100dvh;
    background: var(--workspace-panel-surface);
}

@media (min-width: 821px) {
    .app-layout { --workspace-frame-gap: 12px; }

    .workspace-content {
        margin: var(--workspace-frame-gap);
        border-radius: 20px;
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
</style>
