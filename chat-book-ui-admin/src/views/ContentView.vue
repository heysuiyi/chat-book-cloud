<template>
  <section class="page-shell">
    <WorkspaceFilters aria-label="文章筛选">
      <nav class="workspace-statuses" aria-label="按文章状态查看">
        <RouterLink
          v-for="option in statusOptions"
          :key="option.label"
          :to="{ path: '/articles/content', query: { ...route.query, articleId: undefined, page: undefined, status: option.status, moderated: option.moderated, reviewPending: option.reviewPending, revisionPending: option.revisionPending } }"
          :aria-current="isCurrentFilter(option) ? 'true' : undefined"
        >{{ option.label }}</RouterLink>
      </nav>
      <form class="toolbar-grid article-filters" role="search" aria-label="筛选文章" @submit.prevent="applyFilters">
        <label class="field">
          <span>关键词</span>
          <input
            v-model="filter.keyword"
            placeholder="搜索标题或摘要"
          />
        </label>
        <label class="field">
          <span>分类</span>
          <select v-model="filter.category">
            <option :value="null">全部分类</option>
            <option v-for="(label, key) in articleCategoryMap" :key="key" :value="Number(key)">
              {{ label }}
            </option>
          </select>
        </label>
        <label class="field">
          <span>内容类型</span>
          <select v-model="filter.contentType">
            <option :value="null">全部类型</option>
            <option :value="0">学习 / 教程</option>
            <option :value="1">实战 / 项目</option>
          </select>
        </label>
        <div class="inline-actions">
          <button class="panel-action-button primary" type="submit">搜索</button>
          <button class="panel-action-button" type="button" @click="resetFilters">重置</button>
        </div>
      </form>
    </WorkspaceFilters>

    <RequestStatePanel v-if="hasArticleTarget && articleId === null" title="文章编号无效">
      <RouterLink class="inline-link" to="/articles/content">查看全部文章</RouterLink>
    </RequestStatePanel>

    <template v-else-if="articlePage">
      <section class="panel">
        <div class="article-list-toolbar">
          <h2>
            {{ articleId === null ? "文章" : `文章 #${articleId}` }}
            <span v-if="articleId === null" class="meta-line">· {{ articlePage.total }} 篇</span>
          </h2>
          <RouterLink v-if="articleId !== null" class="inline-link" to="/articles/content">查看全部文章</RouterLink>
          <label class="review-select-toggle">
            <input
              :checked="allSelected"
              :indeterminate.prop="selectedIds.length > 0 && !allSelected"
              :disabled="submitting || !eligibleArticles.length"
              type="checkbox"
              @change="toggleAllSelection"
            />
            <span>选择本页可下架文章</span>
          </label>
          <div v-if="selectedIds.length" class="inline-actions article-batch-actions">
            <span class="pill pill-neutral">已选 {{ selectedIds.length }} 篇</span>
            <button
              class="panel-action-button"
              :disabled="submitting || selectedIds.length === 0"
              type="button"
              @click="selectedIds = []"
            >
              清空选择
            </button>
            <button
              class="panel-action-button"
              :disabled="submitting || selectedIds.length === 0"
              type="button"
              @click="handleBatchUnpublish"
            >
              批量下架
            </button>
          </div>
        </div>

        <p v-if="message" class="form-message success">{{ message }}</p>
        <p v-if="errorMessage" class="form-message error">{{ errorMessage }}</p>

        <RequestStatePanel
          v-if="articlePage.list.length === 0"
          :title="articleId === null ? '没有找到符合条件的文章' : '这篇文章已删除或不可用'"
          :description="articleId === null ? '尝试调整筛选条件后重新搜索。' : undefined"
        />

        <AdminTableRegion v-else label="文章列表">
          <table class="data-table article-table">
            <colgroup>
              <col class="article-col-select" />
              <col />
              <col class="article-col-author" />
              <col class="article-col-category" />
              <col class="article-col-status" />
              <col class="article-col-engagement" />
              <col class="article-col-date" />
              <col class="article-col-actions" />
            </colgroup>
            <thead>
              <tr>
                <th scope="col"><span class="sr-only">选择</span></th>
                <th scope="col">文章</th>
                <th scope="col">作者</th>
                <th scope="col">分类 / 类型</th>
                <th scope="col">状态</th>
                <th scope="col">互动数据</th>
                <th scope="col">时间</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="article in articlePage.list" :key="article.id">
                <td>
                  <input
                    :checked="selectedIds.includes(article.id)"
                    :aria-label="`选择《${article.title}》`"
                    :disabled="submitting || !canSuspend(article)"
                    type="checkbox"
                    @change="toggleSelection(article.id)"
                  />
                </td>
                <td>
                  <div class="title-cell">
                    <strong>{{ article.title }}</strong>
                    <span>{{ article.abstractText || "无摘要" }}</span>
                  </div>
                </td>
                <td>
                  <div class="user-cell">
                    <strong>{{ article.userName }}</strong>
                    <span class="mono">UID {{ article.userId }}</span>
                  </div>
                </td>
                <td>
                  <div class="title-cell">
                    <div>{{ articleCategoryMap[article.category] || "未分类" }}</div>
                    <span>{{ contentTypeMap[article.contentType] || "未分类" }}</span>
                  </div>
                </td>
                <td>
                  <span
                    :class="[
                      'pill',
                      article.moderationId != null
                        ? 'pill-danger'
                        : article.status === 2
                        ? 'pill-safe'
                        : article.status === 1
                          ? 'pill-warn'
                          : article.status === 0
                            ? 'pill-neutral'
                            : 'pill-danger',
                    ]"
                  >
                    {{ article.moderationId != null && article.status !== -1 ? "治理下架" : (articleStatusMap[article.status] ?? "未知") }}
                  </span>
                  <div v-if="article.moderationId != null" class="title-cell">
                    <span v-if="article.status === 3">作者也已撤回</span>
                    <span v-if="article.moderationReview">{{ article.moderationReview.reviewedAt ? "原处置申诉完成" : "待处理申诉" }}</span>
                    <span v-if="article.moderationRevision">{{ article.moderationRevision.reviewedAt ? "修订稿已退回" : "待审核修订稿" }}</span>
                    <details>
                      <summary>处置详情</summary>
                      <p v-if="article.moderatedAt">下架时间 {{ article.moderatedAt }}</p>
                      <p class="whitespace-pre-wrap [overflow-wrap:anywhere]">下架原因 {{ article.moderationReason || "未记录" }}</p>
                      <p v-if="article.moderationReview?.reviewedAt" class="whitespace-pre-wrap [overflow-wrap:anywhere]">
                        复审维持下架 {{ article.moderationReview.reason }}
                      </p>
                      <p v-if="article.moderationRevision?.reviewedAt" class="whitespace-pre-wrap [overflow-wrap:anywhere]">
                        修订稿退回原因 {{ article.moderationRevision.reason }}
                      </p>
                    </details>
                  </div>
                </td>
                <td>
                  <dl class="article-engagement">
                    <div><dt>浏览</dt><dd>{{ article.viewCount }}</dd></div>
                    <div><dt>评论</dt><dd>{{ article.commentCount }}</dd></div>
                    <div><dt>点赞</dt><dd>{{ article.praiseCount }}</dd></div>
                  </dl>
                </td>
                <td class="mono article-date">{{ article.createTime }}</td>
                <td>
                  <div class="inline-actions">
                    <RouterLink v-if="article.status === 1" class="table-action-button"
                      :to="{ path: '/articles/review', query: { focus: article.id } }">
                      前往审核
                    </RouterLink>
                    <button
                      v-if="canSuspend(article)"
                      class="table-action-button"
                      :disabled="submitting"
                      type="button"
                      @click="handleUnpublish(article)"
                    >
                      治理下架
                    </button>
                    <button
                      v-if="article.moderationId != null && !article.moderationReview && !article.moderationRevision && (article.status === 2 || article.status === 3)"
                      class="table-action-button"
                      :disabled="submitting"
                      type="button"
                      @click="handleRestore(article)"
                    >
                      解除下架
                    </button>
                    <button
                      v-if="article.moderationId != null && article.moderationReview && !article.moderationReview.reviewedAt"
                      class="table-action-button primary" type="button" @click="openReview(article)"
                    >处理申诉</button>
                    <button
                      v-if="article.moderationRevision && !article.moderationRevision.reviewedAt"
                      class="table-action-button primary" type="button" @click="openReview(article, article.moderationRevision.id)"
                    >审核修订稿</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </AdminTableRegion>

        <PaginationControls
          v-if="articlePage"
          label="内容列表分页"
          :page="articlePage.pageNo"
          :total="articlePage.total"
          :total-pages="articlePage.totalPages"
          @change="handlePageChange"
        />
      </section>
    </template>

    <RequestStatePanel
      v-else-if="errorMessage && !articlePage"
      title="内容列表加载失败"
      :description="errorMessage"
      state="error"
      @retry="loadContent"
    />
    <RequestStatePanel v-else-if="!articlePage" state="loading" title="正在读取文章…" />
    <ModerationReviewDialog v-if="reviewing" :article="reviewing.article" :revision-id="reviewing.revisionId"
      @close="reviewing = null" @decided="reviewDecided" />
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import ModerationReviewDialog from "@/components/shared/ModerationReviewDialog.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import { confirmAction, confirmWithReason } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import {
  articleCategoryMap,
  articleStatusMap,
  articleVisibilityFilters,
  articleVisibilityQuery,
  contentTypeMap,
} from "@/data/admin-config";
import { parseArticleId } from "@/router/article-id";
import {
  batchUnpublish,
  BrowserApiError,
  getContentArticlesPage,
  restoreArticle,
  unpublishArticle,
} from "@/services/admin-api";
import type { ContentArticle, ContentPageParams, PaginatedResult } from "@/types/admin";

const route = useRoute();
const router = useRouter();
const hasArticleTarget = computed(() => route.query.articleId !== undefined);
const articleId = computed(() => parseArticleId(route.query.articleId));

const articlePage = ref<PaginatedResult<ContentArticle> | null>(null);
const selectedIds = ref<number[]>([]);
const submitting = ref(false);
const message = ref("");
const errorMessage = ref("");
const reviewing = ref<{ article: ContentArticle & { moderationId: number }; revisionId?: number } | null>(null);

type StatusOption = { label: string; status?: string; moderated?: string; reviewPending?: string; revisionPending?: string };
const statusOptions: StatusOption[] = [
  { label: "全部", status: undefined },
  { label: articleVisibilityFilters.public.label, ...articleVisibilityQuery(articleVisibilityFilters.public) },
  { label: articleVisibilityFilters.moderated.label, ...articleVisibilityQuery(articleVisibilityFilters.moderated) },
  { label: "待处理申诉", reviewPending: "true" },
  { label: "待审核修订稿", revisionPending: "true" },
  { label: articleVisibilityFilters.withdrawn.label, ...articleVisibilityQuery(articleVisibilityFilters.withdrawn) },
  { label: "待审核", status: "1" },
  { label: "草稿", status: "0" },
  { label: "已删除", status: "-1" },
] as const;

function isCurrentFilter(option: StatusOption) {
  return !hasArticleTarget.value && (route.query.status ?? undefined) === option.status
    && (route.query.moderated ?? undefined) === option.moderated
    && (route.query.reviewPending ?? undefined) === option.reviewPending
    && (route.query.revisionPending ?? undefined) === option.revisionPending;
}

function queryNumber(value: unknown) {
  return typeof value === "string" && value.trim() && Number.isFinite(Number(value)) ? Number(value) : null;
}

function filtersFromRoute(): ContentPageParams {
  return {
    keyword: typeof route.query.keyword === "string" ? route.query.keyword : "",
    status: queryNumber(route.query.status),
    moderated: route.query.moderated === "true" ? true : route.query.moderated === "false" ? false : undefined,
    reviewPending: route.query.reviewPending === "true",
    revisionPending: route.query.revisionPending === "true",
    category: queryNumber(route.query.category),
    contentType: queryNumber(route.query.contentType),
  };
}

const filter = ref(filtersFromRoute());

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

const page = computed(() => parsePositiveInt(route.query.page, 1));

function canSuspend(article: ContentArticle) {
  return article.status === 2 && article.moderationId == null;
}

const eligibleArticles = computed(() => articlePage.value?.list.filter(canSuspend) ?? []);
const allSelected = computed(() => eligibleArticles.value.length > 0
  && eligibleArticles.value.every((article) => selectedIds.value.includes(article.id)));

function buildQuery(nextPage: number) {
  const q: Record<string, string> = {};
  if (nextPage > 1) q.page = String(nextPage);
  if (filter.value.status != null) q.status = String(filter.value.status);
  if (filter.value.moderated != null) q.moderated = String(filter.value.moderated);
  if (filter.value.reviewPending) q.reviewPending = "true";
  if (filter.value.revisionPending) q.revisionPending = "true";
  if (filter.value.category != null) q.category = String(filter.value.category);
  if (filter.value.contentType != null) q.contentType = String(filter.value.contentType);
  if (filter.value.keyword) q.keyword = filter.value.keyword;
  return q;
}

let requestId = 0;

async function loadContent() {
  const request = ++requestId;
  const target = articleId.value;
  if (hasArticleTarget.value && target === null) return;

  try {
    errorMessage.value = "";
    const result = await getContentArticlesPage(target === null ? {
      ...filtersFromRoute(),
      pageNo: page.value,
      pageSize: 10,
    } : { articleId: target, pageSize: 1 });
    if (request !== requestId) return;
    if (target === null) {
      articlePage.value = result;
    } else {
      const list = result.list.filter((article) => article.id === target);
      articlePage.value = { ...result, list, total: list.length, totalPages: 1 };
    }
    selectedIds.value = [];
    if (target === null && !result.list.length && page.value > 1) {
      await router.replace({
        path: "/articles/content",
        query: { ...route.query, page: Math.max(1, Math.min(page.value - 1, result.totalPages)) },
      });
    }
  } catch (error) {
    if (request !== requestId) return;
    errorMessage.value =
      error instanceof BrowserApiError
        ? error.message
        : "内容列表读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  router.push({ path: "/articles/content", query: buildQuery(1) });
}

function resetFilters() {
  filter.value = { keyword: "", status: null, category: null, contentType: null };
  router.push({ path: "/articles/content", query: {} });
}

function handlePageChange(nextPage: number) {
  router.push({ path: "/articles/content", query: { ...route.query, page: nextPage > 1 ? nextPage : undefined } });
}

function toggleSelection(id: number) {
  selectedIds.value = selectedIds.value.includes(id)
    ? selectedIds.value.filter((i) => i !== id)
    : [...selectedIds.value, id];
}

function toggleAllSelection() {
  if (!articlePage.value) return;
  selectedIds.value = allSelected.value ? [] : eligibleArticles.value.map((article) => article.id);
}

async function runAction(action: () => Promise<void>, label: string) {
  try {
    submitting.value = true;
    errorMessage.value = "";
    await action();
    message.value = `${label}操作成功。`;
    await loadContent();
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : `${label}操作失败，请稍后重试。`;
  } finally {
    submitting.value = false;
    setTimeout(() => {
      message.value = "";
    }, 3000);
  }
}

async function handleUnpublish(article: ContentArticle) {
  const reason = await confirmWithReason({
    title: `治理下架《${article.title}》`,
    description: "文章将停止公开展示，下架原因会发送给作者。",
    reasonLabel: "下架原因（必填，最多 500 字）",
    confirmText: "确认下架并通知作者",
    badge: "内容治理",
    tone: "warning",
  });

  if (reason === null) return;
  await runAction(() => unpublishArticle(article.id, reason), "治理下架");
}

async function handleRestore(article: ContentArticle) {
  const moderationId = article.moderationId;
  if (moderationId == null) return;
  const confirmed = await confirmAction({
    title: `解除《${article.title}》的治理下架`,
    description: "仍处于发布状态的文章将恢复公开。作者已撤回的文章继续保持撤回。",
    confirmText: "确认解除下架",
    badge: "内容治理",
  });

  if (!confirmed) return;
  await runAction(() => restoreArticle(article.id, moderationId), "解除下架");
}

function openReview(article: ContentArticle, revisionId?: number) {
  if (article.moderationId != null) reviewing.value = { article: { ...article, moderationId: article.moderationId }, revisionId };
}

async function reviewDecided() {
  reviewing.value = null;
  message.value = "复审结果已通知作者。";
  await loadContent();
}

async function handleBatchUnpublish() {
  const ids = [...selectedIds.value];
  if (!ids.length) return;
  const reason = await confirmWithReason({
    title: `批量治理下架 ${ids.length} 篇文章`,
    description: "这些文章将停止公开展示，所有受影响的作者会收到同一条下架原因。",
    reasonLabel: "下架原因（必填，最多 500 字）",
    confirmText: "确认批量下架",
    badge: "文章管理",
    tone: "warning",
  });

  if (reason === null) return;
  await runAction(() => batchUnpublish(ids, reason), "批量治理下架");
}

watch(
  () => route.query,
  () => {
    filter.value = filtersFromRoute();
    articlePage.value = null;
    selectedIds.value = [];
    void loadContent();
  },
  { immediate: true },
);
</script>
