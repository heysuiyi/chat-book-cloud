<template>
    <UiDropdown class="writing-memory" placement="top-start" @open="run(read)" @command="run(apply)">
        <button type="button" class="memory-trigger" aria-haspopup="menu" :disabled="disabled"
            :aria-label="current ? '写作偏好，' + current.label : '写作偏好'" title="写作偏好">
            <UiIcon class="memory-compact"><PenLine /></UiIcon>
            <span>{{ current?.label || '写作偏好' }}</span>
            <ChevronDown :size="13" aria-hidden="true" />
        </button>
        <template #dropdown>
            <div class="ui-dropdown-menu memory-menu" role="menu" aria-label="写作偏好">
                <p class="memory-heading">写作偏好<span role="status">{{ busy ? '同步中…' : '选择后保存到账号' }}</span></p>
                <button v-for="option in styles" :key="option.key" type="button" role="menuitemradio"
                    class="memory-choice" :aria-checked="saved === option.key" :aria-disabled="busy || disabled"
                    @click="run(() => save(option.key))">
                    <UiIcon><component :is="option.icon" /></UiIcon>
                    <span class="memory-description">{{ option.label }}<small>{{ option.description }}</small></span>
                    <UiIcon v-if="saved === option.key"><Check /></UiIcon>
                </button>
                <div class="memory-actions">
                    <button type="button" role="menuitem" :disabled="busy || disabled || !saved" @click="run(remove)">清除偏好</button>
                    <UiDropdownItem role="menuitem" command="apply" :disabled="busy || disabled || !saved">
                        用于本次创作
                    </UiDropdownItem>
                </div>
            </div>
        </template>
    </UiDropdown>
</template>

<script setup>
import { computed, ref } from 'vue';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';
import AlignLeft from '@lucide/vue/dist/esm/icons/text-align-start.mjs';
import ListOrdered from '@lucide/vue/dist/esm/icons/list-ordered.mjs';
import { BookOpen, PenLine } from '@/components/ui/icons.js';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { notify } from '@/utils/feedback.js';
import request from '@/utils/http.js';

const props = defineProps({ sessionId: { type: Number, required: true }, disabled: Boolean });
const emit = defineEmits(['apply']);
const endpoint = '/agent/writing-memory';
const styles = [
    { key: 'CONCISE', label: '简洁叙述', description: '直接说重点，减少铺垫', icon: AlignLeft },
    { key: 'EXAMPLES_FIRST', label: '先举例再解释', description: '用具体例子引出观点', icon: BookOpen },
    { key: 'STEP_BY_STEP', label: '按步骤讲解', description: '按顺序拆解问题，逐步说明', icon: ListOrdered }
];
const saved = ref('');
const current = computed(() => styles.find(option => option.key === saved.value));
const busy = ref(false);

async function run(action) {
    if (busy.value || props.disabled) return;
    busy.value = true;
    try {
        await action();
    } catch (error) {
        notify.error(error.response?.data?.msg || error.message || '写作偏好同步失败');
    } finally {
        busy.value = false;
    }
}

async function read() {
    const result = await request.get(endpoint, { params: { sessionId: props.sessionId } });
    saved.value = result.style || '';
}

async function save(style) {
    if (saved.value === style) return;
    await request.put(endpoint, { sessionId: props.sessionId, style });
    saved.value = style;
}

async function apply() {
    await read();
    if (current.value) emit('apply', '本次文章写作偏好：' + current.value.label);
    else notify.info('已保存的偏好已被清除');
}

async function remove() {
    await request.delete(endpoint, { params: { sessionId: props.sessionId } });
    saved.value = '';
}
</script>

<style scoped>
.writing-memory { flex: none; }
.memory-trigger, .memory-menu button {
    display: flex;
    align-items: center;
    gap: 6px;
    border: 0;
    border-radius: 9px;
    background: transparent;
    color: var(--text-color-regular);
    font: inherit;
    font-size: 14px;
}
.memory-trigger {
    min-height: 34px;
    padding: 0 8px;
    margin-inline-start: -6px;
    border-radius: 999px;
    color: var(--text-color-secondary);
    font-size: 13px;
    white-space: nowrap;
}
.memory-trigger .memory-compact { display: none; }
.memory-trigger[aria-expanded="true"], .memory-trigger:hover:not(:disabled), .memory-menu button:hover:not(:disabled) {
    background: var(--bg-color-base);
    color: var(--text-color-primary);
}
.memory-trigger:focus-visible, .memory-menu button:focus-visible {
    outline: var(--focus-ring-width) solid var(--color-primary);
    outline-offset: -2px;
}
.memory-trigger:disabled, .memory-menu button:disabled { opacity: .5; cursor: not-allowed; }
:global(.ui-dropdown__panel:has(> .memory-menu)) {
    border-radius: 16px;
    box-shadow: 0 4px 16px rgb(0 0 0 / 10%), 0 2px 6px rgb(0 0 0 / 4%);
}
.memory-menu {
    width: min(308px, calc(90vw - 12px));
    padding: 2px;
    font-size: 13px;
}
.memory-heading, .memory-actions { display: flex; justify-content: space-between; align-items: center; }
.memory-heading { padding: 6px 10px; color: var(--text-color-secondary); }
.memory-heading span { font-size: 12px; }
.memory-menu .memory-choice { padding: 9px 10px; text-align: start; gap: 12px; }
.memory-choice .ui-icon { flex: none; font-size: 16px; }
.memory-description { flex: 1; }
.memory-description small { display: block; color: var(--text-color-secondary); font-size: 13px; }
.memory-choice[aria-checked="true"] { color: var(--text-color-primary); }
.memory-actions { border-top: 1px solid var(--border-color-base); margin-top: 4px; padding-top: 4px; }
.memory-actions button { width: auto; min-height: 34px; padding: 0 10px; font-size: 13px; }
.memory-actions .ui-dropdown-item { color: var(--text-color-primary); font-weight: 500; }
@container (max-width: 310px) {
    .memory-trigger .memory-compact { display: inline-flex; font-size: 16px; }
    .memory-trigger span:not(.memory-compact) { display: none; }
}
@media (pointer: coarse) {
    .memory-trigger, .memory-actions button { min-height: 38px; }
}
</style>
