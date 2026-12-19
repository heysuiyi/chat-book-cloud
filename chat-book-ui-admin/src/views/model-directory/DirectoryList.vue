<template>
  <aside class="directory-list" :aria-label="label + '列表'">
    <div class="directory-bar">
      <h2>{{ label }} <small>{{ items.length }}</small></h2>
      <button type="button" class="directory-button" data-variant="primary" :disabled="busy" @click="emit('create')">
        <svg width="15" height="15" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M2 8h12M8 2v12"/></svg>
        新增{{ label }}
      </button>
    </div>
    <label v-if="items.length" class="directory-search">
      <span class="sr-only">搜索{{ label }}</span>
      <input v-model.trim="query" :disabled="busy" type="search" :placeholder="placeholder" />
    </label>
    <div ref="list" class="directory-items">
      <button v-for="item in filtered" :key="item.id" type="button"
        :aria-pressed="item.id === selectedId" :disabled="busy" @click="emit('select', item.id)">
        <span class="directory-bar"><strong>{{ item.title }}</strong>
          <span class="directory-status" :data-tone="item.tone">{{ item.label }}</span>
        </span>
        <span class="directory-muted">{{ item.subtitle }}</span>
      </button>
      <p v-if="!filtered.length" class="directory-muted">
        {{ items.length ? '没有匹配的' : '暂无' }}{{ label }}
      </p>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";

const props = defineProps<{
  label: string;
  placeholder: string;
  busy: boolean;
  items: { id: number; title: string; subtitle: string; label: string; tone: string; keywords?: string }[];
  selectedId?: number;
}>();
const emit = defineEmits<{ select: [id: number]; create: [] }>();
const list = ref<HTMLElement>();
const query = ref("");
const filtered = computed(() => {
  const search = query.value.toLowerCase();
  return props.items.filter((item) => [item.title, item.subtitle, item.keywords, item.label]
    .some((value) => value?.toLowerCase().includes(search)));
});

watch(() => props.selectedId, (id) => {
  if (!filtered.value.some((item) => item.id === id)) query.value = "";
});
watch([list, () => props.selectedId], () => {
  const selected = list.value?.querySelector('button[aria-pressed="true"]');
  selected?.scrollIntoView({ block: "nearest", inline: "nearest" });
}, { flush: "post" });
</script>
