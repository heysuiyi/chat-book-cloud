<template>
  <Teleport to="body">
    <dialog
      ref="dialogRef"
      class="dialog-panel confirm-dialog-panel"
      role="alertdialog"
      aria-modal="true"
      :aria-labelledby="titleId"
      :aria-describedby="descriptionIds"
      @cancel.prevent="cancelConfirm"
      @click.self="handleBackdropClick"
    >
      <div v-if="activeRequest" class="confirm-dialog-content">
        <div class="confirm-dialog-head">
          <div class="confirm-dialog-icon" :data-tone="activeRequest.tone" aria-hidden="true">
            {{ toneMark }}
          </div>
          <div class="confirm-dialog-copy">
            <p class="section-kicker">{{ activeRequest.badge }}</p>
            <h2 :id="titleId">{{ activeRequest.title }}</h2>
            <p v-if="activeRequest.description" :id="descriptionId" class="confirm-dialog-description">
              {{ activeRequest.description }}
            </p>
          </div>
        </div>

        <p v-if="activeRequest.note" :id="noteId" class="confirm-dialog-note" :data-tone="activeRequest.tone">
          {{ activeRequest.note }}
        </p>
        <label v-if="activeRequest.reasonLabel" class="field">
          <span>{{ activeRequest.reasonLabel }}</span>
          <textarea v-model="reason" rows="4" maxlength="500" required />
        </label>

        <div class="dialog-actions confirm-dialog-actions">
          <button
            ref="cancelButtonRef"
            class="panel-action-button"
            type="button"
            autofocus
            @click="cancelConfirm"
          >
            {{ activeRequest.cancelText }}
          </button>
          <button :class="confirmButtonClass" :disabled="!!activeRequest.reasonLabel && !reason.trim()"
            type="button" @click="acceptConfirm(reason.trim())">
            {{ activeRequest.confirmText }}
          </button>
        </div>
      </div>
    </dialog>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from "vue";
import { useConfirmDialog } from "@/composables/useConfirmDialog";

const { activeRequest, acceptConfirm, cancelConfirm } = useConfirmDialog();
const dialogRef = ref<HTMLDialogElement | null>(null);
const cancelButtonRef = ref<HTMLButtonElement | null>(null);
const reason = ref("");
const dialogId = useId();
const titleId = `${dialogId}-title`;
const descriptionId = `${dialogId}-description`;
const noteId = `${dialogId}-note`;
const descriptionIds = computed(() => [
  activeRequest.value?.description ? descriptionId : null,
  activeRequest.value?.note ? noteId : null,
].filter(Boolean).join(" ") || undefined);
const toneMark = computed(() => {
  if (!activeRequest.value) return ">";
  if (activeRequest.value.tone === "danger") return "!";
  if (activeRequest.value.tone === "warning") return "?";
  return ">";
});
const confirmButtonClass = computed(() => {
  if (!activeRequest.value) return ["panel-action-button", "primary"];

  return activeRequest.value.tone === "danger"
    ? ["panel-action-button", "danger", "is-solid"]
    : ["panel-action-button", "primary"];
});

function handleBackdropClick(event: MouseEvent) {
  const dialog = dialogRef.value;
  if (!dialog) return;
  const { left, right, top, bottom } = dialog.getBoundingClientRect();
  if (event.clientX < left || event.clientX > right || event.clientY < top || event.clientY > bottom) {
    cancelConfirm();
  }
}

function syncDialog() {
  reason.value = "";
  const dialog = dialogRef.value;
  if (!dialog) return;
  if (activeRequest.value) {
    if (!dialog.open) dialog.showModal();
    cancelButtonRef.value?.focus({ preventScroll: true });
  } else if (dialog.open) {
    dialog.close();
  }
}

onMounted(syncDialog);
watch(activeRequest, syncDialog, { flush: "post" });
onBeforeUnmount(() => {
  if (dialogRef.value?.open) dialogRef.value.close();
});
</script>
