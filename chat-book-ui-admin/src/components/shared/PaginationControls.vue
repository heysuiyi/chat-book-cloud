<template>
  <nav v-if="total > 0 && (totalPages > 1 || page > 1)" class="pagination-bar" :aria-label="label">
    <p class="text-cb-text-secondary text-sm" role="status">
      第 {{ page }} / {{ totalPages }} 页，共 {{ total }} 条
    </p>

    <div class="pagination-actions">
      <button
        class="pagination-button"
        :disabled="page <= 1"
        type="button"
        @click="changePage(Math.min(page - 1, totalPages))"
      >
        上一页
      </button>
      <select
        v-if="totalPages > 1 && totalPages <= dropdownLimit"
        class="pagination-page"
        aria-label="选择页码"
        :value="page"
        @change="selectPage"
      >
        <option v-for="pageNumber in totalPages" :key="pageNumber" :value="pageNumber">
          第 {{ pageNumber }} 页
        </option>
      </select>
      <form
        v-else-if="totalPages > dropdownLimit"
        class="pagination-jump"
        @submit.prevent="jumpToPage"
      >
        <input
          ref="pageInput"
          class="pagination-page"
          type="number"
          inputmode="numeric"
          min="1"
          :max="totalPages"
          :value="page"
          step="1"
          required
          aria-label="目标页码"
        />
        <button class="pagination-button" type="submit">跳转</button>
      </form>
      <button
        class="pagination-button"
        :disabled="page >= totalPages"
        type="button"
        @click="changePage(page + 1)"
      >
        下一页
      </button>
    </div>
  </nav>
</template>

<script setup lang="ts">
import { ref } from "vue";

const props = withDefaults(
  defineProps<{
    label?: string;
    page: number;
    total: number;
    totalPages: number;
  }>(),
  { label: "分页" }
);

const emit = defineEmits<{
  change: [page: number];
}>();

const dropdownLimit = 100;
const pageInput = ref<HTMLInputElement>();

function selectPage(event: Event) {
  const select = event.target as HTMLSelectElement;
  const nextPage = Number(select.value);
  select.value = String(props.page);
  changePage(nextPage);
}

function jumpToPage() {
  changePage(pageInput.value?.valueAsNumber ?? NaN);
}

function changePage(nextPage: number) {
  if (
    Number.isInteger(nextPage) &&
    nextPage >= 1 &&
    nextPage <= props.totalPages &&
    nextPage !== props.page
  ) {
    emit("change", nextPage);
  }
}
</script>

<style scoped>
.pagination-page {
  min-height: 44px;
  max-width: 100%;
  padding: 6px 10px;
  border: 1px solid var(--cb-border-subtle);
  border-radius: var(--cb-radius-base);
  background: var(--cb-control-surface);
  color: var(--cb-text-primary);
  font-size: 0.875rem;
}

.pagination-jump {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.pagination-jump input {
  width: 5.5rem;
}
</style>
