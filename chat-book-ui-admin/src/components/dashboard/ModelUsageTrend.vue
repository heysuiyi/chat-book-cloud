<template>
  <section class="panel usage-trend" :aria-label="title">
    <header class="dashboard-panel-heading">
      <h3>{{ title }}</h3>
      <slot />
    </header>
    <template v-if="points.length">
      <div v-if="mode === 'tokens'" class="trend-legend" aria-label="图例">
        <span v-for="series in tokenSeries" :key="series.id" :data-series="series.id">{{
          series.label
        }}</span>
      </div>
      <div class="trend-chart" :style="{ '--trend-bars': points.length }">
        <div class="trend-ticks" aria-hidden="true">
          <span>{{ compact(ceiling) }}</span
          ><span>{{ compact(ceiling / 2) }}</span
          ><span>0</span>
        </div>
        <div
          class="trend-plot"
          role="group"
          :aria-label="hourly ? '每小时用量' : '每日用量'"
          @mouseleave="preview = ''"
        >
          <button
            v-for="point in points"
            :key="point.period"
            type="button"
            :aria-label="pointLabel(point)"
            :aria-pressed="active?.period === point.period"
            :title="pointLabel(point)"
            @mouseenter="preview = point.period"
            @focus="preview = point.period"
            @blur="preview = ''"
            @click="selected = point.period"
          >
            <span class="trend-stack" aria-hidden="true">
              <span
                v-for="series in seriesList"
                :key="series.id"
                v-show="point[series.id] > 0"
                :data-series="series.id"
                :style="{ height: (point[series.id] / ceiling) * 100 + '%' }"
              ></span>
            </span>
          </button>
        </div>
        <div class="trend-dates" aria-hidden="true">
          <span v-for="{ period, column } in axisLabels" :key="period" :style="{ gridColumn: column }">
            {{ timeLabel(period) }}
          </span>
        </div>
      </div>
      <div v-if="active" class="trend-inspection">
        <strong>{{ active.period.replace("T", " ") }}</strong>
        <span v-if="mode === 'tokens' && active.calls && !active.callsWithUsage">未回传 Token</span>
        <template v-else>
          <span v-for="series in seriesList" :key="series.id">
            {{ series.label }} <b>{{ format(active[series.id]) }}</b>
          </span>
        </template>
      </div>
    </template>
    <p v-else class="meta-line">当前周期暂无趋势数据。</p>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { ModelUsageTotals } from "@/types/admin";

type Bucket = ModelUsageTotals & { period: string };
const props = defineProps<{
  title: string;
  buckets: Bucket[];
  mode: "tokens" | "calls";
  hourly: boolean;
}>();

const tokenSeries = [
  { id: "outputTokens", label: "输出" },
  { id: "inputMissTokens", label: "输入未命中" },
  { id: "inputHitTokens", label: "输入命中缓存" },
  { id: "unknownInputTokens", label: "输入未拆分" },
] as const;
const callSeries = [{ id: "calls", label: "完成调用" }] as const;
const selected = ref("");
const preview = ref("");
const format = new Intl.NumberFormat("zh-CN").format;
const compact = new Intl.NumberFormat("zh-CN", { notation: "compact", maximumFractionDigits: 1 })
  .format;
const seriesList = computed(() => (props.mode === "tokens" ? tokenSeries : callSeries));
const points = computed(() =>
  props.buckets.map((bucket) => ({
    ...bucket,
    unknownInputTokens: Math.max(
      0,
      bucket.inputTokens - bucket.inputHitTokens - bucket.inputMissTokens
    ),
  }))
);
const ceiling = computed(() => {
  const largest = Math.max(
    1,
    ...points.value.map((point) =>
      props.mode === "tokens" ? point.inputTokens + point.outputTokens : point.calls
    )
  );
  const step = Math.max(1, 10 ** Math.floor(Math.log10(largest / 2)));
  return Math.ceil(largest / (2 * step)) * step * 2;
});
const active = computed(
  () =>
    points.value.find((point) => point.period === (preview.value || selected.value)) ??
    [...points.value].reverse().find((point) => point.calls) ??
    points.value[points.value.length - 1]
);
const axisLabels = computed(() => {
  const length = points.value.length;
  if (!length) return [];
  return [
    ...new Set([0, Math.round((length - 1) / 3), Math.round((2 * (length - 1)) / 3), length - 1]),
  ]
    .map((index) => ({ period: points.value[index].period, column: index + 1 }));
});

function timeLabel(period: string) {
  return props.hourly ? period.slice(11, 16) : period.slice(5).replace("-", "/");
}

function pointLabel(point: (typeof points.value)[number]) {
  const label = point.period.replace("T", " ");
  if (props.mode === "tokens" && point.calls && !point.callsWithUsage)
    return `${label}，未回传 Token`;
  return `${label}，${seriesList.value.map((series) => `${series.label} ${format(point[series.id])}`).join("，")}`;
}

watch(
  () => props.buckets,
  () => {
    preview.value = "";
    selected.value = "";
  }
);
</script>

<style scoped>
.usage-trend {
  --trend-output: var(--cb-primary);
  --trend-miss: #4680a1;
  --trend-hit: #24967b;
  --trend-unknown: #8a7891;

  min-width: 0;
  gap: 12px;
}

.usage-trend h3 {
  font-size: 1rem;
}

.trend-legend,
.trend-inspection {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  color: var(--cb-text-secondary);
  font-size: 0.78rem;
}

.trend-inspection {
  min-height: 2.2rem;
  padding: 6px 10px;
  border-radius: var(--cb-radius-base);
  background: var(--cb-workspace-table-stripe);
  font-variant-numeric: tabular-nums;
}

.trend-inspection :is(strong, b) {
  color: var(--cb-text-primary);
}

.usage-trend [data-series="outputTokens"],
.usage-trend [data-series="calls"] {
  --series-color: var(--trend-output);
}
.usage-trend [data-series="inputMissTokens"] {
  --series-color: var(--trend-miss);
}
.usage-trend [data-series="inputHitTokens"] {
  --series-color: var(--trend-hit);
}
.usage-trend [data-series="unknownInputTokens"] {
  --series-color: var(--trend-unknown);
}

.trend-legend span::before {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-inline-end: 4px;
  border-radius: 2px;
  background: var(--series-color);
  content: "";
}

.trend-chart {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 5px 10px;
}

.trend-ticks {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  color: var(--cb-text-secondary);
  font-size: 0.75rem;
  text-align: end;
}

.trend-plot {
  display: grid;
  grid-template-columns: repeat(var(--trend-bars), minmax(0, 1fr));
  min-height: clamp(114px, 16vw, 205px);
  border-block: 1px solid var(--cb-border-subtle);
  background: linear-gradient(
    to bottom,
    transparent calc(50% - 0.5px),
    var(--cb-border-subtle) 50%,
    transparent calc(50% + 0.5px)
  );
}

.trend-plot button {
  position: relative;
  display: flex;
  justify-content: center;
  min-width: 0;
  border-radius: 3px 3px 0 0;
}

.trend-plot button:is(:hover, [aria-pressed="true"]) {
  background: color-mix(in srgb, var(--cb-nav-active-bg) 42%, transparent);
}

.trend-plot button:is(:hover, [aria-pressed="true"])::before {
  position: absolute;
  inset: 0 auto 0 50%;
  border-inline-start: 1px dashed var(--cb-border-subtle);
  content: "";
}

.trend-stack {
  position: relative;
  display: flex;
  width: min(72%, 36px);
  height: 100%;
  flex-direction: column-reverse;
}

.trend-stack > span {
  flex: none;
  background: var(--series-color);
}

.trend-stack > span:last-of-type {
  border-radius: 3px 3px 0 0;
}

.trend-dates {
  grid-column: 2;
  display: grid;
  grid-template-columns: repeat(var(--trend-bars), minmax(0, 1fr));
  justify-items: center;
  color: var(--cb-text-secondary);
  font-size: 0.75rem;
  white-space: nowrap;
}

</style>
