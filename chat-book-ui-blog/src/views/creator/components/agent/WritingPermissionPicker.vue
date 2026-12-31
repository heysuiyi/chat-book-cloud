<template>
    <UiDropdown class="permission-picker" placement="top-start" @command="select">
        <button type="button" class="permission-trigger" :class="{ full: fullAccess }"
            :aria-label="'写作权限，' + label" :title="label" aria-haspopup="menu" :disabled="disabled || busy">
            <UiIcon aria-hidden="true"><component :is="fullAccess ? ShieldAlert : ShieldCheck" /></UiIcon>
            <span class="permission-label">{{ label }}</span>
            <UiIcon class="chevron" aria-hidden="true"><ChevronDown /></UiIcon>
        </button>
        <template #dropdown>
            <div class="ui-dropdown-menu permission-menu" role="menu" aria-label="写作权限">
                <p>写作权限</p>
                <UiDropdownItem v-for="option in options" :key="option.id" :command="option.id"
                    class="permission-option" :class="{ full: option.id === 'full-access' }" role="menuitemradio"
                    :aria-checked="!error && mode === option.id" :disabled="disabled || busy">
                    <span>{{ option.label }}<small>{{ option.description }}</small></span>
                    <UiIcon v-if="!error && mode === option.id" aria-hidden="true"><Check /></UiIcon>
                </UiDropdownItem>
            </div>
        </template>
    </UiDropdown>
</template>

<script setup>
import { computed } from 'vue';
import ShieldCheck from '@lucide/vue/dist/esm/icons/shield-check.mjs';
import ShieldAlert from '@lucide/vue/dist/esm/icons/shield-exclamation-point.mjs';
import ChevronDown from '@lucide/vue/dist/esm/icons/chevron-down.mjs';
import Check from '@lucide/vue/dist/esm/icons/check.mjs';
import UiDropdown from '@/components/ui/UiDropdown.vue';
import UiDropdownItem from '@/components/ui/UiDropdownItem.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { confirmAction } from '@/utils/feedback.js';
import { sessionRevision } from '@/utils/token.js';

const props = defineProps({ mode: { type: String, default: 'manual' }, disabled: Boolean, busy: Boolean, error: Boolean });
const emit = defineEmits(['select']);
const options = [
    { id: 'manual', label: '由我确认', description: '可读稿和检索，改稿、发布等需先确认' },
    { id: 'full-access', label: '完全访问', description: '可直接改稿、送审、下架和删除草稿' }
];
const fullAccess = computed(() => props.mode === 'full-access');
const label = computed(() => props.error ? '权限未同步' : props.busy ? '同步中…' : fullAccess.value ? '完全访问' : '由我确认');

async function select(mode) {
    if (props.disabled || props.busy) return;
    if (!props.error && mode === props.mode) return;
    if (mode === 'full-access') {
        const account = sessionRevision();
        try {
            await confirmAction('助手可直接修改和生成稿件、提交发布审核、下架文章和删除草稿，删除也不会再次询问。此设置对账号的所有对话持续生效，随时可在输入框切回「由我确认」。',
                '开启完全访问？', { type: 'danger', confirmButtonText: '确认' });
        } catch { return; }
        if (account !== sessionRevision() || props.disabled || props.busy) return;
    }
    emit('select', mode);
}
</script>

<style scoped>
.permission-picker { flex: none; }
.permission-trigger, .permission-option {
    display: flex;
    align-items: center;
    gap: 6px;
    font: inherit;
    color: var(--text-color-regular);
}
.permission-trigger {
    min-height: 34px;
    padding: 0 8px;
    margin-inline-start: -6px;
    border: none;
    border-radius: 999px;
    background: transparent;
    color: var(--text-color-secondary);
    font-size: 13px;
    white-space: nowrap;
    cursor: pointer;
}
.permission-trigger.full { color: var(--color-danger, #b74436); }
.permission-trigger .ui-icon { font-size: 16px; }
.permission-trigger .chevron { font-size: 13px; }
.permission-trigger:hover, .permission-trigger[aria-expanded="true"] { background: var(--bg-color-base); }
.permission-trigger:disabled { opacity: .6; cursor: not-allowed; }
.permission-trigger:focus-visible { outline: var(--focus-ring-width) solid var(--color-primary); outline-offset: -2px; }
:global(.ui-dropdown__panel:has(> .permission-menu)) {
    width: 302px;
    max-width: calc(100vw - 24px);
    padding: 5px;
    border-color: color-mix(in srgb, var(--text-color-primary) 8%, transparent);
    border-radius: var(--border-radius-xl);
    box-shadow: 0 6px 16px rgb(0 0 0 / 10%);
}
.permission-menu p {
    padding: 4px 9px 6px;
    color: var(--text-color-secondary);
    font-size: 14px;
    line-height: 18px;
}
.permission-option {
    justify-content: space-between;
    padding: 5px 9px;
    border-radius: 10px;
    color: var(--text-color-primary);
    font-size: 14px;
    line-height: 18px;
}
.permission-option:hover { background: color-mix(in srgb, currentColor 6%, transparent); }
.permission-option .ui-icon { flex: none; font-size: 15px; }
.permission-option small { display: block; font-size: 13px; line-height: 17px; }
.permission-option:not(.full) small { color: var(--text-color-secondary); }
.permission-option.full { color: var(--dark-warm-accent, #ba410c); }
@container (max-width: 355px) {
    .permission-trigger .chevron { display: none; }
    .permission-trigger { padding-inline: 4px; gap: 3px; font-size: 12px; }
}
@container (max-width: 275px) {
    .permission-trigger .permission-label { display: none; }
}
@media (pointer: coarse) { .permission-trigger { min-height: 38px; } }
</style>
