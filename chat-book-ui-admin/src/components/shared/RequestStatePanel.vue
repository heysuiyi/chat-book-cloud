<template>
  <div :class="['state-panel', state === 'error' ? 'state-panel-warning' : 'state-panel-neutral']">
    <span class="state-panel-icon text-lg font-semibold" aria-hidden="true">{{ state === "error" ? "!" : "i" }}</span>
    <div class="space-y-2">
      <div :id="messageId" :role="state === 'error' ? 'alert' : 'status'">
        <p class="state-panel-title">{{ title }}</p>
        <p v-if="description">{{ description }}</p>
      </div>
      <button v-if="state === 'error'" class="panel-action-button" type="button" :aria-describedby="messageId"
        @click="$emit('retry')">
        重试
      </button>
      <slot />
    </div>
  </div>
</template>

<script setup lang="ts">
import { useId } from "vue";

withDefaults(
  defineProps<{
    title: string;
    description?: string;
    state?: "loading" | "empty" | "error";
  }>(),
  {
    state: "empty",
  }
);

defineEmits<{ retry: [] }>();
const messageId = useId();
</script>
