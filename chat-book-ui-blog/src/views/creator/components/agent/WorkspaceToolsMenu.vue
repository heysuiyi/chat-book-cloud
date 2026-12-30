<template>
    <UiDropdown placement="bottom-end" :key="`${context.articleId}:${context.versionNo}:${context.status}:${context.plan?.version}`"
        @command="insert">
        <button type="button" class="tools-trigger" aria-haspopup="menu" aria-label="工具" title="工具" :disabled="disabled">
            <Wrench aria-hidden="true" />工具
        </button>
        <template #dropdown>
            <div class="workspace-tools">
                <header>
                    <strong>{{ context.title || (context.articleId ? '未命名文章' : '当前对话') }}</strong>
                    <span v-if="context.versionNo">v{{ context.versionNo }}</span>
                    <span v-else-if="context.plan">写作计划 v{{ context.plan.version }}</span>
                </header>
                <div class="ui-dropdown-menu" role="menu" aria-label="可用工具">
                    <UiDropdownItem v-for="tool in context.tools" :key="tool.id" :command="tool.id"
                        role="menuitem" :disabled="disabled">{{ tool.title }}</UiDropdownItem>
                </div>
                <p>选择后填入输入框，发送前可以修改。</p>
            </div>
        </template>
    </UiDropdown>
</template>

<script setup>
import Wrench from '@lucide/vue/dist/esm/icons/wrench.mjs';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';

const props = defineProps({ context: { type: Object, required: true }, disabled: Boolean });
const emit = defineEmits(['insert']);

function insert(id) {
    const tool = props.context.tools.find(item => item.id === id);
    if (tool && !props.disabled) emit('insert', `请帮我${tool.title}。`, tool.id);
}
</script>

<style scoped>
.tools-trigger {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 0 9px;
    min-height: 34px;
    border: 0;
    border-radius: 8px;
    font-size: 13px;
    background: transparent;
    color: var(--text-color-regular);
    cursor: pointer;
}
.tools-trigger svg { width: 16px; height: 16px; }
.tools-trigger:is(:hover, [aria-expanded="true"]) { background: var(--workspace-hover, var(--bg-color-hover)); }
.tools-trigger:disabled { opacity: 0.5; cursor: not-allowed; }
.workspace-tools {
    width: min(248px, calc(90vw - 16px));
    color: var(--text-color-secondary);
    font-size: 13px;
}
header { display: flex; gap: 8px; padding: 8px 10px; align-items: baseline; }
strong { flex: 1; color: var(--text-color-primary); overflow-wrap: anywhere; }
.ui-dropdown-menu {
    max-height: min(360px, 50dvh);
    overflow-y: auto;
    overscroll-behavior: contain;
    border-block: 1px solid var(--border-color-light);
    padding-block: 4px;
}
.ui-dropdown-item { min-height: 35px; cursor: pointer; }
p { margin: 0; padding: 8px 10px 5px; font-size: 12px; }
</style>
