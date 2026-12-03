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
    <UiOverlay v-if="pending" :key="pending.id" :model-value="true" :title="pending.title" width="420px"
        @update:model-value="settleConfirmation('close')">
        <p>{{ pending.message }}</p>
        <template #footer>
            <div class="ui-confirm-actions">
                <button type="button" class="ui-button" autofocus @click="settleConfirmation('cancel')">
                    {{ pending.cancelButtonText || '取消' }}
                </button>
                <button type="button" class="ui-button is-primary" @click="settleConfirmation('confirm')">
                    {{ pending.confirmButtonText || '确定' }}
                </button>
            </div>
        </template>
    </UiOverlay>
</template>
<script setup>
import { computed, ref, watchPostEffect } from 'vue';
import { confirmations, dismissMessage, messages, settleConfirmation } from '@/utils/feedback.js';
import UiOverlay from './UiOverlay.vue';

const pending = computed(() => confirmations[0]);
const feedback = ref(null);

watchPostEffect(() => {
    const latest = messages.at(-1);
    const element = feedback.value;
    if (!latest || !element?.showPopover) return;
    if (element.matches(':popover-open')) element.hidePopover();
    element.showPopover();
});
</script>
