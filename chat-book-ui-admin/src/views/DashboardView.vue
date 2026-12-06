<template>
  <section class="page-shell dashboard">
    <Teleport defer to="#workspace-actions">
      <div class="dashboard-refresh">
        <span class="meta-line" role="status">{{ refreshMessage }}</span>
        <button
          class="panel-action-button"
          :disabled="refreshing"
          type="button"
          @click="refreshWorkspace"
        >
          {{ refreshing ? "刷新中…" : failedCount ? "重试失败项" : "刷新数据" }}
        </button>
      </div>
    </Teleport>

    <div class="dashboard-overview">
      <div class="dashboard-summary" role="group" aria-label="内容指标">
        <RouterLink
          v-for="metric in metrics"
          :key="metric.label"
          class="panel dashboard-summary-item"
          :to="metric.to"
        >
          <span>{{ metric.label }} <span aria-hidden="true">↗</span></span>
          <strong>{{ metric.count == null ? "—" : formatCount(metric.count) }}</strong>
          <small v-if="metric.failed" class="meta-line">读取失败</small>
        </RouterLink>
      </div>

      <section
        class="panel dashboard-resource-summary"
        aria-labelledby="dashboard-resource-summary"
        :aria-busy="modelState === 'loading'"
      >
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-resource-summary">AI 资源</h2>
          <RouterLink class="inline-link" to="/agent-models"
            >模型配置 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="modelState === 'error'" class="form-message error" role="alert">暂时无法读取模型统计。</p>
        <p v-else-if="!modelStats" class="meta-line" role="status">正在读取模型统计…</p>
        <dl v-else class="dashboard-model-stats">
          <div v-for="stat in modelStats" :key="stat.label">
            <dt>{{ stat.label }}</dt>
            <dd>{{ formatCount(stat.value) }}</dd>
          </div>
        </dl>
      </section>
    </div>

    <div class="dashboard-content">
      <SitePageViewsPanel
        id="dashboard-traffic"
        v-model:days="trafficDays"
        :stats="trafficStats"
        :loading="trafficState === 'loading'"
        :error="trafficState === 'error'"
        @retry="trafficRequest.reload"
      />

      <div id="dashboard-resource-details" class="dashboard-token-usage">
        <ModelUsagePanel
          v-model:days="usageDays"
          :stats="usageStats"
          :loading="usageState === 'loading'"
          :failed="usageState === 'error'"
        />
      </div>

      <AgentRuntimePanel
        :snapshot="runtimeSnapshot"
        :loading="runtimeState === 'loading'"
        :failed="runtimeState === 'error'"
      />

      <section class="panel dashboard-status" aria-labelledby="dashboard-status">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-status">内容状态</h2>
        </div>
        <div class="dashboard-distributions">
          <section v-for="group in distributions" :key="group.label">
            <div class="dashboard-distribution-heading">
              <h3>{{ group.label }}</h3>
              <RouterLink class="inline-link" :to="group.to"
                >{{ group.linkLabel }} <span aria-hidden="true">→</span></RouterLink
              >
            </div>
            <p v-if="group.failed" class="meta-line" role="alert">读取失败</p>
            <p v-else-if="!group.rows.length" class="meta-line" role="status">正在读取…</p>
            <p v-else-if="!group.total" class="meta-line">暂无{{ group.label }}</p>
            <ul v-else class="dashboard-bars">
              <li v-for="row in group.rows" :key="row.label">
                <RouterLink :to="row.to" class="dashboard-bar-row" :class="row.tone">
                  <span>{{ row.label }}</span>
                  <span class="dashboard-bar-track" aria-hidden="true">
                    <span :style="{ width: ratio(row.count, group.total) + '%' }"></span>
                  </span>
                  <strong>{{ formatCount(row.count) }}</strong>
                  <small>{{ formatShare(row.count, group.total) }}</small>
                </RouterLink>
              </li>
            </ul>
          </section>
        </div>
      </section>
    </div>

    <div class="dashboard-lists">
      <section class="panel dashboard-articles" aria-labelledby="dashboard-review">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-review">待审核</h2>
          <RouterLink class="inline-link" to="/articles/review"
            >投稿审核 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="reviewState === 'error'" class="form-message error" role="alert">暂时无法读取待审文章。</p>
        <p v-else-if="!reviewPage" class="meta-line" role="status">正在读取待审文章…</p>
        <p v-else-if="!reviewPage.list.length" class="dashboard-activity-empty">
          当前没有待审核的文章。
        </p>
        <div v-else class="workspace-rows">
          <RouterLink
            v-for="article in reviewPage.list"
            :key="article.id"
            class="workspace-row"
            :to="{ path: '/articles/review', query: { focus: article.id } }"
          >
            <span
              ><strong :title="article.title">{{ article.title }}</strong
              ><small>{{ article.userName }} · {{ article.createdAt }}</small></span
            >
            <span aria-hidden="true">→</span>
          </RouterLink>
        </div>
      </section>

      <section class="panel dashboard-articles" aria-labelledby="dashboard-recent">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-recent">近期公开文章</h2>
          <RouterLink class="inline-link" :to="publicArticlesLink">
            查看公开文章 <span aria-hidden="true">→</span>
          </RouterLink>
        </div>
        <p v-if="publicState === 'error'" class="form-message error" role="alert">
          暂时无法读取公开文章。
        </p>
        <p v-else-if="!publicPage" class="meta-line" role="status">正在读取公开文章…</p>
        <p v-else-if="!publicPage.list.length" class="dashboard-activity-empty">
          暂无公开文章。
        </p>
        <div v-else class="workspace-rows">
          <RouterLink
            v-for="article in publicPage.list"
            :key="article.id"
            class="workspace-row"
            :to="{ path: '/articles/content', query: { articleId: article.id } }"
          >
            <span
              ><strong :title="article.title">{{ article.title }}</strong
              ><small>{{ article.userName }} · {{ article.createTime }}</small></span
            >
            <span aria-hidden="true">→</span>
          </RouterLink>
        </div>
      </section>

      <section class="panel" aria-labelledby="dashboard-audit">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-audit">最近的账号操作</h2>
          <RouterLink class="inline-link" to="/users/audit"
            >账号操作日志 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="auditState === 'error'" class="form-message error" role="alert">暂时无法读取账号操作。</p>
        <p v-else-if="!auditPage" class="meta-line" role="status">正在读取操作记录…</p>
        <p v-else-if="!auditPage.list.length" class="dashboard-activity-empty">
          暂无账号操作记录。
        </p>
        <ul v-else class="workspace-rows">
          <li v-for="log in auditPage.list" :key="log.id" class="workspace-row">
            <span>
              <strong>{{ auditActionLabels[log.action] || log.action }}</strong>
              <small
                >{{ log.operatorName || "未知操作人"
                }}<template v-if="log.targetId != null"> · UID {{ log.targetId }}</template></small
              >
            </span>
            <span class="meta-line">{{ log.createTime }}</span>
          </li>
        </ul>
      </section>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import AgentRuntimePanel from "@/components/dashboard/AgentRuntimePanel.vue";
import ModelUsagePanel from "@/components/dashboard/ModelUsagePanel.vue";
import SitePageViewsPanel from "@/components/dashboard/SitePageViewsPanel.vue";
import { useDashboardRequest } from "@/components/dashboard/useDashboardRequest";
import {
  articleStatusMap,
  articleVisibilityFilters,
  articleVisibilityQuery,
  auditActionLabels,
} from "@/data/admin-config";
import {
  getAdminOperationLogsPage,
  getAgentRuntime,
  getContentArticlesPage,
  getInteractionReviewStats,
  getModelUsage,
  getReviewArticlesPage,
  getSitePageViewStats,
  getUsersPage,
  requestModelDirectory,
} from "@/services/admin-api";
import { available, type ModelDirectory } from "./model-directory/model-directory";

const route = useRoute();
const router = useRouter();
const trafficDays = ref<7 | 30>(7);
const usageDays = computed({
  get: () => (route.query.usageDays === "30" ? 30 : 7),
  set: (period: 7 | 30) => {
    void router.push({
      query: { ...route.query, usageDays: period === 7 ? undefined : period },
      hash: route.hash,
    });
  },
});

const publicArticlesLink = {
  path: "/articles/content",
  query: articleVisibilityQuery(articleVisibilityFilters.public),
};
const publicRequest = useDashboardRequest((signal) =>
  getContentArticlesPage({ ...articleVisibilityFilters.public, pageSize: 3 }, signal)
);
const moderatedRequest = useDashboardRequest((signal) =>
  getContentArticlesPage({ ...articleVisibilityFilters.moderated, pageSize: 1 }, signal)
);
const withdrawnRequest = useDashboardRequest((signal) =>
  getContentArticlesPage({ ...articleVisibilityFilters.withdrawn, pageSize: 1 }, signal)
);
const draftRequest = useDashboardRequest(() => getContentArticlesPage({ pageSize: 1, status: 0 }));
const deletedRequest = useDashboardRequest(() => getContentArticlesPage({ pageSize: 1, status: -1 }));
const commentRequest = useDashboardRequest(getInteractionReviewStats);
const reviewRequest = useDashboardRequest(() => getReviewArticlesPage({ page: 1, size: 3 }));
const auditRequest = useDashboardRequest(() =>
  getAdminOperationLogsPage({ page: 1, size: 3, targetType: "USER" })
);
const accountRequest = useDashboardRequest(async () => (await getUsersPage({ page: 1, size: 1 })).total);
const modelRequest = useDashboardRequest(() => requestModelDirectory<ModelDirectory>());
const trafficRequest = useDashboardRequest((signal) => getSitePageViewStats(trafficDays.value, signal));
const usageRequest = useDashboardRequest((signal) => getModelUsage(usageDays.value, signal));
const runtimeRequest = useDashboardRequest(getAgentRuntime);
const { data: publicPage, state: publicState } = publicRequest;
const { data: commentStats, state: commentState } = commentRequest;
const { data: reviewPage, state: reviewState } = reviewRequest;
const { data: auditPage, state: auditState } = auditRequest;
const { data: accountCount, state: accountState } = accountRequest;
const { data: modelDirectory, state: modelState } = modelRequest;
const { data: trafficStats, state: trafficState } = trafficRequest;
const { data: usageStats, state: usageState } = usageRequest;
const { data: runtimeSnapshot, state: runtimeState } = runtimeRequest;
const articleRequests = [
  publicRequest,
  moderatedRequest,
  withdrawnRequest,
  draftRequest,
  deletedRequest,
  reviewRequest,
];
const requests = [
  ...articleRequests,
  commentRequest,
  auditRequest,
  accountRequest,
  modelRequest,
  trafficRequest,
  usageRequest,
  runtimeRequest,
];

const refreshing = computed(() => requests.some(({ state }) => state.value === "loading"));
const failedRequests = computed(() => requests.filter(({ state }) => state.value === "error"));
const failedCount = computed(() => failedRequests.value.length);
const updatedAt = ref("");
const countFormat = new Intl.NumberFormat("zh-CN");
const shareFormat = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 });
const timeFormat = new Intl.DateTimeFormat("zh-CN", { hour: "2-digit", minute: "2-digit" });
const refreshMessage = computed(() => {
  if (refreshing.value) return "";
  if (failedCount.value === requests.length) return "数据刷新失败";
  if (failedCount.value) return `部分数据已更新，${failedCount.value} 项读取失败`;
  return updatedAt.value ? `${updatedAt.value} 已更新` : "";
});

const metrics = computed(() => [
  {
    label: "公开文章",
    count: publicPage.value?.total,
    failed: publicState.value === "error",
    to: publicArticlesLink,
  },
  {
    label: "待审核文章",
    count: reviewPage.value?.total,
    failed: reviewState.value === "error",
    to: "/articles/review",
  },
  {
    label: "评论总数",
    count: commentStats.value?.totalCount,
    failed: commentState.value === "error",
    to: "/interactions",
  },
  { label: "平台账号", count: accountCount.value, failed: accountState.value === "error", to: "/users" },
]);

const modelStats = computed(() => {
  const directory = modelDirectory.value;
  if (!directory) return;
  const { models } = directory;
  return [
    { label: "模型总数", value: models.length },
    { label: "已启用", value: models.filter((model) => model.enabled).length },
    { label: "配置可用", value: models.filter((model) => available(model, directory)).length },
  ];
});

const articleRows = computed(() => {
  const visible = publicPage.value?.total;
  const moderated = moderatedRequest.data.value?.total;
  const withdrawn = withdrawnRequest.data.value?.total;
  const draft = draftRequest.data.value?.total;
  const deleted = deletedRequest.data.value?.total;
  const pending = reviewPage.value?.total;
  if (visible == null || moderated == null || withdrawn == null || draft == null || deleted == null || pending == null) {
    return [];
  }
  return [
    { label: articleVisibilityFilters.public.label, count: visible, tone: "is-primary", to: publicArticlesLink },
    {
      label: articleVisibilityFilters.moderated.label,
      count: moderated,
      tone: "is-warn",
      to: { path: "/articles/content", query: articleVisibilityQuery(articleVisibilityFilters.moderated) },
    },
    {
      label: articleVisibilityFilters.withdrawn.label,
      count: withdrawn,
      tone: "is-muted",
      to: { path: "/articles/content", query: articleVisibilityQuery(articleVisibilityFilters.withdrawn) },
    },
    { label: articleStatusMap[1], count: pending, tone: "is-warn", to: "/articles/review" },
    { label: articleStatusMap[0], count: draft, tone: "is-muted", to: { path: "/articles/content", query: { status: 0 } } },
    { label: articleStatusMap[-1], count: deleted, tone: "is-removed", to: { path: "/articles/content", query: { status: -1 } } },
  ];
});
const articleTotal = computed(() => articleRows.value.reduce((total, row) => total + row.count, 0));

const commentRows = computed(() => {
  if (!commentStats.value) return [];
  const { normalCount, hiddenCount, deletedCount } = commentStats.value;
  return [
    { status: 0, label: "正常", count: normalCount, tone: "is-primary" },
    { status: 2, label: "已屏蔽", count: hiddenCount, tone: "is-warn" },
    { status: 1, label: "已删除", count: deletedCount, tone: "is-removed" },
  ].map((row) => ({ ...row, to: { path: "/interactions", query: { status: row.status } } }));
});
const commentTotal = computed(() => commentRows.value.reduce((total, row) => total + row.count, 0));

const distributions = computed(() => [
  {
    label: "文章",
    linkLabel: "文章管理",
    to: "/articles/content",
    rows: articleRows.value,
    total: articleTotal.value,
    failed: articleRequests.some(({ state }) => state.value === "error"),
  },
  {
    label: "评论",
    linkLabel: "评论管理",
    to: "/interactions",
    rows: commentRows.value,
    total: commentTotal.value,
    failed: commentState.value === "error",
  },
]);

function ratio(count: number, total: number) {
  return total > 0 ? (count / total) * 100 : 0;
}

function formatCount(value: number) {
  return countFormat.format(value);
}

function formatShare(count: number, total: number) {
  return shareFormat.format(total > 0 ? count / total : 0);
}

function refreshWorkspace() {
  if (refreshing.value) return;
  const targets = failedCount.value ? failedRequests.value : requests;
  for (const request of targets) void request.reload();
}

watch(refreshing, (busy) => {
  if (!busy && !failedCount.value) updatedAt.value = timeFormat.format(Date.now());
});
watch(trafficDays, trafficRequest.reload);
watch(usageDays, usageRequest.reload);
onMounted(refreshWorkspace);
</script>

<style scoped>
.dashboard-model-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.dashboard-model-stats > div {
  min-width: 0;
}

.dashboard-model-stats dt {
  color: var(--cb-text-secondary);
  font-size: 0.75rem;
}

.dashboard-model-stats dd {
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
  font-size: clamp(1.25rem, 2.4cqw, 1.75rem);
  font-weight: 650;
  overflow-wrap: anywhere;
}
</style>
