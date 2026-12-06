<template>
  <div
    ref="region"
    class="table-wrap"
    role="region"
    :aria-label="label"
    :aria-describedby="scrollHint ? hintId : undefined"
    :tabindex="scrollHint ? 0 : undefined"
  >
    <slot />
    <span v-if="scrollHint" :id="hintId" class="sr-only">{{ scrollHint }}</span>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useId } from "vue";

defineProps<{ label: string }>();

const region = ref<HTMLDivElement | null>(null);
const horizontalOverflow = ref(false);
const verticalOverflow = ref(false);
const scrollHint = computed(() => {
  if (horizontalOverflow.value && verticalOverflow.value) return "使用方向键滚动表格。";
  if (horizontalOverflow.value) return "使用左右方向键横向滚动表格。";
  if (verticalOverflow.value) return "使用上下方向键纵向滚动表格。";
  return "";
});
const hintId = useId();
let observer: ResizeObserver | undefined;

onMounted(() => {
  const element = region.value;
  const table = element?.querySelector("table");
  if (!element || !table) return;

  const measureOverflow = () => {
    horizontalOverflow.value = element.scrollWidth > element.clientWidth;
    verticalOverflow.value = element.scrollHeight > element.clientHeight;
  };

  measureOverflow();
  observer = new ResizeObserver(measureOverflow);
  observer.observe(element);
  observer.observe(table);
});

onBeforeUnmount(() => observer?.disconnect());
</script>
