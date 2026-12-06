<template>
  <section class="panel operations-panel" aria-labelledby="model-usage-heading" :aria-busy="loading">
    <div class="dashboard-panel-heading">
      <div>
        <h2 id="model-usage-heading">模型 Token 用量</h2>
        <p class="meta-line">北京时间 · 按模型接口回传统计</p>
      </div>
      <div class="site-view-periods usage-actions" role="group" aria-label="Token 用量操作">
        <button
          v-for="period in periods"
          :key="period"
          type="button"
          class="panel-action-button"
          :aria-pressed="days === period"
          @click="days = period"
        >近 {{ period }} 天</button>
        <RouterLink class="inline-link" :to="{ path: '/model-usage', query: { days } }">
          查看明细 <span aria-hidden="true">→</span>
        </RouterLink>
      </div>
    </div>

    <p v-if="failed" class="form-message error" role="alert">暂时无法读取模型用量。</p>
    <p v-else-if="!stats" class="meta-line" role="status">正在读取模型用量…</p>
    <p v-else-if="!stats.daily.length" class="meta-line">采集开始后，完成的模型调用会显示在这里。</p>
    <template v-else>
      <dl class="operations-metrics usage-metrics">
        <div v-for="metric in metrics" :key="metric.label">
          <dt>{{ metric.label }}</dt>
          <dd :title="metric.value == null ? undefined : format(metric.value)">
            {{ metric.value == null ? "—" : compactFormat(metric.value) }}
          </dd>
        </div>
      </dl>

      <div class="usage-chart-heading">
        <p v-if="selectedDay" class="meta-line" aria-live="polite">{{ dayLabel(selectedDay) }}</p>
        <div class="usage-legend" aria-hidden="true">
          <span>输入</span><span>输出</span>
        </div>
      </div>
      <div class="usage-chart" :style="{ '--usage-days': days }" role="group" aria-label="每日 Token 用量">
        <button
          v-for="(day, index) in stats.daily"
          :key="day.date"
          type="button"
          :style="index === 0 ? { gridColumnStart: days - stats.daily.length + 1 } : undefined"
          :aria-label="dayLabel(day)"
          :aria-pressed="day.date === selectedDate"
          :title="dayLabel(day)"
          @click="selectedDate = day.date"
        >
          <span class="usage-chart-stack" aria-hidden="true">
            <span class="usage-input" :style="{ height: day.inputTokens / maxTokens * 100 + '%' }"></span>
            <span class="usage-output" :style="{ height: day.outputTokens / maxTokens * 100 + '%' }"></span>
          </span>
        </button>
      </div>
      <div class="usage-chart-heading meta-line">
        <span>{{ stats.daily[0].date }} 至 {{ stats.daily[stats.daily.length - 1].date }}</span>
        <span>有用量回传 {{ format(total.callsWithUsage) }} / {{ format(total.calls) }} 次</span>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import { getModelUsage } from "@/services/admin-api";
import type { ModelUsageDay, ModelUsageStats } from "@/types/admin";

const props = defineProps<{ refreshKey: number }>();
const route = useRoute();
const router = useRouter();
const periods = [7, 30] as const;
const days = computed({
  get: () => (route.query.usageDays === "30" ? 30 : 7),
  set: (period: (typeof periods)[number]) => {
    void router.push({ query: { ...route.query, usageDays: period === 7 ? undefined : period }, hash: route.hash });
  },
});
const stats = ref<ModelUsageStats>();
const selectedDate = ref("");
const loading = ref(false);
const failed = ref(false);
const format = new Intl.NumberFormat("zh-CN").format;
const compactFormat = new Intl.NumberFormat("zh-CN", { notation: "compact", maximumFractionDigits: 1 }).format;

const selectedDay = computed(() => stats.value?.daily.find((day) => day.date === selectedDate.value));
const maxTokens = computed(() => Math.max(1, ...(stats.value?.daily.map((day) => day.inputTokens + day.outputTokens) ?? [])));
const total = computed(() => {
  const result = { inputTokens: 0, outputTokens: 0, calls: 0, callsWithUsage: 0 };
  for (const day of stats.value?.daily ?? []) {
    result.inputTokens += day.inputTokens;
    result.outputTokens += day.outputTokens;
    result.calls += day.calls;
    result.callsWithUsage += day.callsWithUsage;
  }
  return result;
});

const metrics = computed(() => {
  const { inputTokens, outputTokens, calls, callsWithUsage } = total.value;
  const hasUsage = !calls || callsWithUsage > 0;
  return [
    { label: "总 Token", value: hasUsage ? inputTokens + outputTokens : null },
    { label: "输入 Token", value: hasUsage ? inputTokens : null },
    { label: "输出 Token", value: hasUsage ? outputTokens : null },
    { label: "完成调用", value: calls },
  ];
});

function dayLabel(day: ModelUsageDay) {
  const date = day.date.slice(5).replace("-", "/");
  if (day.calls && !day.callsWithUsage) return `${date} · 完成 ${format(day.calls)} 次，未回传 Token`;
  return `${date} · 输入 ${format(day.inputTokens)} · 输出 ${format(day.outputTokens)}`;
}

watch([days, () => props.refreshKey], async ([period], _, onCleanup) => {
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  loading.value = true;
  failed.value = false;
  stats.value = undefined;
  try {
    const result = await getModelUsage(period, controller.signal);
    if (controller.signal.aborted) return;
    stats.value = result;
    selectedDate.value = result.daily[result.daily.length - 1]?.date ?? "";
  } catch {
    if (!controller.signal.aborted) failed.value = true;
  } finally {
    if (!controller.signal.aborted) loading.value = false;
  }
}, { immediate: true });
</script>

<style scoped>
.usage-actions {
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
</style>
