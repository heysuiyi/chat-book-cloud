<template>
  <dialog
    ref="dialog"
    class="dialog-panel"
    :aria-labelledby="headingId"
    :aria-busy="busy || undefined"
    @cancel.prevent="requestClose"
    @click.self="handleBackdropClick"
  >
    <header class="panel-header">
      <h2 :id="headingId">{{ title }}</h2>
      <slot name="header-actions" />
    </header>
    <slot />
  </dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from "vue";

const props = defineProps<{
  title: string;
  busy?: boolean;
  closeOnBackdrop?: boolean;
}>();
const emit = defineEmits<{ close: [] }>();
const dialog = ref<HTMLDialogElement | null>(null);
const headingId = useId();

function requestClose() {
  if (!props.busy) emit("close");
}

function handleBackdropClick(event: MouseEvent) {
  if (!props.closeOnBackdrop || !dialog.value) return;
  const { left, top, right, bottom } = dialog.value.getBoundingClientRect();
  if (event.clientX < left || event.clientX > right || event.clientY < top || event.clientY > bottom) {
    requestClose();
  }
}

onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => dialog.value?.close());
</script>
