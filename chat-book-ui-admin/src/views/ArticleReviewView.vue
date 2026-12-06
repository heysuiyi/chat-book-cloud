<template>
  <section class="page-shell">
    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="actionError && !rejectDialog" class="form-message error" role="alert">
      {{ actionError }}
    </p>

    <RequestStatePanel v-if="loadError" state="error" title="审核队列加载失败"
      :description="loadError" @retry="loadReviewPage()" />
    <RequestStatePanel v-else-if="!reviewPage || loading" state="loading" title="正在读取审核队列…" />
    <RequestStatePanel
      v-else-if="!reviewPage.list.length && !hasFocus"
      title="当前没有待审核文章"
      description="新的投稿会出现在这里。"
    />

    <div v-else class="review-workspace" :aria-busy="loading || focusLoading">
      <section class="panel review-queue" aria-labelledby="review-queue-heading">
        <div class="review-queue-top">
          <h2 id="review-queue-heading" ref="queueHeading" tabindex="-1">待审队列</h2>
          <span class="pill pill-neutral">{{ reviewPage.total }} 篇</span>
        </div>

        <div class="review-bulk-bar">
          <label class="review-select-toggle">
            <input
              :checked="allSelected"
              :indeterminate.prop="selectedIds.length > 0 && !allSelected"
              :disabled="busy"
              type="checkbox"
              @change="toggleAllSelection"
            />
            <span>全选本页</span>
          </label>
          <button
            v-if="selectedIds.length"
            class="inline-link"
            :disabled="busy"
            type="button"
            @click="selectedIds = []"
          >取消选择</button>
        </div>

        <ul class="review-queue-list">
          <li
            v-for="article in reviewPage.list"
            :id="`review-${article.id}`"
            :key="article.id"
            :class="{ 'is-current': focusedArticle?.id === article.id }"
          >
            <input
              :checked="selectedIds.includes(article.id)"
              :disabled="busy"
              :aria-label="`选择《${article.title}》用于批量审核`"
              type="checkbox"
              @change="toggleSelection(article.id)"
            />
            <RouterLink
              :to="{ path: '/articles/review', query: buildQuery(page, article.id) }"
              :aria-current="focusedArticle?.id === article.id ? 'true' : undefined"
              @click="revealArticle"
            >
              <strong>{{ article.title }}</strong>
              <small>{{ article.userName }} · {{ article.createdAt }}</small>
            </RouterLink>
          </li>
        </ul>

        <PaginationControls
          label="待审核文章分页"
          :page="reviewPage.pageNo"
          :total="reviewPage.total"
          :total-pages="reviewPage.totalPages"
          @change="handlePageChange"
        />
      </section>

      <section v-if="focusedArticle" ref="preview" class="panel review-preview" tabindex="-1" :aria-label="focusedArticle.title">
        <div class="review-preview-heading">
          <div class="chip-row">
            <span class="pill pill-warn">待审核</span>
            <span class="meta-line">文章 #{{ focusedArticle.id }}</span>
            <span class="chip">{{ articleCategoryMap[focusedArticle.category] || "未分类" }}</span>
            <span v-if="contentTypeMap[focusedArticle.contentType ?? -1]" class="chip">{{ contentTypeMap[focusedArticle.contentType ?? -1] }}</span>
          </div>
          <p class="meta-line">{{ focusedArticle.userName }} · {{ focusedArticle.createdAt }}</p>
        </div>

        <details v-if="focusedArticle.summary" :key="focusedArticle.id" class="review-preview-summary">
          <summary>投稿摘要</summary>
          <p>{{ focusedArticle.summary }}</p>
        </details>

        <section class="review-preview-body" aria-labelledby="review-content-heading" :aria-busy="contentLoading">
          <h3 id="review-content-heading">文章正文</h3>
          <p v-if="contentLoading" class="meta-line" role="status">正在读取正文…</p>
          <div v-else-if="contentError" class="form-message error" role="alert">
            {{ contentError }}
            <button class="inline-link" type="button" @click="contentRetry++">重新读取正文</button>
          </div>
          <div v-else-if="contentHtml" class="review-article-content" v-html="contentHtml"></div>
          <p v-else class="meta-line">这篇文章没有正文。</p>
        </section>

        <dl class="review-context">
          <div v-if="focusedArticle.authorTags?.length">
            <dt>作者标签</dt>
            <dd class="chip-row"><span v-for="tag in focusedArticle.authorTags" :key="tag" class="chip">{{ tag }}</span></dd>
          </div>
          <div v-if="focusedArticle.systemTags?.length">
            <dt>系统标签</dt>
            <dd class="chip-row"><span v-for="tag in focusedArticle.systemTags" :key="tag" class="chip">{{ tag }}</span></dd>
          </div>
          <div>
            <dt>互动</dt>
            <dd>浏览 {{ focusedArticle.viewCount }} · 评论 {{ focusedArticle.commentCount }} · 点赞 {{ focusedArticle.praiseCount }} · 收藏 {{ focusedArticle.collectCount }}</dd>
          </div>
        </dl>

        <div class="review-decision">
          <button class="inline-link review-back-link" type="button" @click="queueHeading?.focus()">回到队列</button>
          <template v-if="selectedIds.length">
            <p>已选择 {{ selectedIds.length }} 篇</p>
            <div class="inline-actions">
              <button class="panel-action-button danger" :disabled="busy" type="button" @click="openBatchReject">批量退回</button>
              <button class="panel-action-button primary" :disabled="busy" type="button" @click="handleBatchApprove">批量通过</button>
            </div>
          </template>
          <template v-else>
            <div class="inline-actions">
              <button class="panel-action-button danger" :disabled="busy" type="button" @click="openSingleReject(focusedArticle)">退回修改</button>
              <button class="panel-action-button primary" :disabled="busy" type="button" @click="handleApprove(focusedArticle)">通过审核</button>
            </div>
          </template>
        </div>
      </section>
      <RequestStatePanel v-else-if="hasFocus"
        :state="focusLoading ? 'loading' : focusError ? 'error' : undefined"
        :title="focusLoading ? '正在定位文章…' : focusError ? '文章定位失败' : focusId === null ? '文章编号无效' : '这篇文章已离开待审队列'"
        :description="focusError || (focusId !== null && !focusLoading ? '文章可能已审核、撤回或删除。' : undefined)"
        @retry="focusRetry++">
        <RouterLink v-if="!focusLoading" class="inline-link"
          :to="{ path: '/articles/review', query: buildQuery() }">查看待审队列</RouterLink>
      </RequestStatePanel>
    </div>

    <AdminFormDialog v-if="rejectDialog" :title="rejectDialog.title" :busy="submitting" @close="closeRejectDialog">
      <form class="dialog-form" @submit.prevent="handleRejectSubmit">
        <label class="field">
          <span>驳回原因</span>
          <textarea
            autofocus
            v-model="rejectReason"
            :disabled="submitting"
            placeholder="请填写结构化驳回原因，例如：封面与内容不符、摘要过短、存在违规描述。"
            rows="5"
          />
        </label>

        <p class="form-message">驳回后文章会退回草稿态，审核日志会记录审核人、时间和原因。</p>

        <p v-if="actionError" class="form-message error" role="alert">{{ actionError }}</p>

        <div class="dialog-actions">
          <button class="panel-action-button" :disabled="submitting" type="button" @click="closeRejectDialog">
            取消
          </button>
          <button class="panel-action-button primary" :disabled="submitting" type="submit">
            {{ submitting ? "提交中..." : "确认退回" }}
          </button>
        </div>
      </form>
    </AdminFormDialog>
  </section>
</template>

<script setup lang="ts">
import { renderReviewContent } from "@/services/review-content";
import { computed, nextTick, onScopeDispose, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { articleCategoryMap, contentTypeMap } from "@/data/admin-config";
import { parseArticleId } from "@/router/article-id";
import {
  approveReviewArticle,
  batchReviewArticles,
  BrowserApiError,
  getPendingReviewArticle,
  getReviewArticleContent,
  getReviewArticlesPage,
  rejectReviewArticle,
} from "@/services/admin-api";
import type { PaginatedResult, ReviewAction, ReviewArticle } from "@/types/admin";

type RejectDialogState =
  | {
      articleIds: number[];
      title: string;
    }
  | null;

const route = useRoute();
const router = useRouter();

const reviewPage = ref<PaginatedResult<ReviewArticle> | null>(null);
const selectedIds = ref<number[]>([]);
const rejectDialog = ref<RejectDialogState>(null);
const rejectReason = ref("");
const submitting = ref(false);
const message = ref("");
const actionError = ref("");
const loadError = ref("");

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

const page = computed(() => parsePositiveInt(route.query.page, 1));
const size = computed(() => parsePositiveInt(route.query.size, 8));
const hasFocus = computed(() => route.query.focus !== undefined);
const focusId = computed(() => parseArticleId(route.query.focus));
const preview = ref<HTMLElement>();
const queueHeading = ref<HTMLElement>();
const loading = ref(false);
const locatedArticle = ref<ReviewArticle | null>(null);
const focusLoading = ref(false);
const focusError = ref("");
const focusRetry = ref(0);
const contentHtml = ref("");
const contentLoading = ref(false);
const contentError = ref("");
const contentRetry = ref(0);
const busy = computed(() => submitting.value || loading.value || !!loadError.value);
let requestId = 0;
onScopeDispose(() => { requestId++; });

const focusOnPage = computed(() => reviewPage.value?.list.find((article) => article.id === focusId.value));
const focusedArticle = computed(() => {
  if (!hasFocus.value) return reviewPage.value?.list[0];
  return focusOnPage.value ?? (locatedArticle.value?.id === focusId.value ? locatedArticle.value : undefined);
});
const allSelected = computed(
  () => !!reviewPage.value?.list.length && reviewPage.value.list.every((article) => selectedIds.value.includes(article.id)),
);

function buildQuery(nextPage = page.value, nextFocus?: number) {
  return {
    ...(nextFocus ? { focus: String(nextFocus) } : {}),
    ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    ...(size.value !== 8 ? { size: String(size.value) } : {}),
  };
}

async function loadReviewPage(advanceAfter?: number) {
  const request = ++requestId;
  loading.value = true;
  loadError.value = "";
  try {
    const result = await getReviewArticlesPage({ page: page.value, size: size.value });
    if (request !== requestId || route.path !== "/articles/review") return;

    reviewPage.value = result;
    selectedIds.value = [];

    if (!result.list.length && page.value > 1) {
      const nextFocus = advanceAfter === undefined ? focusId.value ?? undefined : undefined;
      await router.replace({
        path: "/articles/review",
        query: buildQuery(Math.max(1, Math.min(page.value - 1, result.totalPages)), nextFocus),
      });
    } else if (advanceAfter !== undefined) {
      const next = result.list[Math.min(advanceAfter, result.list.length - 1)];
      await router.replace({ path: "/articles/review", query: buildQuery(page.value, next?.id) });
    }
  } catch (error) {
    if (request !== requestId) return;
    loadError.value = error instanceof BrowserApiError ? error.message : "审核队列读取失败，请稍后重试。";
  } finally {
    if (request === requestId) loading.value = false;
  }
}

function handlePageChange(nextPage: number) {
  if (loading.value || submitting.value) return;
  void router.push({ path: "/articles/review", query: buildQuery(nextPage) });
}

function revealArticle(event: MouseEvent) {
  if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;

  void nextTick(() => {
    preview.value?.focus({ preventScroll: true });
    preview.value?.scrollIntoView({ block: "start" });
  });
}

function toggleSelection(articleId: number) {
  selectedIds.value = selectedIds.value.includes(articleId)
    ? selectedIds.value.filter((id) => id !== articleId)
    : [...selectedIds.value, articleId];
}

function toggleAllSelection() {
  if (!reviewPage.value) return;
  selectedIds.value = allSelected.value ? [] : reviewPage.value.list.map((article) => article.id);
}

async function runReviewAction(articleIds: number[], action: ReviewAction, reason?: string) {
  if (busy.value || route.path !== "/articles/review") return;
  const current = focusedArticle.value;
  let advanceAfter: number | undefined;
  if (current && articleIds.includes(current.id)) {
    const articles = reviewPage.value?.list ?? [];
    const currentIndex = articles.findIndex((article) => article.id === current.id);
    advanceAfter = articles.slice(0, Math.max(0, currentIndex)).filter((article) => !articleIds.includes(article.id)).length;
  }

  try {
    submitting.value = true;
    actionError.value = "";
    message.value = "";

    if (articleIds.length === 1) {
      if (action === "APPROVE") {
        await approveReviewArticle(articleIds[0]);
        message.value = `文章 #${articleIds[0]} 已审核通过。`;
      } else {
        await rejectReviewArticle(articleIds[0], reason ?? "");
        message.value = `文章 #${articleIds[0]} 已驳回并退回草稿。`;
      }
    } else {
      await batchReviewArticles(articleIds, action, reason);
      message.value =
        action === "APPROVE"
          ? `已批量通过 ${articleIds.length} 篇文章。`
          : `已批量驳回 ${articleIds.length} 篇文章。`;
    }

    if (route.path !== "/articles/review") return;
    closeRejectDialog();
    await loadReviewPage(advanceAfter);
    await nextTick();
    preview.value?.focus({ preventScroll: true });
  } catch (error) {
    if (route.path !== "/articles/review") return;
    const code = error instanceof BrowserApiError ? (error.code ?? error.status) : undefined;
    if (code === 404 || code === 409) {
      closeRejectDialog();
      selectedIds.value = [];
      actionError.value = articleIds.length > 1
        ? "部分文章已离开待审队列，本批审核未提交。请查看最新队列后重新选择。"
        : `文章 #${articleIds[0]} 已离开待审队列，请查看最新队列。`;
      await loadReviewPage();
    } else {
      actionError.value = error instanceof BrowserApiError ? error.message : "审核操作失败，请稍后重试。";
    }
  } finally {
    submitting.value = false;
  }
}

async function handleApprove(article: ReviewArticle) {
  const confirmed = await confirmAction({
    title: `通过《${article.title}》`,
    description: "通过后文章会发布。",
    confirmText: "确认通过",
    badge: "文章审核",
  });

  if (!confirmed) return;
  await runReviewAction([article.id], "APPROVE");
}

async function handleBatchApprove() {
  const ids = [...selectedIds.value];
  if (ids.length === 0) {
    actionError.value = "请先选择要批量处理的文章。";
    return;
  }

  const confirmed = await confirmAction({
    title: `批量通过 ${ids.length} 篇文章`,
    description: "这些文章会同时完成审核，请确认抽检已经完成。",
    confirmText: "确认批量通过",
    badge: "文章审核",
  });

  if (!confirmed) return;
  await runReviewAction(ids, "APPROVE");
}

function openSingleReject(article: ReviewArticle) {
  actionError.value = "";
  rejectReason.value = "";
  rejectDialog.value = {
    articleIds: [article.id],
    title: `退回《${article.title}》`,
  };
}

function openBatchReject() {
  if (selectedIds.value.length === 0) {
    actionError.value = "请先选择要批量驳回的文章。";
    return;
  }

  actionError.value = "";
  rejectReason.value = "";
  rejectDialog.value = {
    articleIds: [...selectedIds.value],
    title: `批量退回 ${selectedIds.value.length} 篇文章`,
  };
}

function closeRejectDialog() {
  rejectDialog.value = null;
  rejectReason.value = "";
}

async function handleRejectSubmit() {
  if (!rejectDialog.value) return;

  if (!rejectReason.value.trim()) {
    actionError.value = "请输入驳回原因，便于后续追溯与作者修改。";
    return;
  }

  await runReviewAction(rejectDialog.value.articleIds, "REJECT", rejectReason.value.trim());
}

watch(
  [page, size],
  () => {
    if (route.path === "/articles/review") void loadReviewPage();
  },
  { immediate: true }
);
watch([focusId, reviewPage, focusRetry], async ([id, queue], _previous, onCleanup) => {
  locatedArticle.value = null;
  focusError.value = "";
  focusLoading.value = id !== null && !focusOnPage.value;
  if (!focusLoading.value || id === null || !queue) return;

  const request = new AbortController();
  onCleanup(() => request.abort());
  try {
    const article = await getPendingReviewArticle(id, request.signal);
    if (!request.signal.aborted) locatedArticle.value = article;
  } catch (error) {
    if (!request.signal.aborted) {
      focusError.value = error instanceof BrowserApiError ? error.message : "请稍后重试。";
    }
  } finally {
    if (!request.signal.aborted) focusLoading.value = false;
  }
}, { immediate: true });
watch([focusedArticle, contentRetry], async ([article], _previous, onCleanup) => {
  contentHtml.value = "";
  contentError.value = "";
  contentLoading.value = !!article;
  if (!article) return;

  const request = new AbortController();
  onCleanup(() => request.abort());
  try {
    const content = await getReviewArticleContent(article.id, request.signal);
    if (request.signal.aborted) return;
    contentHtml.value = renderReviewContent(content);
  } catch (error) {
    if (!request.signal.aborted) {
      contentError.value = error instanceof BrowserApiError ? error.message : "正文读取失败，请重试。";
    }
  } finally {
    if (!request.signal.aborted) contentLoading.value = false;
  }
});
</script>
