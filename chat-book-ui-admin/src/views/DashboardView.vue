<template>
  <section class="page-shell dashboard">
    <header class="dashboard-header">
      <div class="workspace-intro">
        <h1>管理工作台</h1>
        <p>查看内容与社区的整体状态，处理待办事项。</p>
      </div>
      <div class="dashboard-refresh">
        <span v-if="updatedAt" class="meta-line" role="status">{{ updatedAt }} {{ hasErrors ? "部分数据已更新" : "已更新" }}</span>
        <button class="panel-action-button" :disabled="loading" type="button" @click="loadDashboard()">
          {{ loading ? "刷新中…" : "刷新数据" }}
        </button>
      </div>
    </header>

    <div class="dashboard-metrics" aria-label="关键指标">
      <RouterLink v-for="metric in metrics" :key="metric.label" class="panel dashboard-metric" :to="metric.to">
        <span class="dashboard-metric-label">{{ metric.label }}<span aria-hidden="true">↗</span></span>
        <strong>{{ metric.value == null ? "—" : formatCount(metric.value) }}</strong>
        <small>{{ metric.failed ? "读取失败" : metric.detail }}</small>
      </RouterLink>
    </div>

    <SitePageViewsPanel :refresh-key="pageViewRefreshKey" />

    <div class="dashboard-grid dashboard-charts">
      <section class="panel" aria-labelledby="dashboard-articles">
        <div class="dashboard-panel-heading">
          <div>
            <h2 id="dashboard-articles">文章状态分布</h2>
            <p class="meta-line">各状态的文章数量与占比</p>
          </div>
          <RouterLink class="inline-link" to="/articles/content">查看文章 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <p v-if="errors.articles || errors.queue" class="form-message error" role="alert">暂时无法读取文章分布。</p>
        <p v-else-if="!articleRows.length" class="dashboard-chart-empty" role="status">正在读取文章分布…</p>
        <ul v-else class="dashboard-bars">
          <li v-for="row in articleRows" :key="row.label">
            <RouterLink :to="row.to" class="dashboard-bar-row" :class="row.tone">
              <span class="dashboard-status"><span class="dashboard-dot" aria-hidden="true"></span>{{ row.label }}</span>
              <span class="dashboard-bar-track" aria-hidden="true"><span :style="{ width: ratio(row.count, articleTotal) + '%' }"></span></span>
              <strong>{{ formatCount(row.count) }}</strong>
              <small>{{ formatShare(row.count, articleTotal) }}</small>
            </RouterLink>
          </li>
        </ul>
      </section>

      <section class="panel" aria-labelledby="dashboard-comments">
        <div class="dashboard-panel-heading">
          <div>
            <h2 id="dashboard-comments">评论状态分布</h2>
            <p class="meta-line">按当前可见状态统计</p>
          </div>
          <RouterLink class="inline-link" to="/interactions">巡查评论 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <p v-if="errors.comments" class="form-message error" role="alert">暂时无法读取评论分布。</p>
        <p v-else-if="!commentStats" class="dashboard-chart-empty" role="status">正在读取评论分布…</p>
        <div v-else class="dashboard-comment-chart">
          <div class="dashboard-ring" :style="{ background: commentGradient }">
            <div class="dashboard-ring-center">
              <strong>{{ formatCount(commentStats.totalCount) }}</strong>
              <span>评论总数</span>
            </div>
          </div>
          <ul class="dashboard-legend">
            <li v-for="row in commentRows" :key="row.label">
              <RouterLink :to="row.to" class="dashboard-legend-row" :class="row.tone">
                <span class="dashboard-status"><span class="dashboard-dot" aria-hidden="true"></span>{{ row.label }}</span>
                <strong>{{ formatCount(row.count) }}</strong>
                <small>{{ formatShare(row.count, commentTotal) }}</small>
              </RouterLink>
            </li>
          </ul>
        </div>
      </section>
    </div>

    <div class="dashboard-grid dashboard-activity">
      <section class="panel" aria-labelledby="dashboard-review">
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-review">待审队列</h2>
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
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { RouterLink } from "vue-router";
import SitePageViewsPanel from "@/components/dashboard/SitePageViewsPanel.vue";
import { articleStatusMap, auditActionLabels } from "@/data/admin-config";
import {
  getAdminOperationLogsPage,
  getContentArticlesPage,
  getInteractionReviewStats,
  getReviewArticlesPage,
  getUsersPage,
} from "@/services/admin-api";
import type { AdminOperationLog, InteractionReviewStats, PaginatedResult, ReviewArticle } from "@/types/admin";

const reviewPage = ref<PaginatedResult<ReviewArticle>>();
const auditPage = ref<PaginatedResult<AdminOperationLog>>();
const commentStats = ref<InteractionReviewStats>();
const accountCount = ref<number>();
const articleCounts = ref<{ published: number; draft: number; deleted: number }>();
const errors = reactive({ articles: false, comments: false, accounts: false, queue: false, audit: false });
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

const commentGradient = computed(() => {
  if (!commentTotal.value) return "var(--dashboard-track)";
  const [normal, hidden] = commentRows.value;
  const normalEnd = ratio(normal.count, commentTotal.value);
  const hiddenEnd = ratio(normal.count + hidden.count, commentTotal.value);
  return `conic-gradient(var(--dashboard-primary) 0% ${normalEnd}%, var(--dashboard-warn) ${normalEnd}% ${hiddenEnd}%, var(--dashboard-removed) ${hiddenEnd}% 100%)`;
});

const metrics = computed(() => [
  { label: "已发布文章", value: articleCounts.value?.published, detail: "当前公开的文章", failed: errors.articles, to: { path: "/articles/content", query: { status: 2 } } },
  { label: "待审核文章", value: reviewPage.value?.total, detail: "等待处理的投稿", failed: errors.queue, to: { path: "/articles/review" } },
  { label: "评论总数", value: commentStats.value?.totalCount, detail: "包含已屏蔽和已删除", failed: errors.comments, to: { path: "/interactions" } },
  { label: "平台账号", value: accountCount.value, detail: "全部已注册账号", failed: errors.accounts, to: { path: "/users" } },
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
  Object.assign(errors, { articles: false, comments: false, accounts: false, queue: false, audit: false });
  reviewPage.value = undefined;
  auditPage.value = undefined;
  commentStats.value = undefined;
  accountCount.value = undefined;
  articleCounts.value = undefined;

  try {
    await Promise.all([
      loadSection("articles", getArticleCounts(), (result) => { articleCounts.value = result; }),
      loadSection("comments", getInteractionReviewStats(), (result) => { commentStats.value = result; }),
      loadSection("accounts", getUsersPage({ page: 1, size: 1 }), (result) => { accountCount.value = result.total; }),
      loadSection("queue", getReviewArticlesPage({ page: 1, size: 3 }), (result) => { reviewPage.value = result; }),
      loadSection("audit", getAdminOperationLogsPage({ page: 1, size: 3, targetType: "USER" }), (result) => { auditPage.value = result; }),
    ]);

    if (reviewPage.value || auditPage.value || commentStats.value || accountCount.value != null || articleCounts.value) {
      updatedAt.value = timeFormat.format(Date.now());
    }
  } finally {
    loading.value = false;
  }
}

onMounted(() => loadDashboard(false));
</script>
