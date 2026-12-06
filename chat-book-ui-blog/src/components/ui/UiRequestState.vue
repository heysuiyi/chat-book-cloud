<template>
    <div class="ui-request-state">
        <p :id="messageId" :role="state === 'error' ? 'alert' : 'status'">{{ message }}</p>
        <slot name="actions">
            <button v-if="state === 'error'" class="activity-action" type="button" :aria-describedby="messageId"
                @click="$emit('retry')">重试</button>
        </slot>
    </div>
</template>

<script setup>
import { useId } from 'vue';

defineProps({
    message: { type: String, required: true },
    state: { type: String, default: 'empty' }
});
defineEmits(['retry']);
const messageId = useId();
</script>
