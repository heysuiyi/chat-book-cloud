<template>
  <section class="page-shell dashboard">
    <Teleport defer to="#workspace-actions">
      <div class="dashboard-refresh">
        <span v-if="updatedAt" class="meta-line" role="status">
          {{ updatedAt }} {{ hasErrors ? "部分数据已更新" : "已更新" }}
        </span>
        <button
          class="panel-action-button"
          :disabled="loading || modelLoading"
          type="button"
          @click="refreshWorkspace"
        >
          {{ loading ? "刷新中…" : "刷新数据" }}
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
        :aria-busy="modelLoading"
      >
        <div class="dashboard-panel-heading">
          <h2 id="dashboard-resource-summary">AI 资源</h2>
          <RouterLink class="inline-link" to="/agent-models"
            >进入模型管理 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="modelFailed" class="form-message error" role="alert">暂时无法读取模型统计。</p>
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
      <SitePageViewsPanel :refresh-key="refreshKey" />

      <div id="dashboard-resource-details" ref="resourceDetails" class="dashboard-token-usage">
        <ModelUsagePanel :refresh-key="refreshKey" />
      </div>

      <AgentRuntimePanel :refresh-key="refreshKey" />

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
            >进入审核 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="errors.queue" class="form-message error" role="alert">暂时无法读取待审文章。</p>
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
          <h2 id="dashboard-recent">近期文章</h2>
          <RouterLink class="inline-link" :to="{ path: '/articles/content', query: { status: 2 } }">
            查看已发布 <span aria-hidden="true">→</span>
          </RouterLink>
        </div>
        <p v-if="errors.articles" class="form-message error" role="alert">
          暂时无法读取已发布文章。
        </p>
        <p v-else-if="!articleCounts" class="meta-line" role="status">正在读取已发布文章…</p>
        <p v-else-if="!articleCounts.recent.length" class="dashboard-activity-empty">
          暂无已发布文章。
        </p>
        <div v-else class="workspace-rows">
          <RouterLink
            v-for="article in articleCounts.recent"
            :key="article.id"
            class="workspace-row"
            :to="{ path: '/articles/content', query: { status: 2, keyword: article.title } }"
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
            >查看全部记录 <span aria-hidden="true">→</span></RouterLink
          >
        </div>
        <p v-if="errors.audit" class="form-message error" role="alert">暂时无法读取账号操作。</p>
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
import { computed, onMounted, reactive, ref, watch } from "vue";
import { RouterLink, useRoute } from "vue-router";
import AgentRuntimePanel from "@/components/dashboard/AgentRuntimePanel.vue";
import ModelUsagePanel from "@/components/dashboard/ModelUsagePanel.vue";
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
import type {
  AdminOperationLog,
  ContentArticle,
  InteractionReviewStats,
  PaginatedResult,
  ReviewArticle,
} from "@/types/admin";
import { available, type ModelDirectory } from "./model-directory/model-directory";

const reviewPage = ref<PaginatedResult<ReviewArticle>>();
const auditPage = ref<PaginatedResult<AdminOperationLog>>();
const accountCount = ref<number>();
const commentStats = ref<InteractionReviewStats>();
const articleCounts = ref<{
  published: number;
  draft: number;
  deleted: number;
  recent: ContentArticle[];
}>();
const modelDirectory = ref<ModelDirectory>();
const errors = reactive({
  articles: false,
  comments: false,
  queue: false,
  accounts: false,
  audit: false,
});
const modelLoading = ref(false);
const modelFailed = ref(false);
const route = useRoute();
const resourceDetails = ref<HTMLElement>();
const loading = ref(false);
const refreshKey = ref(0);
const updatedAt = ref("");
const hasErrors = computed(() => modelFailed.value || Object.values(errors).some(Boolean));
const countFormat = new Intl.NumberFormat("zh-CN");
const shareFormat = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 });
const timeFormat = new Intl.DateTimeFormat("zh-CN", { hour: "2-digit", minute: "2-digit" });

const metrics = computed(() => [
  {
    label: "已发布文章",
    count: articleCounts.value?.published,
    failed: errors.articles,
    to: { path: "/articles/content", query: { status: 2 } },
  },
  {
    label: "待审核文章",
    count: reviewPage.value?.total,
    failed: errors.queue,
    to: "/articles/review",
  },
  {
    label: "评论总数",
    count: commentStats.value?.totalCount,
    failed: errors.comments,
    to: "/interactions",
  },
  { label: "平台账号", count: accountCount.value, failed: errors.accounts, to: "/users" },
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
    to:
      row.status === 1
        ? { path: "/articles/review" }
        : { path: "/articles/content", query: { status: row.status } },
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
  {
    label: "文章",
    linkLabel: "查找文章",
    to: "/articles/content",
    rows: articleRows.value,
    total: articleTotal.value,
    failed: errors.articles || errors.queue,
  },
  {
    label: "评论",
    linkLabel: "巡查评论",
    to: "/interactions",
    rows: commentRows.value,
    total: commentTotal.value,
    failed: errors.comments,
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

async function getArticleCounts() {
  const [published, draft, deleted] = await Promise.all(
    [2, 0, -1].map((status) => getContentArticlesPage({ pageSize: status === 2 ? 3 : 1, status }))
  );
  return {
    published: published.total,
    draft: draft.total,
    deleted: deleted.total,
    recent: published.list,
  };
}

async function loadSection<T>(
  section: keyof typeof errors,
  request: Promise<T>,
  apply: (data: T) => void
) {
  try {
    apply(await request);
  } catch {
    errors[section] = true;
  }
}

async function loadDashboard() {
  if (loading.value) return;
  loading.value = true;
  updatedAt.value = "";
  Object.assign(errors, {
    articles: false,
    comments: false,
    queue: false,
    accounts: false,
    audit: false,
  });
  reviewPage.value = undefined;
  commentStats.value = undefined;
  articleCounts.value = undefined;
  accountCount.value = undefined;
  auditPage.value = undefined;

  try {
    await Promise.all([
      loadSection("articles", getArticleCounts(), (result) => {
        articleCounts.value = result;
      }),
      loadSection("comments", getInteractionReviewStats(), (result) => {
        commentStats.value = result;
      }),
      loadSection("accounts", getUsersPage({ page: 1, size: 1 }), (result) => {
        accountCount.value = result.total;
      }),
      loadSection(
        "audit",
        getAdminOperationLogsPage({ page: 1, size: 3, targetType: "USER" }),
        (result) => {
          auditPage.value = result;
        }
      ),
      loadSection("queue", getReviewArticlesPage({ page: 1, size: 3 }), (result) => {
        reviewPage.value = result;
      }),
    ]);

    if (
      reviewPage.value ||
      commentStats.value ||
      articleCounts.value ||
      auditPage.value ||
      accountCount.value != null
    ) {
      updatedAt.value = timeFormat.format(Date.now());
    }
  } finally {
    loading.value = false;
  }
}

async function loadModels() {
  if (modelLoading.value) return;
  modelLoading.value = true;
  modelFailed.value = false;
  try {
    modelDirectory.value = await requestModelDirectory<ModelDirectory>();
  } catch {
    modelFailed.value = true;
  } finally {
    modelLoading.value = false;
  }
}

function refreshWorkspace() {
  refreshKey.value++;
  void loadDashboard();
  void loadModels();
}

watch(
  [() => route.hash, resourceDetails],
  ([hash, details]) => {
    if (hash === "#dashboard-resource-details") details?.scrollIntoView({ block: "start" });
  },
  { flush: "post" }
);

onMounted(() => {
  void loadDashboard();
  void loadModels();
});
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
