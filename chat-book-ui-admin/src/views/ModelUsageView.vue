<template>
  <section class="page-shell" aria-labelledby="workspace-page-title">
    <Teleport defer to="#workspace-actions">
      <button class="panel-action-button" type="button" :disabled="loading" @click="refreshKey++">
        {{ loading ? "刷新中…" : "刷新数据" }}
      </button>
    </Teleport>

    <div class="usage-controls" aria-label="用量筛选" role="group">
      <div class="site-view-periods" role="group" aria-label="用量统计周期">
        <button
          v-for="period in periods"
          :key="period.days"
          class="panel-action-button"
          type="button"
          :aria-pressed="days === period.days"
          @click="days = period.days"
        >
          {{ period.label }}
        </button>
      </div>
      <label class="field">
        <span class="sr-only">筛选厂商</span>
        <select v-model="providerId" @change="channelId = null">
          <option value="">全部厂商</option>
          <option v-for="id in providerOptions" :key="id" :value="id">
            {{ providerName(id) }}
          </option>
        </select>
      </label>
      <label class="field">
        <span class="sr-only">筛选渠道</span>
        <select v-model="channelId">
          <option :value="null">全部渠道</option>
          <option v-for="id in channelOptions" :key="id" :value="id">{{ channelName(id) }}</option>
        </select>
      </label>
      <button
        v-if="providerId || channelId != null"
        class="inline-link"
        type="button"
        @click="clearFilters"
      >
        清除筛选
      </button>
      <p class="meta-line usage-zone">北京时间</p>
    </div>

    <RequestStatePanel v-if="failed" state="error" title="用量明细读取失败" @retry="refreshKey++" />
    <RequestStatePanel v-else-if="loading" state="loading" title="正在读取用量明细…" />
    <RequestStatePanel v-else-if="!filteredRows.length"
      :title="days === 1 ? '今天暂无按小时采集的用量' : '所选范围暂无用量明细'" />
    <template v-else>
      <dl class="usage-summary" aria-label="用量概况">
        <div v-for="item in summary" :key="item.label" class="panel usage-metric">
          <dt>{{ item.label }}</dt>
          <dd>{{ item.value }}</dd>
          <small v-if="item.detail">{{ item.detail }}</small>
        </div>
      </dl>

      <ModelUsageTrend
        :title="trendMode === 'tokens' ? 'Token 用量趋势' : '调用次数趋势'"
        :buckets="overallTrend"
        :mode="trendMode"
        :hourly="days === 1"
      >
        <div class="site-view-periods" role="group" aria-label="趋势指标">
          <button
            class="panel-action-button"
            type="button"
            :aria-pressed="trendMode === 'tokens'"
            @click="trendMode = 'tokens'"
          >
            Token
          </button>
          <button
            class="panel-action-button"
            type="button"
            :aria-pressed="trendMode === 'calls'"
            @click="trendMode = 'calls'"
          >
            调用
          </button>
        </div>
      </ModelUsageTrend>

      <section v-if="activeModel" class="model-trend-section" aria-labelledby="usage-model-detail">
        <header class="dashboard-panel-heading">
          <div>
            <h2 id="usage-model-detail">
              {{ modelName(activeModel.providerId, activeModel.modelKey) }}
            </h2>
            <p class="meta-line">
              {{ providerName(activeModel.providerId) }} · {{ activeModel.modelKey }}
            </p>
          </div>
          <label class="field usage-model-select">
            <span class="sr-only">选择查看趋势的模型</span>
            <select v-model="selectedModel">
              <option value="">用量最多的模型</option>
              <option v-for="model in modelOptions" :key="model.key" :value="model.key">
                {{ modelName(model.providerId, model.modelKey) }} ·
                {{ providerName(model.providerId) }}
              </option>
            </select>
          </label>
        </header>
        <div class="model-trend-grid">
          <ModelUsageTrend
            title="完成调用"
            :buckets="modelTrend"
            mode="calls"
            :hourly="days === 1"
          />
          <ModelUsageTrend
            title="输入与输出 Token"
            :buckets="modelTrend"
            mode="tokens"
            :hourly="days === 1"
          />
        </div>
      </section>

      <section class="panel usage-breakdown" aria-labelledby="usage-detail-heading">
        <header class="dashboard-panel-heading">
          <h2 id="usage-detail-heading">用量明细</h2>
          <div class="site-view-periods" role="group" aria-label="明细维度">
            <button
              v-for="option in views"
              :key="option.id"
              class="panel-action-button"
              type="button"
              :aria-pressed="view === option.id"
              @click="view = option.id"
            >
              {{ option.label }}
            </button>
          </div>
        </header>
        <p v-if="view === 'cache'" class="meta-line">
          缓存读取和写入属于输入 Token。表中「—」表示该字段未回传。
        </p>
        <p v-if="!rows.length" class="meta-line" role="status">当前筛选条件下暂无明细。</p>
        <AdminTableRegion v-else label="用量明细表">
          <table class="data-table usage-table">
            <thead>
              <tr>
                <th scope="col">{{ view === "channels" ? "渠道" : "模型" }}</th>
                <th v-if="view === 'cache'" scope="col">渠道</th>
                <th scope="col">完成调用</th>
                <template v-if="view === 'cache'">
                  <th scope="col">缓存读取 Token</th>
                  <th scope="col">缓存写入 Token</th>
                  <th scope="col">回传调用 · 读 / 写</th>
                </template>
                <template v-else>
                  <th scope="col">输入 Token</th>
                  <th scope="col">输出 Token</th>
                  <th scope="col">总 Token</th>
                  <th scope="col">Token 回传</th>
                </template>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in rows" :key="row.key">
                <td>
                  <strong>{{
                    view === "channels"
                      ? channelName(row.channelId)
                      : modelName(row.providerId, row.modelKey)
                  }}</strong>
                  <p class="meta-line">{{ providerName(row.providerId) }}</p>
                </td>
                <td v-if="view === 'cache'">{{ channelName(row.channelId) }}</td>
                <td>{{ format(row.calls) }}</td>
                <template v-if="view === 'cache'">
                  <td>{{ tokenCount(row.cacheReadTokens, row.callsWithCacheRead) }}</td>
                  <td>{{ tokenCount(row.cacheWriteTokens, row.callsWithCacheWrite) }}</td>
                  <td>
                    {{ format(row.callsWithCacheRead) }} / {{ format(row.callsWithCacheWrite) }}
                  </td>
                </template>
                <template v-else>
                  <td>{{ tokenCount(row.inputTokens, row.callsWithUsage) }}</td>
                  <td>{{ tokenCount(row.outputTokens, row.callsWithUsage) }}</td>
                  <td>{{ tokenCount(row.inputTokens + row.outputTokens, row.callsWithUsage) }}</td>
                  <td>{{ format(row.callsWithUsage) }} / {{ format(row.calls) }}</td>
                </template>
              </tr>
            </tbody>
          </table>
        </AdminTableRegion>
      </section>
      <p v-if="data?.collectedSince" class="meta-line">
        {{ days === 1 ? "小时明细" : "明细" }}自
        {{ data.collectedSince.replace("T", " ") }} 起采集。
      </p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import ModelUsageTrend from "@/components/dashboard/ModelUsageTrend.vue";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { getModelUsageBreakdown, requestModelDirectory } from "@/services/admin-api";
import type { ModelUsageBreakdown, ModelUsageRoute, ModelUsageTotals } from "@/types/admin";
import type { ModelDirectory } from "./model-directory/model-directory";

const periods = [
  { days: 1, label: "今天 · 按小时" },
  { days: 7, label: "近 7 天" },
  { days: 30, label: "近 30 天" },
] as const;
const views = [
  { id: "models", label: "按模型" },
  { id: "channels", label: "按渠道" },
  { id: "cache", label: "缓存明细" },
] as const;
const route = useRoute();
const router = useRouter();
const days = computed({
  get: () => periods.find((period) => String(period.days) === route.query.days)?.days ?? 7,
  set: (period: (typeof periods)[number]["days"]) => {
    void router.push({ query: { ...route.query, days: period }, hash: route.hash });
  },
});
const view = ref<(typeof views)[number]["id"]>("models");
const providerId = ref("");
const channelId = ref<number | null>(null);
const refreshKey = ref(0);
const directory = ref<ModelDirectory>();
const data = ref<ModelUsageBreakdown>();
const loading = ref(false);
const failed = ref(false);
const trendMode = ref<"tokens" | "calls">("tokens");
const selectedModel = ref("");
const format = new Intl.NumberFormat("zh-CN").format;

const emptyTotals: ModelUsageTotals = {
  calls: 0,
  callsWithUsage: 0,
  inputTokens: 0,
  outputTokens: 0,
  cacheReadTokens: 0,
  cacheWriteTokens: 0,
  callsWithCacheRead: 0,
  callsWithCacheWrite: 0,
  inputHitTokens: 0,
  inputMissTokens: 0,
};
const metrics = Object.keys(emptyTotals) as (keyof ModelUsageTotals)[];
function addTotals(target: ModelUsageTotals, source: ModelUsageTotals) {
  for (const key of metrics) target[key] += source[key] ?? 0;
}

const providerOptions = computed(() => [...new Set(data.value?.rows.map((row) => row.providerId))]);
const providerRows = computed(() =>
  (data.value?.rows ?? []).filter((row) => !providerId.value || row.providerId === providerId.value)
);
const channelOptions = computed(() => [...new Set(providerRows.value.map((row) => row.channelId))]);
function matchesFilters(row: ModelUsageRoute) {
  return (
    (!providerId.value || row.providerId === providerId.value) &&
    (channelId.value == null || row.channelId === channelId.value)
  );
}
const filteredRows = computed(() => (data.value?.rows ?? []).filter(matchesFilters));
function sumUsage(rows: ModelUsageTotals[]) {
  const result = { ...emptyTotals };
  rows.forEach((row) => addTotals(result, row));
  return result;
}
const totals = computed(() => sumUsage(filteredRows.value));
const summary = computed(() => {
  const usage = totals.value;
  const coverage = (calls: number) => `回传 ${format(calls)} / ${format(usage.calls)} 次`;
  return [
    { label: "完成调用", value: format(usage.calls) },
    {
      label: "总 Token",
      value: tokenCount(usage.inputTokens + usage.outputTokens, usage.callsWithUsage),
      detail: coverage(usage.callsWithUsage),
    },
    {
      label: "缓存读取 Token",
      value: tokenCount(usage.cacheReadTokens, usage.callsWithCacheRead),
      detail: coverage(usage.callsWithCacheRead),
    },
    {
      label: "缓存写入 Token",
      value: tokenCount(usage.cacheWriteTokens, usage.callsWithCacheWrite),
      detail: coverage(usage.callsWithCacheWrite),
    },
  ];
});
type Row = ModelUsageRoute & { key: string };
const modelKeyOf = (row: ModelUsageRoute) => `${row.providerId}|${row.modelKey}`;
function groupRows(dimension: typeof view.value) {
  const groups = new Map<string, Row>();
  for (const row of filteredRows.value) {
    const model = modelKeyOf(row);
    const key =
      dimension === "models"
        ? model
        : dimension === "channels"
          ? String(row.channelId)
          : `${model}|${row.channelId}`;
    const existing = groups.get(key);
    if (existing) addTotals(existing, row);
    else groups.set(key, { ...row, key });
  }
  const tokens = (row: Row) =>
    dimension === "cache"
      ? row.cacheReadTokens + row.cacheWriteTokens
      : row.inputTokens + row.outputTokens;
  return [...groups.values()].sort(
    (left, right) => tokens(right) - tokens(left) || right.calls - left.calls
  );
}
const modelOptions = computed(() => groupRows("models"));
const rows = computed(() => (view.value === "models" ? modelOptions.value : groupRows(view.value)));
const activeModel = computed(
  () => modelOptions.value.find((row) => row.key === selectedModel.value) ?? modelOptions.value[0]
);

watch([providerId, channelId], () => {
  if (!modelOptions.value.some((model) => model.key === selectedModel.value))
    selectedModel.value = "";
});

function trendFor(model?: string) {
  return (data.value?.buckets ?? []).map(({ period, rows }) => ({
    period,
    ...sumUsage(rows.filter((row) => matchesFilters(row) && (!model || model === modelKeyOf(row)))),
  }));
}
const overallTrend = computed(() => trendFor());
const modelTrend = computed(() => trendFor(activeModel.value?.key));

function clearFilters() {
  providerId.value = "";
  channelId.value = null;
  selectedModel.value = "";
}

function tokenCount(value: number, reported: number) {
  return reported ? format(value) : "—";
}

function providerName(id: string) {
  return directory.value?.providers.find((provider) => provider.id === id)?.displayName ?? id;
}

function channelName(id: number) {
  return directory.value?.channels.find((channel) => channel.id === id)?.name ?? `渠道 #${id}`;
}

function modelName(provider: string, key: string) {
  return (
    directory.value?.models.find((model) => model.providerId === provider && model.modelKey === key)
      ?.displayName ?? key
  );
}

onMounted(async () => {
  try {
    directory.value = await requestModelDirectory<ModelDirectory>();
  } catch {
    // Historical routes remain readable by their identifiers.
  }
});

watch(
  [days, refreshKey],
  async ([period], _, onCleanup) => {
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    loading.value = true;
    failed.value = false;
    data.value = undefined;
    try {
      const result = await getModelUsageBreakdown(period, controller.signal);
      if (controller.signal.aborted) return;
      data.value = result;
      if (!providerOptions.value.includes(providerId.value)) providerId.value = "";
      if (channelId.value != null && !channelOptions.value.includes(channelId.value))
        channelId.value = null;
      if (!modelOptions.value.some((model) => model.key === selectedModel.value))
        selectedModel.value = "";
    } catch {
      if (!controller.signal.aborted) failed.value = true;
    } finally {
      if (!controller.signal.aborted) loading.value = false;
    }
  },
  { immediate: true }
);
</script>

<style scoped>
.usage-breakdown {
  gap: 12px;
}

.usage-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.usage-controls .site-view-periods {
  flex-wrap: wrap;
}

.usage-zone {
  margin-inline-start: auto;
}

.usage-controls select,
.usage-model-select select {
  min-height: 38px;
  padding-block: 6px;
}

.usage-summary,
.model-trend-grid {
  display: grid;
  gap: clamp(10px, 1.5vw, 18px);
}

.usage-summary {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}

.usage-metric.panel {
  display: grid;
  align-content: start;
  gap: 5px;
}

.usage-metric :is(dt, small) {
  color: var(--cb-text-secondary);
  font-size: 0.8rem;
}

.usage-metric dd {
  font-size: clamp(1.25rem, 2.5vw, 2rem);
  font-weight: 650;
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.model-trend-section {
  display: grid;
  min-width: 0;
  gap: 12px;
}

.model-trend-section header > div {
  min-width: 0;
  overflow-wrap: anywhere;
}

.model-trend-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

@media (width <= 780px) {
  .usage-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .model-trend-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.usage-table td {
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
</style>
