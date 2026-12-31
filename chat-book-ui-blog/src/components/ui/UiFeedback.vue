<template>
    <Teleport to="body">
        <div v-if="messages.length" ref="feedback" class="ui-feedback" popover="manual" aria-live="polite">
            <div v-for="item in messages" :key="item.id" class="ui-feedback__message"
                :class="`ui-feedback__message--${item.type}`" :role="item.type === 'error' ? 'alert' : 'status'">
                <div>
                    <strong v-if="item.title">{{ item.title }}</strong>
                    <div>{{ item.message }}</div>
                </div>
                <button type="button" class="ui-close" aria-label="关闭提示" @click="dismissMessage(item.id)">×</button>
            </div>
        </div>
    </Teleport>
    <UiOverlay v-if="pending" :model-value="true" :title="pending.title || '确认操作'" width="420px"
        role="alertdialog" :aria-describedby="confirmationMessageId"
        @update:model-value="settleConfirmation('close')">
        <p :id="confirmationMessageId" class="ui-confirm-message" aria-live="polite">{{ pending.message }}</p>
        <template #footer>
            <div :key="pending.id" class="ui-confirm-actions">
                <button ref="cancelButton" type="button" class="ui-button" autofocus @click="settleConfirmation('cancel')">
                    {{ pending.cancelButtonText || '取消' }}
                </button>
                <button type="button" class="ui-button" :class="danger ? 'is-danger' : 'is-primary'" @click="settleConfirmation('confirm')">
                    <TriangleAlert v-if="danger" aria-hidden="true" :size="15" :stroke-width="1.75" />
                    {{ pending.confirmButtonText || '确定' }}
                </button>
            </div>
        </template>
    </UiOverlay>
</template>
<script setup>
import { computed, ref, useId, watch, watchPostEffect } from 'vue';
import TriangleAlert from '@lucide/vue/dist/esm/icons/triangle-exclamation-point.mjs';
import { confirmations, dismissMessage, messages, settleConfirmation } from '@/utils/feedback.js';
import UiOverlay from './UiOverlay.vue';

const pending = computed(() => confirmations[0]);
const danger = computed(() => pending.value?.type === 'danger');
const feedback = ref(null);
const cancelButton = ref(null);
const confirmationMessageId = useId();

watch(pending, (request, previousRequest) => {
    if (request && previousRequest) cancelButton.value?.focus({ preventScroll: true });
}, { flush: 'post' });

watchPostEffect(() => {
    const latest = messages.at(-1);
    const element = feedback.value;
    if (!latest || !element?.showPopover) return;
    if (element.matches(':popover-open')) element.hidePopover();
    element.showPopover();
});
</script>
