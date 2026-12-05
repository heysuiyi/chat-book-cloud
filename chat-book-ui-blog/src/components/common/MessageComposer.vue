<template>
    <form ref="form" class="message-composer" @submit.prevent="submit">
        <UiInput
            v-model="model"
            type="textarea"
            resize="none"
            :autosize="{ minRows, maxRows: 6 }"
            :maxlength="maxLength"
            :aria-label="label"
            :placeholder="placeholder"
            :disabled="disabled"
            @keydown.enter="handleEnter"
        />
        <div class="composer-actions">
            <slot name="leading" />
            <div class="composer-end">
                <slot name="trailing" />
                <slot name="send-button">
                    <UiButton
                        class="composer-action send-btn"
                        type="primary"
                        native-type="submit"
                        round
                        aria-label="发送"
                        title="发送"
                        :loading="sending"
                        :disabled="!canSend"
                    >
                        <UiIcon v-if="!sending" aria-hidden="true"><ArrowUp /></UiIcon>
                    </UiButton>
                </slot>
            </div>
        </div>
    </form>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue';
import UiButton from '@/components/ui/UiButton.vue';
import UiInput from '@/components/ui/UiInput.vue';
import { UiIcon } from '@/components/ui/primitives.js';
import { ArrowUp } from '@/components/ui/icons.js';

const props = defineProps({
    label: { type: String, required: true },
    placeholder: String,
    maxLength: { type: Number, required: true },
    minRows: { type: Number, default: 2 },
    disabled: Boolean,
    sendDisabled: Boolean,
    sending: Boolean
});
const model = defineModel({ default: '' });
const emit = defineEmits(['send']);
const form = ref(null);
const canSend = computed(() => !props.disabled && !props.sendDisabled && !props.sending && Boolean(model.value.trim()));

async function focusSelection(start, end) {
    await nextTick();
    const textarea = form.value?.querySelector('textarea');
    textarea?.focus();
    textarea?.setSelectionRange(start, end);
}

defineExpose({ focusSelection });

function submit() {
    if (canSend.value) emit('send');
}

function handleEnter(event) {
    if (event.isComposing || event.keyCode === 229 || event.altKey || event.metaKey || event.shiftKey) return;
    event.preventDefault();
    if (!event.ctrlKey) {
        submit();
        return;
    }

    const textarea = event.currentTarget;
    const { value, selectionStart, selectionEnd } = textarea;
    if (value.length - (selectionEnd - selectionStart) >= props.maxLength) return;
    textarea.setRangeText('\n', selectionStart, selectionEnd, 'end');
    model.value = textarea.value;
}
</script>

<style scoped>
.message-composer {
    padding: 10px 12px;
    border: 1px solid var(--message-composer-border, var(--border-color-base));
    border-radius: var(--message-composer-radius, 18px);
    background: var(--message-composer-surface, var(--bg-color-white));
    box-shadow: var(--box-shadow-base);
    transition: border-color 0.2s ease;
}

.message-composer:has(textarea:focus) { border-color: var(--color-primary); }
.message-composer :deep(.ui-textarea__inner) {
    max-height: 30dvh;
    padding: 4px;
    border: 0;
    background: transparent;
    box-shadow: none;
    color: var(--text-color-primary);
    font-size: var(--message-composer-font-size, 14px);
    line-height: 1.6;
}
.message-composer :deep(.ui-textarea__inner:focus-visible) { outline: none; }
.message-composer :deep(.ui-textarea__inner::placeholder) { color: var(--text-color-secondary); }

.composer-actions, .composer-end {
    display: flex;
    align-items: center;
}
.composer-actions { gap: 8px; margin-top: 5px; }
.composer-end { gap: 14px; margin-inline-start: auto; }
.composer-action, :slotted(.composer-action) {
    flex: none;
    width: 32px;
    min-height: 32px;
    margin: 0;
    padding: 0;
    font-size: 16px;
}
.send-btn:disabled {
    border-color: transparent;
    background: var(--bg-color-base);
    color: var(--text-color-secondary);
}

@media (forced-colors: active) {
    .message-composer:has(textarea:focus) { border-color: Highlight; }
}
@media (pointer: coarse) {
    .composer-action, :slotted(.composer-action) { width: 36px; min-height: 36px; }
}
</style>
