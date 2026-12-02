<template>
    <div class="app-layout" :class="{ 'app-layout--chat': route.meta.section === 'chat' }">
        <WorkspaceNavigation ref="navigation" />
        <div class="workspace-content" :class="{
            'workspace-content--framed': route.meta.contentFrame,
            'workspace-creative': route.meta.creativePage
        }">
            <div class="workspace-view">
                <RouterView v-slot="{ Component }">
                    <component :is="Component" class="route-view" />
                </RouterView>
            </div>
            <SiteFooter v-if="route.meta.showFooter !== false" class="layout-footer" />
        </div>
    </div>
</template>

<script setup>
import { provide, ref } from 'vue';
import { useRoute } from 'vue-router';
import SiteFooter from '@/components/common/SiteFooter.vue';
import WorkspaceNavigation from './WorkspaceNavigation.vue';

const route = useRoute();
const navigation = ref(null);
provide('workspaceMobilePanel', {
    open: () => navigation.value?.openMobilePanel(),
    close: () => navigation.value?.closeMobilePanel()
});
</script>

<style scoped>
.app-layout {
    --workspace-rail-width: 56px;
    --workspace-panel-width: 200px;
    --workspace-start: var(--workspace-rail-width);
    --workspace-rail-surface: color-mix(in srgb, var(--text-color-primary) 7%, var(--bg-color-base));
    --workspace-panel-surface: color-mix(in srgb, var(--text-color-primary) 3%, var(--bg-color-base));
    --workspace-content-surface: color-mix(in srgb, var(--bg-color-white) 30%, var(--bg-color-base));
    --workspace-selection: color-mix(in srgb, var(--color-primary) 12%, var(--bg-color-base));
    --workspace-hover: color-mix(in srgb, var(--text-color-primary) 7%, var(--workspace-panel-surface));
    display: flex;
    min-height: 100dvh;
    background: var(--workspace-panel-surface);
}

.app-layout--chat { --workspace-panel-width: 256px; }

@media (min-width: 821px) {
    .app-layout:has(.workspace-section-nav.is-open) {
        --workspace-start: calc(var(--workspace-rail-width) + var(--workspace-panel-width));
    }

    .workspace-content--framed {
        margin: 12px;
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

.workspace-creative .workspace-view {
    padding: 24px clamp(14px, 3vw, 40px);
    background: var(--bg-color-base);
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
        --workspace-rail-width: 48px;
        --workspace-panel-width: 216px;
    }
    .app-layout--chat { --workspace-panel-width: 252px; }
}
</style>
