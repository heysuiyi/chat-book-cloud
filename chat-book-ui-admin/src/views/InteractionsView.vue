<template>
  <section class="page-shell moderation-page">
    <WorkspaceFilters class="moderation-page" aria-label="评论筛选">
      <nav class="workspace-statuses" aria-label="按评论状态查看">
        <RouterLink
          v-for="option in statusOptions"
          :key="option.label"
          :to="{
            path: '/interactions',
            query: { ...route.query, page: undefined, status: option.status },
          }"
          :aria-current="(route.query.status ?? undefined) === option.status ? 'true' : undefined"
        >
          {{ option.label }}
          <template v-if="stats && 'metric' in option"> · {{ stats[option.metric] }}</template>
        </RouterLink>
      </nav>

      <form
        class="moderation-filters"
        role="search"
        aria-label="筛选评论"
        @submit.prevent="applyFilters"
      >
        <label class="field">
          <span>关键词</span>
          <input v-model="filter.keyword" placeholder="搜索评论内容" />
        </label>
        <label class="field">
          <span>文章 ID</span>
          <input v-model="filter.articleIdInput" placeholder="输入文章 ID" type="number" min="1" />
        </label>
        <label class="field">
          <span>用户 ID</span>
          <input v-model="filter.userIdInput" placeholder="输入用户 ID" type="number" min="1" />
        </label>
        <div class="inline-actions">
          <button class="panel-action-button primary" type="submit">搜索</button>
          <button class="panel-action-button" type="button" @click="resetFilters">清空筛选</button>
        </div>
      </form>
    </WorkspaceFilters>

    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="actionError" class="form-message error" role="alert">{{ actionError }}</p>

    <section v-if="reviewPage" class="panel" aria-labelledby="comment-results">
      <div class="moderation-results">
        <h2 id="comment-results">评论列表</h2>
        <span class="meta-line" role="status">共 {{ reviewPage.total }} 条</span>
      </div>

      <RequestStatePanel
        v-if="!reviewPage.list.length"
        title="没有找到评论"
        description="可以清空筛选，或试试其他关键词。"
      />

      <ul v-else class="moderation-list" role="list">
        <li v-for="review in reviewPage.list" :key="review.id">
          <article class="moderation-entry" :aria-label="`评论 #${review.id}`">
            <div class="moderation-copy">
              <p class="moderation-text">{{ review.content }}</p>
              <div class="moderation-byline">
                <strong>{{ review.username || "未知用户" }}</strong>
                <span>UID {{ review.userId }}</span>
                <span>{{ review.createTime }}</span>
              </div>
              <div class="moderation-byline">
                <RouterLink
                  class="inline-link"
                  :to="{ path: '/interactions', query: { articleId: review.articleId } }"
                  >文章 #{{ review.articleId }} 的评论</RouterLink
                >
                <span>评论 #{{ review.id }}</span>
                <span v-if="review.parentId">回复 #{{ review.parentId }}</span>
              </div>
            </div>
            <div class="moderation-controls">
              <span
                :class="[
                  'pill',
                  review.status === 0 ? 'pill-safe' : review.status === 1 ? 'pill-danger' : 'pill-warn',
                ]"
              >
                {{ reviewStatusMap[review.status] ?? "未知" }}
              </span>
              <div v-if="review.status !== 1" class="inline-actions">
                <button
                  v-if="review.status === 0"
                  class="table-action-button"
                  :disabled="submitting"
                  :aria-label="`屏蔽评论 #${review.id}`"
                  type="button"
                  @click="handleHide(review.id)"
                >
                  屏蔽
                </button>
                <button
                  v-if="review.status === 2"
                  class="table-action-button primary"
                  :disabled="submitting"
                  :aria-label="`恢复评论 #${review.id}`"
                  type="button"
                  @click="handleRestore(review.id)"
                >
                  恢复
                </button>
                <button
                  class="table-action-button danger"
                  :disabled="submitting"
                  :aria-label="`删除评论 #${review.id}`"
                  type="button"
                  @click="handleDelete(review)"
                >
                  删除
                </button>
              </div>
            </div>
          </article>
        </li>
      </ul>

      <PaginationControls
        label="评论列表分页"
        :page="reviewPage.pageNo"
        :total="reviewPage.total"
        :total-pages="reviewPage.totalPages"
        @change="handlePageChange"
      />
    </section>
    <RequestStatePanel
      v-else-if="loadError"
      state="error"
      title="评论列表加载失败"
      :description="loadError"
      @retry="loadReviews"
    />
    <RequestStatePanel v-else state="loading" title="正在读取评论…" />
  </section>
</template>

<script setup lang="ts">
import { onScopeDispose, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import {
  BrowserApiError,
  deleteReview,
  getInteractionReviewsPage,
  getInteractionReviewStats,
  hideReview,
  restoreReview,
} from "@/services/admin-api";
import type { InteractionReview, InteractionReviewStats, PaginatedResult } from "@/types/admin";

const statusOptions = [
  { label: "全部", status: undefined },
  { label: "正常", status: "0", metric: "normalCount" },
  { label: "已屏蔽", status: "2", metric: "hiddenCount" },
  { label: "已删除", status: "1", metric: "deletedCount" },
] as const;

const reviewStatusMap: Record<number, string> = {
  0: "正常",
  1: "已删除",
  2: "已屏蔽",
};

const route = useRoute();
const router = useRouter();

const reviewPage = ref<PaginatedResult<InteractionReview> | null>(null);
const stats = ref<InteractionReviewStats | null>(null);
const submitting = ref(false);
const message = ref("");
const actionError = ref("");
const loadError = ref("");
const filter = ref({
  keyword: "",
  articleIdInput: "",
  userIdInput: "",
});

function parsePage(value: unknown) {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return 1;
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed > 0 && parsed <= 2_147_483_647 ? parsed : 1;
}

function parseStatus(value: unknown) {
  if (typeof value !== "string" || !value) return null;
  const parsed = Number(value);
  return parsed === 0 || parsed === 1 || parsed === 2 ? parsed : null;
}

function queryText(value: unknown) {
  return typeof value === "string" ? value : "";
}

function pageLocation(nextPage: number) {
  return {
    path: "/interactions",
    query: { ...route.query, page: nextPage > 1 ? String(nextPage) : undefined },
  };
}

let activeRead: AbortController | undefined;
let disposed = false;
onScopeDispose(() => {
  disposed = true;
  activeRead?.abort();
});

async function loadReviews() {
  activeRead?.abort();
  const controller = new AbortController();
  activeRead = controller;
  const { signal } = controller;
  const query = route.query;
  const page = parsePage(query.page);
  reviewPage.value = null;
  loadError.value = "";
  stats.value = null;

  void getInteractionReviewStats(signal).then(
    (result) => {
      if (!signal.aborted) stats.value = result;
    },
    () => {},
  );

  try {
    const pageResult = await getInteractionReviewsPage({
      page,
      size: 10,
      keyword: queryText(query.keyword),
      status: parseStatus(query.status),
      articleId: queryText(query.articleId) ? Number(query.articleId) : undefined,
      userId: queryText(query.userId) ? Number(query.userId) : undefined,
    }, signal);

    if (signal.aborted) return;
    if (page > pageResult.totalPages) {
      await router.replace(pageLocation(pageResult.totalPages));
      return;
    }
    reviewPage.value = pageResult;
  } catch (error) {
    if (signal.aborted) return;
    loadError.value =
      error instanceof BrowserApiError
        ? error.message
        : "评论列表读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  const { keyword, articleIdInput, userIdInput } = filter.value;
  void router.push({
    path: "/interactions",
    query: {
      status: route.query.status,
      keyword: keyword.trim() || undefined,
      articleId: articleIdInput || undefined,
      userId: userIdInput || undefined,
    },
  });
}

function resetFilters() {
  filter.value = { keyword: "", articleIdInput: "", userIdInput: "" };
  router.push({ path: "/interactions", query: {} });
}

function handlePageChange(nextPage: number) {
  void router.push(pageLocation(nextPage));
}

async function runAction(fn: (id: number) => Promise<void>, id: number, label: string) {
  if (submitting.value || disposed || !reviewPage.value?.list.some((review) => review.id === id)) return;
  submitting.value = true;
  actionError.value = "";
  message.value = "";
  try {
    await fn(id);
    if (disposed || route.path !== "/interactions") return;
    message.value = `评论 #${id}${label}成功。`;
    await loadReviews();
  } catch (error) {
    if (disposed || route.path !== "/interactions") return;
    const apiError = error instanceof BrowserApiError ? error : null;
    actionError.value = apiError ? `评论 #${id}：${apiError.message}` : `评论 #${id}${label}失败，请稍后重试。`;
    if (apiError?.status === 409 || apiError?.status === 404) {
      await loadReviews();
    }
  } finally {
    submitting.value = false;
  }
}

async function handleHide(id: number) {
  const confirmed = await confirmAction({
    title: `屏蔽评论 #${id}`,
    description: "屏蔽后该评论将不再对普通用户展示，但仍会保留治理记录。",
    confirmText: "确认屏蔽",
    badge: "评论巡查",
    tone: "warning",
  });

  if (!confirmed) return;
  await runAction(hideReview, id, "屏蔽");
}

async function handleRestore(id: number) {
  const confirmed = await confirmAction({
    title: `恢复评论 #${id}`,
    description: "恢复后该评论会重新回到正常可见状态。",
    confirmText: "确认恢复",
    badge: "评论巡查",
  });

  if (!confirmed) return;
  await runAction(restoreReview, id, "恢复");
}

async function handleDelete({ id, status }: InteractionReview) {
  const confirmed = await confirmAction({
    title: `删除评论 #${id}`,
    description: "删除后该评论将从内容视图中移除，且不建议作为常规治理手段频繁使用。",
    note: "高风险操作。请确认已经完成违规留痕或替代处置。",
    confirmText: "确认删除",
    badge: "评论巡查",
    tone: "danger",
  });

  if (!confirmed) return;
  await runAction((reviewId) => deleteReview(reviewId, status), id, "删除");
}

watch(
  () => route.query,
  () => {
    if (route.path !== "/interactions") return;
    filter.value = {
      keyword: queryText(route.query.keyword),
      articleIdInput: queryText(route.query.articleId),
      userIdInput: queryText(route.query.userId),
    };
    void loadReviews();
  },
  { immediate: true }
);
</script>

<style scoped>
.moderation-page,
:global(.workspace-filters.moderation-page) {
  width: min(100%, 76rem);
  margin-inline: auto;
}

.moderation-filters {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: end;
  gap: 12px;
}

@media (width < 700px) {
  .moderation-filters > :is(:first-child, .inline-actions) {
    grid-column: 1 / -1;
  }
}

.moderation-results,
.moderation-byline,
.moderation-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}

.moderation-results {
  justify-content: space-between;
}

.moderation-list {
  display: grid;
  gap: 8px;
}

.moderation-entry {
  display: grid;
  gap: 12px;
  padding: clamp(12px, 2vw, 18px);
  border-radius: var(--cb-radius-base);
  background: var(--cb-workspace-table-stripe);
}

.moderation-entry:focus-within {
  background: var(--cb-workspace-table-hover);
}

.moderation-copy {
  display: grid;
  min-width: 0;
  gap: 5px;
}

.moderation-text {
  margin-bottom: 4px;
  line-height: 1.55;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.moderation-byline {
  color: var(--cb-text-secondary);
  font-size: 0.8rem;
  overflow-wrap: anywhere;
}

.moderation-byline strong {
  color: var(--cb-text-primary);
}

@media (width >= 700px) {
  .moderation-filters {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .moderation-entry {
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: start;
  }

  .moderation-controls {
    justify-content: flex-end;
  }
}

@media (width >= 1100px) {
  .moderation-filters {
    grid-template-columns: minmax(0, 1.5fr) repeat(2, minmax(0, 1fr)) auto;
  }
}
</style>
