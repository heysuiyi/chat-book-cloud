<template>
    <header ref="bar" class="workspace-bar">
        <div class="canvas-tabs" role="tablist" aria-label="画布页签">
            <div v-for="key in tabs" :key="key" class="canvas-tab" role="presentation" :class="{ selected: active === key }">
                <button type="button" role="tab" :id="'canvas-tab-' + key" :aria-controls="'canvas-page-' + key"
                    :aria-selected="active === key" :tabindex="active === key ? 0 : -1"
                    @click="emit('select', key)" @keydown="navigate($event, key)">
                    <component :is="pages[key].icon" aria-hidden="true" />{{ pages[key].label }}
                </button>
                <button type="button" class="tab-close" :aria-label="key === 'new' ? '关闭新页签' : '关闭' + pages[key].label + '页签'"
                    title="关闭页签" @click="emit('close', key)"><X aria-hidden="true" /></button>
            </div>
        </div>
        <button v-if="!tabs.includes('new')" class="tab-add" type="button" aria-label="新建页签" title="新建页签"
            @click="emit('add')"><Plus aria-hidden="true" /></button>
        <div class="canvas-actions"><slot /></div>
    </header>
</template>

<script setup>
import { ref } from 'vue';
import ListTree from '@lucide/vue/dist/esm/icons/list-tree.mjs';
import X from '@lucide/vue/dist/esm/icons/x.mjs';
import { FileText, Plus } from '@/components/ui/icons.js';

const props = defineProps({ tabs: { type: Array, required: true }, active: { type: String, required: true } });
const emit = defineEmits(['select', 'close', 'add']);
const pages = {
    outline: { label: '大纲', icon: ListTree },
    article: { label: '文章', icon: FileText },
    new: { label: '新页签', icon: Plus }
};
const bar = ref(null);
defineExpose({ focus: () => bar.value?.querySelector('[aria-selected="true"]')?.focus({ preventScroll: true }) });

function navigate(event, key) {
    if (event.isComposing) return;
    const { tabs } = props;
    const index = tabs.indexOf(key);
    const next = {
        ArrowLeft: (index + tabs.length - 1) % tabs.length,
        ArrowRight: (index + 1) % tabs.length,
        Home: 0, End: tabs.length - 1
    }[event.key];
    if (next === undefined && event.key !== 'Delete') return;
    event.preventDefault();
    if (event.key === 'Delete') emit('close', key);
    else emit('select', tabs[next]);
}
</script>

<style scoped>
.workspace-bar, .canvas-tabs, .canvas-tab, .canvas-actions {
    display: flex;
    align-items: center;
    gap: 3px;
}
.workspace-bar {
    container: canvas-tabs / inline-size;
    min-height: var(--workspace-toolbar-min-height);
    padding: 6px 9px;
    border-bottom: 1px solid var(--border-color-base);
}
.canvas-tabs { min-width: 0; overflow-x: auto; scrollbar-width: thin; }
.canvas-tab {
    flex: none;
    min-width: clamp(104px, 24cqi, 152px);
    color: var(--text-color-secondary);
    border-radius: var(--border-radius-base);
}
.canvas-tab:hover { background: var(--workspace-hover); color: var(--text-color-primary); }
.canvas-tab.selected { color: var(--color-primary-active); background: var(--workspace-selection); font-weight: 600; }
.canvas-actions { margin-inline-start: auto; }
button, .canvas-actions :slotted(button) {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: 6px;
    min-height: 32px;
    min-width: 32px;
    flex: none;
    padding: 0;
    border: 0;
    border-radius: 7px;
    color: var(--text-color-regular);
    background: transparent;
    font: inherit;
    font-size: 13px;
    white-space: nowrap;
    cursor: pointer;
}
button[role="tab"] { flex: 1; padding-inline: 10px 6px; justify-content: start; color: inherit; }
.workspace-bar :deep(svg) { width: 16px; height: 16px; }
.tab-close { min-width: 24px; min-height: 24px; margin-inline-end: 4px; color: var(--text-color-secondary); }
.tab-close svg { width: 13px; height: 13px; }
.tab-add:hover, .tab-close:hover, .canvas-actions :slotted(button:hover) {
    background: var(--workspace-hover);
    color: var(--text-color-primary);
}
.workspace-bar :deep(button:focus-visible) { outline: 2px solid var(--color-primary); outline-offset: -2px; }
.canvas-tab:not(.selected, :hover, :focus-within) .tab-close { visibility: hidden; }
@container canvas-tabs (max-width: 428px) {
    .canvas-tab { min-width: 0; gap: 0; }
    .canvas-tab:not(.selected) .tab-close { display: none; }
    button[role="tab"] { padding-inline: 6px; gap: 4px; }
}
@container canvas-tabs (max-width: 332px) {
    button[role="tab"] svg { display: none; }
    .tab-close { margin-inline-end: 0; }
}
@media (pointer: coarse) {
    .canvas-tab:not(.selected) .tab-close { display: none; }
    button, .tab-close, .canvas-actions :slotted(button) { min-width: 38px; min-height: 40px; }
}
</style>
