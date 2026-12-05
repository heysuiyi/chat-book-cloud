<template>
  <dialog
    ref="dialog"
    class="directory-dialog"
    :aria-labelledby="headingId"
    @cancel.prevent="requestClose"
  >
    <header class="directory-dialog-header">
      <div>
        <h3 :id="headingId">{{ title }}</h3>
        <p v-if="description" class="directory-muted">{{ description }}</p>
      </div>
      <button
        type="button"
        class="directory-button"
        aria-label="关闭"
        :disabled="busy"
        @click="requestClose"
      >
        关闭
      </button>
    </header>
    <div class="directory-dialog-body">
      <p v-if="error" class="directory-feedback" data-tone="danger" role="alert">{{ error }}</p>
      <slot />
    </div>
  </dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from "vue";

const props = defineProps<{
  title: string;
  description?: string;
  busy?: boolean;
  error?: string;
}>();
const emit = defineEmits<{ close: [] }>();
const dialog = ref<HTMLDialogElement>();
const headingId = useId();

function requestClose() {
  if (!props.busy) emit("close");
}

onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => dialog.value?.close());
</script>
