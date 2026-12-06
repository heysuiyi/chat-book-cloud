<template>
  <p v-if="!rows.length" class="meta-line" role="status">暂无渠道</p>
  <ul v-else class="channel-distribution" aria-label="渠道配置状态分布">
    <li v-for="item in distribution" :key="item.state">
      <span>{{ item.label }}</span>
      <span class="channel-track" aria-hidden="true">
        <span :data-state="item.state" :style="{ width: item.count / rows.length * 100 + '%' }"></span>
      </span>
      <strong>{{ item.count }} / {{ rows.length }}</strong>
    </li>
  </ul>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { channelStates, type ChannelRow, type ChannelState } from "@/views/model-directory/model-channel-stats";

const props = defineProps<{ rows: ChannelRow[] }>();
const distribution = computed(() => {
  const counts = { ready: 0, pending: 0, disabled: 0 };
  for (const row of props.rows) counts[row.state]++;
  return (Object.keys(channelStates) as ChannelState[]).map((state) => ({
    state, label: channelStates[state].label, count: counts[state],
  }));
});
</script>

<style scoped>
.channel-distribution {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr) max-content;
  gap: 10px 12px;
  font-size: 0.875rem;
}

.channel-distribution li {
  display: grid;
  grid-column: 1 / -1;
  grid-template-columns: subgrid;
  align-items: center;
}

.channel-distribution strong {
  text-align: end;
  font-variant-numeric: tabular-nums;
}

.channel-track {
  overflow: hidden;
  height: 6px;
  border-radius: 999px;
  background: var(--cb-workspace-table-head);
}

.channel-track > span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--cb-primary);
}

.channel-track [data-state="pending"] { background: var(--cb-tag-warning-text); }
.channel-track [data-state="disabled"] { background: var(--cb-text-secondary); }
</style>
