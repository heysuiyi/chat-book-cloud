<template>
  <AdminFormDialog class="directory-dialog" :title="title" :busy="busy" @close="emit('close')">
    <template #header-actions>
      <button type="button" class="directory-button" :disabled="busy" @click="emit('close')">
        关闭
      </button>
    </template>
    <div class="directory-dialog-body">
      <p v-if="error" class="directory-feedback" data-tone="danger" role="alert">{{ error }}</p>
      <slot />
    </div>
  </AdminFormDialog>
</template>

<script setup lang="ts">
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";

defineProps<{
  title: string;
  busy?: boolean;
  error?: string;
}>();
const emit = defineEmits<{ close: [] }>();
</script>
