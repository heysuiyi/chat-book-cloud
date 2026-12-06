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
    <p v-if="reviewPage && errorMessage" class="form-message error" role="alert">{{ errorMessage }}</p>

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
                  @click="handleDelete(review.id)"
                >
                  删除
                </button>
              </div>
            </div>
          </article>
        </li>
      </ul>

      <PaginationControls
        v-if="reviewPage.totalPages > 1"
        label="评论列表分页"
        :page="reviewPage.pageNo"
        :total="reviewPage.total"
        :total-pages="reviewPage.totalPages"
        @change="handlePageChange"
      />
    </section>
    <RequestStatePanel
      v-else-if="errorMessage"
      state="error"
      title="评论列表加载失败"
      :description="errorMessage"
      @retry="loadReviews"
    />
    <RequestStatePanel v-else state="loading" title="正在读取评论…" />
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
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
const errorMessage = ref("");
const filter = ref({
  keyword: "",
  status: null as number | null,
  articleIdInput: "",
  userIdInput: "",
});

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

function parseStatus(value: unknown) {
  if (typeof value !== "string" || !value) return null;
  const parsed = Number(value);
  return parsed === 0 || parsed === 1 || parsed === 2 ? parsed : null;
}

function syncFilterFromRoute() {
  filter.value = {
    keyword: typeof route.query.keyword === "string" ? route.query.keyword : "",
    status: parseStatus(route.query.status),
    articleIdInput: typeof route.query.articleId === "string" ? route.query.articleId : "",
    userIdInput: typeof route.query.userId === "string" ? route.query.userId : "",
  };
}

const page = computed(() => parsePositiveInt(route.query.page, 1));

function buildQuery(nextPage = page.value) {
  return {
    ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    ...(filter.value.keyword ? { keyword: filter.value.keyword } : {}),
    ...(filter.value.status != null ? { status: String(filter.value.status) } : {}),
    ...(filter.value.articleIdInput ? { articleId: filter.value.articleIdInput } : {}),
    ...(filter.value.userIdInput ? { userId: filter.value.userIdInput } : {}),
  };
}

let requestId = 0;

async function loadReviews() {
  const request = ++requestId;
  try {
    errorMessage.value = "";
    const statsRequest = getInteractionReviewStats().catch(() => null);
    const pageResult = await getInteractionReviewsPage({
      page: page.value,
      size: 10,
      keyword: filter.value.keyword || undefined,
      status: filter.value.status,
      articleId: filter.value.articleIdInput ? Number(filter.value.articleIdInput) : undefined,
      userId: filter.value.userIdInput ? Number(filter.value.userIdInput) : undefined,
    });

    if (request !== requestId) return;
    reviewPage.value = pageResult;
    void statsRequest.then((result) => { if (request === requestId) stats.value = result; });

    if (reviewPage.value.list.length === 0 && reviewPage.value.total > 0 && page.value > 1) {
      router.replace({ path: "/interactions", query: buildQuery(page.value - 1) });
    }
  } catch (error) {
    if (request !== requestId) return;
    errorMessage.value =
      error instanceof BrowserApiError
        ? error.message
        : "评论列表读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  router.push({ path: "/interactions", query: buildQuery(1) });
}

function resetFilters() {
  filter.value = { keyword: "", status: null, articleIdInput: "", userIdInput: "" };
  router.push({ path: "/interactions", query: {} });
}

function handlePageChange(nextPage: number) {
  router.push({ path: "/interactions", query: buildQuery(nextPage) });
}

async function runAction(fn: (id: number) => Promise<void>, id: number, label: string) {
  try {
    submitting.value = true;
    errorMessage.value = "";
    await fn(id);
    message.value = `评论 #${id}${label}成功。`;
    await loadReviews();
  } catch (error) {
    errorMessage.value = error instanceof BrowserApiError ? error.message : "评论治理操作失败，请稍后重试。";
  } finally {
    submitting.value = false;
    setTimeout(() => {
      message.value = "";
    }, 3000);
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

async function handleDelete(id: number) {
  const confirmed = await confirmAction({
    title: `删除评论 #${id}`,
    description: "删除后该评论将从内容视图中移除，且不建议作为常规治理手段频繁使用。",
    note: "高风险操作。请确认已经完成违规留痕或替代处置。",
    confirmText: "确认删除",
    badge: "评论巡查",
    tone: "danger",
  });

  if (!confirmed) return;
  await runAction(deleteReview, id, "删除");
}

watch(
  () => route.fullPath,
  () => {
    reviewPage.value = null;
    syncFilterFromRoute();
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
