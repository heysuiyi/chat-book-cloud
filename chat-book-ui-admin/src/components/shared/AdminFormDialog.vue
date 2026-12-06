<template>
  <dialog
    ref="dialog"
    class="dialog-panel"
    :aria-labelledby="headingId"
    :aria-busy="busy || undefined"
    @cancel.prevent="requestClose"
    @pointerdown="rememberPointerStart"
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
let pointerStartedOnBackdrop = false;

function requestClose() {
  if (!props.busy) emit("close");
}

function isBackdropPoint(event: MouseEvent) {
  if (!dialog.value) return false;
  const { left, top, right, bottom } = dialog.value.getBoundingClientRect();
  return event.clientX < left || event.clientX > right || event.clientY < top || event.clientY > bottom;
}

function rememberPointerStart(event: PointerEvent) {
  pointerStartedOnBackdrop = Boolean(props.closeOnBackdrop && event.target === dialog.value && isBackdropPoint(event));
}

function handleBackdropClick(event: MouseEvent) {
  if (props.closeOnBackdrop && pointerStartedOnBackdrop && isBackdropPoint(event)) requestClose();
  pointerStartedOnBackdrop = false;
}

onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => dialog.value?.close());
</script>
