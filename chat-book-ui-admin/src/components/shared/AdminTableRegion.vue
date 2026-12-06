<template>
  <div
    ref="region"
    class="table-wrap"
    role="region"
    :aria-label="label"
    :aria-describedby="hasOverflow ? hintId : undefined"
    :tabindex="hasOverflow ? 0 : undefined"
  >
    <slot />
    <span v-if="hasOverflow" :id="hintId" class="sr-only">使用左右方向键横向滚动表格。</span>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from "vue";

defineProps<{ label: string }>();

const region = ref<HTMLDivElement | null>(null);
const hasOverflow = ref(false);
const hintId = useId();
let observer: ResizeObserver | undefined;

onMounted(() => {
  const element = region.value;
  const table = element?.querySelector("table");
  if (!element || !table) return;

  const measureOverflow = () => {
    hasOverflow.value = element.scrollWidth > element.clientWidth;
  };

  measureOverflow();
  observer = new ResizeObserver(measureOverflow);
  observer.observe(element);
  observer.observe(table);
});

onBeforeUnmount(() => observer?.disconnect());
</script>
