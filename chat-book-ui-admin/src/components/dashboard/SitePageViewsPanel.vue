<template>
  <section class="panel site-views" aria-labelledby="site-views-heading" :aria-busy="loading">
    <div class="dashboard-panel-heading">
      <div>
        <h2 id="site-views-heading">网站流量</h2>
        <p class="meta-line">北京时间</p>
      </div>
      <div class="site-view-periods" role="group" aria-label="流量统计周期">
        <button
          v-for="period in periods"
          :key="period"
          class="panel-action-button"
          type="button"
          :aria-pressed="days === period"
          @click="days = period"
        >
          近 {{ period }} 天
        </button>
      </div>
    </div>

    <p v-if="error" class="form-message error" role="alert">
      暂时无法读取流量数据。
      <button class="inline-link" type="button" @click="loadStats">重试</button>
    </p>
    <p v-else-if="!stats" class="dashboard-chart-empty" role="status">正在读取流量数据…</p>

    <template v-else>
      <div class="site-view-grid">
        <div class="site-view-trend">
          <dl class="site-view-metrics">
            <div>
              <dt>今日 PV</dt>
              <dd>{{ format(stats.today) }}</dd>
            </div>
            <div>
              <dt>今日 UV</dt>
              <dd>{{ formatCount(stats.todayUniqueVisitors) }}</dd>
            </div>
            <div>
              <dt>近 {{ days }} 天 PV</dt>
              <dd>{{ format(stats.total) }}</dd>
            </div>
            <div>
              <dt>近 {{ days }} 天 UV</dt>
              <dd>{{ formatCount(stats.uniqueVisitors) }}</dd>
            </div>
          </dl>
          <div class="site-view-chart-heading">
            <div class="site-view-selection" aria-live="polite">
              <template v-if="selectedDay"
                >{{ shortDate(selectedDay.date) }} · {{ format(selectedDay.value) }}
                {{ unit }}</template
              >
            </div>
            <div
              v-if="stats.uniqueVisitors != null"
              class="site-view-periods"
              role="group"
              aria-label="趋势指标"
            >
              <button
                v-for="metric in trendMetrics"
                :key="metric.id"
                type="button"
                class="panel-action-button"
                :aria-pressed="trendMetric === metric.id"
                :aria-label="metric.description"
                :title="metric.description"
                @click="trendMetric = metric.id"
              >
                {{ metric.label }}
              </button>
            </div>
          </div>
          <div
            class="site-view-chart"
            :style="{ '--site-view-days': trend.length }"
            role="group"
            :aria-label="showVisitors ? '每日独立访客' : '每日浏览量'"
          >
            <button
              v-for="day in trend"
              :key="day.date"
              type="button"
              :aria-label="`${day.date}：${format(day.value)} ${unit}`"
              :aria-pressed="selectedDate === day.date"
              :title="`${day.date}：${format(day.value)} ${unit}`"
              @click="selectedDate = day.date"
            >
              <span
                :style="{ '--site-view-bar': (day.value / maxValue) * 100 + '%' }"
                aria-hidden="true"
              ></span>
            </button>
          </div>
          <div class="site-view-date-range" aria-hidden="true">
            <span>{{ shortDate(stats.daily[0]?.date) }}</span>
            <span>{{ shortDate(stats.daily[stats.daily.length - 1]?.date) }}</span>
          </div>
        </div>

        <div class="site-view-ranking">
          <h3>页面排行</h3>
          <p v-if="!stats.pages.length" class="dashboard-activity-empty">
            这个周期还没有采集到浏览记录。
          </p>
          <ol v-else>
            <li v-for="page in stats.pages" :key="page.page">
              <span>{{ pageLabels[page.page] ?? page.page }}</span>
              <strong>{{ format(page.views) }}</strong>
              <span class="dashboard-bar-track" aria-hidden="true">
                <span
                  :style="{ width: (page.views / Math.max(1, stats.pages[0].views)) * 100 + '%' }"
                ></span>
              </span>
            </li>
          </ol>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { getSitePageViewStats } from "@/services/admin-api";
import type { SitePageViewStats } from "@/types/admin";

const props = defineProps<{ refreshKey: number }>();
const periods = [7, 30] as const;
const days = ref<(typeof periods)[number]>(7);
const stats = ref<SitePageViewStats>();
const trendMetrics = [
  { id: "views", label: "PV", description: "PV · 页面打开次数" },
  { id: "uniqueVisitors", label: "UV", description: "UV · 按浏览器去重的访客数" },
] as const;
const trendMetric = ref<(typeof trendMetrics)[number]["id"]>("views");
const selectedDate = ref("");
const loading = ref(false);
const error = ref(false);
const format = new Intl.NumberFormat("zh-CN").format;

const pageLabels: Record<string, string> = {
  Home: "首页",
  CategoryArticles: "分类页",
  Learn: "学习",
  Practice: "实战",
  Backend: "后端",
  Frontend: "前端",
  Mysql: "MySQL",
  Algorithm: "算法",
  Article: "文章详情",
  Favorites: "收藏",
  Message: "消息",
  History: "浏览历史",
  PublicProfile: "用户主页",
  Profile: "个人主页",
  ProfileEdit: "编辑资料",
  Chat: "聊天",
  UserSearch: "查找用户",
  ChatPublicProfile: "聊天用户资料",
  CreativeHome: "创作中心",
  Content: "文章管理",
  Drafts: "草稿箱",
  AgentModels: "模型设置",
  AgentStudio: "AI 创作",
  Write: "写文章",
  Edit: "编辑文章",
  Login: "登录",
};

const showVisitors = computed(
  () => trendMetric.value === "uniqueVisitors" && stats.value?.uniqueVisitors != null
);
const unit = computed(() => (showVisitors.value ? "位访客" : "次浏览"));
const trend = computed(
  () =>
    stats.value?.daily.map((day) => ({
      date: day.date,
      value: showVisitors.value ? (day.uniqueVisitors ?? 0) : day.views,
    })) ?? []
);
const maxValue = computed(() => Math.max(1, ...trend.value.map((day) => day.value)));
const selectedDay = computed(() => trend.value.find((day) => day.date === selectedDate.value));
let requestId = 0;

function formatCount(value?: number) {
  return value == null ? "—" : format(value);
}

function shortDate(date?: string) {
  if (!date) return "";
  const [, month, day] = date.split("-");
  return `${Number(month)} 月 ${Number(day)} 日`;
}

async function loadStats() {
  const request = ++requestId;
  loading.value = true;
  error.value = false;
  stats.value = undefined;
  try {
    const result = await getSitePageViewStats(days.value);
    if (request !== requestId) return;
    stats.value = result;
    selectedDate.value = result.daily[result.daily.length - 1]?.date ?? "";
  } catch {
    if (request === requestId) error.value = true;
  } finally {
    if (request === requestId) loading.value = false;
  }
}

watch([days, () => props.refreshKey], loadStats, { immediate: true });
</script>
