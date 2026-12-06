<template>
  <nav v-if="total > 0" class="pagination-bar" :aria-label="label">
    <p class="text-cb-text-secondary text-sm" role="status">
      第 {{ page }} / {{ totalPages }} 页，共 {{ total }} 条
    </p>

    <div class="pagination-actions">
      <button
        class="pagination-button"
        :disabled="page <= 1"
        type="button"
        @click="$emit('change', page - 1)"
      >
        上一页
      </button>
      <button
        class="pagination-button"
        :disabled="page >= totalPages"
        type="button"
        @click="$emit('change', page + 1)"
      >
        下一页
      </button>
    </div>
  </nav>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  label?: string;
  page: number;
  total: number;
  totalPages: number;
}>(), { label: "分页" });

defineEmits<{
  change: [page: number];
}>();
</script>
