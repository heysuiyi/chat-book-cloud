<template>
  <section class="page-shell dashboard">
    <Teleport defer to="#workspace-actions">
      <div class="dashboard-refresh">
        <span v-if="updatedAt" class="meta-line" role="status">{{ updatedAt }} {{ hasErrors ? "部分数据已更新" : "已更新" }}</span>
        <button class="panel-action-button" :disabled="loading" type="button" @click="loadDashboard()">
          {{ loading ? "刷新中…" : "刷新数据" }}
        </button>
      </div>
    </Teleport>

    <div class="dashboard-metrics" role="group" aria-label="关键指标">
      <RouterLink v-for="metric in metrics" :key="metric.label" class="panel dashboard-metric" :to="metric.to">
        <span class="dashboard-metric-label">{{ metric.label }}<span aria-hidden="true">↗</span></span>
        <strong>{{ metric.value == null ? "—" : formatCount(metric.value) }}</strong>
        <small v-if="metric.failed">读取失败</small>
      </RouterLink>
    </div>

    <div class="dashboard-grid">
      <SitePageViewsPanel :refresh-key="pageViewRefreshKey" />
      <section class="panel" aria-labelledby="dashboard-review">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-review">待审核</h2>
          <RouterLink class="inline-link" to="/articles/review">进入审核 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <p v-if="errors.queue" class="form-message error" role="alert">暂时无法读取待审文章。</p>
        <p v-else-if="!reviewPage" class="meta-line" role="status">正在读取待审文章…</p>
        <p v-else-if="!reviewPage.list.length" class="dashboard-activity-empty">当前没有待审核的文章。</p>
        <div v-else class="workspace-rows">
          <RouterLink
            v-for="article in reviewPage.list"
            :key="article.id"
            class="workspace-row"
            :to="{ path: '/articles/review', query: { focus: article.id } }"
          >
            <span><strong>{{ article.title }}</strong><small>{{ article.userName }} · {{ article.createdAt }}</small></span>
            <span aria-hidden="true">→</span>
          </RouterLink>
        </div>
      </section>
    </div>

    <div class="dashboard-grid">
      <section class="panel" aria-labelledby="dashboard-status">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-status">内容状态</h2>
        </div>
        <div class="dashboard-distributions">
          <section v-for="group in distributions" :key="group.label">
            <h3>{{ group.label }}</h3>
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
      <section class="panel" aria-labelledby="dashboard-audit">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-audit">最近的账号操作</h2>
          <RouterLink class="inline-link" to="/users/audit">查看全部记录 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <p v-if="errors.audit" class="form-message error" role="alert">暂时无法读取账号操作。</p>
        <p v-else-if="!auditPage" class="meta-line" role="status">正在读取操作记录…</p>
        <p v-else-if="!auditPage.list.length" class="dashboard-activity-empty">暂无账号操作记录。</p>
        <ul v-else class="workspace-rows">
          <li v-for="log in auditPage.list" :key="log.id" class="workspace-row">
            <span>
              <strong>{{ auditActionLabels[log.action] || log.action }}</strong>
              <small>{{ log.operatorName || "未知操作人" }}<template v-if="log.targetId != null"> · UID {{ log.targetId }}</template></small>
            </span>
            <span class="meta-line">{{ log.createTime }}</span>
          </li>
        </ul>
      </section>
    </div>

    <section class="panel" aria-labelledby="dashboard-model-channels">
      <div class="dashboard-panel-heading">
        <h2 id="dashboard-model-channels">模型渠道</h2>
        <RouterLink class="inline-link" to="/dashboard/model-channels">查看渠道数据 <span aria-hidden="true">→</span></RouterLink>
      </div>
      <p v-if="errors.channels" class="form-message error" role="alert">暂时无法读取模型渠道。</p>
      <p v-else-if="!channelRows" class="meta-line" role="status">正在读取模型渠道…</p>
      <ModelChannelSummary v-else :rows="channelRows" />
    </section>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { RouterLink } from "vue-router";
import ModelChannelSummary from "@/components/dashboard/ModelChannelSummary.vue";
import SitePageViewsPanel from "@/components/dashboard/SitePageViewsPanel.vue";
import { articleStatusMap, auditActionLabels } from "@/data/admin-config";
import {
  getAdminOperationLogsPage,
  getContentArticlesPage,
  getInteractionReviewStats,
  getReviewArticlesPage,
  getUsersPage,
  requestModelDirectory,
} from "@/services/admin-api";
import type { AdminOperationLog, InteractionReviewStats, PaginatedResult, ReviewArticle } from "@/types/admin";
import { getChannelRows, type ChannelRow } from "./model-directory/model-channel-stats";
import type { ModelDirectory } from "./model-directory/model-directory";

const reviewPage = ref<PaginatedResult<ReviewArticle>>();
const auditPage = ref<PaginatedResult<AdminOperationLog>>();
const commentStats = ref<InteractionReviewStats>();
const accountCount = ref<number>();
const articleCounts = ref<{ published: number; draft: number; deleted: number }>();
const channelRows = ref<ChannelRow[]>();
const errors = reactive({ articles: false, comments: false, accounts: false, queue: false, audit: false, channels: false });
const loading = ref(false);
const pageViewRefreshKey = ref(0);
const updatedAt = ref("");
const hasErrors = computed(() => Object.values(errors).some(Boolean));
const countFormat = new Intl.NumberFormat("zh-CN");
const shareFormat = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 });
const timeFormat = new Intl.DateTimeFormat("zh-CN", { hour: "2-digit", minute: "2-digit" });

const articleRows = computed(() => {
  if (!articleCounts.value || !reviewPage.value) return [];
  const { published, draft, deleted } = articleCounts.value;
  return [
    { status: 2, count: published, tone: "is-primary" },
    { status: 1, count: reviewPage.value.total, tone: "is-warn" },
    { status: 0, count: draft, tone: "is-muted" },
    { status: -1, count: deleted, tone: "is-removed" },
  ].map((row) => ({
    ...row,
    label: articleStatusMap[row.status],
    to: row.status === 1 ? { path: "/articles/review" } : { path: "/articles/content", query: { status: row.status } },
  }));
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
  { label: "文章", rows: articleRows.value, total: articleTotal.value, failed: errors.articles || errors.queue },
  { label: "评论", rows: commentRows.value, total: commentTotal.value, failed: errors.comments },
]);

const metrics = computed(() => [
  { label: "已发布文章", value: articleCounts.value?.published, failed: errors.articles, to: { path: "/articles/content", query: { status: 2 } } },
  { label: "待审核文章", value: reviewPage.value?.total, failed: errors.queue, to: { path: "/articles/review" } },
  { label: "评论总数", value: commentStats.value?.totalCount, failed: errors.comments, to: { path: "/interactions" } },
  { label: "平台账号", value: accountCount.value, failed: errors.accounts, to: { path: "/users" } },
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

async function getArticleCounts() {
  const [published, draft, deleted] = await Promise.all(
    [2, 0, -1].map((status) => getContentArticlesPage({ pageSize: 1, status })),
  );
  return { published: published.total, draft: draft.total, deleted: deleted.total };
}

async function loadSection<T>(section: keyof typeof errors, request: Promise<T>, apply: (data: T) => void) {
  try {
    apply(await request);
  } catch {
    errors[section] = true;
  }
}

async function loadDashboard(refreshPageViews = true) {
  if (loading.value) return;
  if (refreshPageViews) pageViewRefreshKey.value++;
  loading.value = true;
  updatedAt.value = "";
  Object.assign(errors, { articles: false, comments: false, accounts: false, queue: false, audit: false, channels: false });
  reviewPage.value = undefined;
  auditPage.value = undefined;
  commentStats.value = undefined;
  accountCount.value = undefined;
  articleCounts.value = undefined;
  channelRows.value = undefined;

  try {
    await Promise.all([
      loadSection("articles", getArticleCounts(), (result) => { articleCounts.value = result; }),
      loadSection("comments", getInteractionReviewStats(), (result) => { commentStats.value = result; }),
      loadSection("accounts", getUsersPage({ page: 1, size: 1 }), (result) => { accountCount.value = result.total; }),
      loadSection("queue", getReviewArticlesPage({ page: 1, size: 3 }), (result) => { reviewPage.value = result; }),
      loadSection("audit", getAdminOperationLogsPage({ page: 1, size: 3, targetType: "USER" }), (result) => { auditPage.value = result; }),
      loadSection("channels", requestModelDirectory<ModelDirectory>(), (result) => { channelRows.value = getChannelRows(result); }),
    ]);

    if (reviewPage.value || auditPage.value || commentStats.value || accountCount.value != null || articleCounts.value || channelRows.value) {
      updatedAt.value = timeFormat.format(Date.now());
    }
  } finally {
    loading.value = false;
  }
}

onMounted(() => loadDashboard(false));
</script>
