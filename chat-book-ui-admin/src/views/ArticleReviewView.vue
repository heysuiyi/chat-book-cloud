<template>
  <section class="page-shell">
    <div class="workspace-intro">
      <h1>审核文章</h1>
      <p>从队列选择文章，阅读正文后通过或退回。</p>
    </div>

    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="errorMessage && !rejectDialog" class="form-message error" role="alert">
      {{ errorMessage }}
      <button v-if="loadFailed" class="inline-link" type="button" @click="loadReviewPage()">重新加载</button>
    </p>

    <p v-if="!reviewPage && loading" class="meta-line" role="status">正在读取审核队列…</p>
    <RequestStatePanel
      v-else-if="reviewPage && !reviewPage.list.length"
      title="当前没有待审核文章"
      description="新的投稿会出现在这里。"
    />

    <div v-else-if="reviewPage" class="review-workspace" :aria-busy="loading">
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
            <button class="inline-link review-back-link" type="button" @click="queueHeading?.focus()">回到待审队列</button>
          </div>
          <p class="meta-line">{{ focusedArticle.userName }} · {{ focusedArticle.createdAt }}</p>
          <div class="chip-row">
            <span class="chip">{{ articleCategoryMap[focusedArticle.category] || "未分类" }}</span>
            <span v-if="contentTypeMap[focusedArticle.contentType ?? -1]" class="chip">{{ contentTypeMap[focusedArticle.contentType ?? -1] }}</span>
          </div>
        </div>

        <div class="review-preview-body">
          <h3>投稿摘要</h3>
          <p>{{ focusedArticle.summary || "作者未填写摘要。" }}</p>
        </div>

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
          <template v-if="selectedIds.length">
            <p>已选择 {{ selectedIds.length }} 篇</p>
            <div class="inline-actions">
              <button class="panel-action-button danger" :disabled="busy" type="button" @click="openBatchReject">批量退回</button>
              <button class="panel-action-button primary" :disabled="busy" type="button" @click="handleBatchApprove">批量通过</button>
            </div>
          </template>
          <template v-else>
            <p>处理当前文章</p>
            <div class="inline-actions">
              <button class="panel-action-button danger" :disabled="busy" type="button" @click="openSingleReject(focusedArticle)">退回修改</button>
              <button class="panel-action-button primary" :disabled="busy" type="button" @click="handleApprove(focusedArticle)">通过审核</button>
            </div>
          </template>
        </div>
      </section>
    </div>

    <div v-if="rejectDialog" class="dialog-backdrop" role="presentation">
      <section class="dialog-panel" role="dialog" aria-modal="true" aria-labelledby="review-reject-title" @keydown.esc="!submitting && closeRejectDialog()">
        <div class="panel-header">
          <div>
            <h3 id="review-reject-title">{{ rejectDialog.title }}</h3>
          </div>
        </div>

        <form class="dialog-form" @submit.prevent="handleRejectSubmit">
          <label class="field">
            <span>驳回原因</span>
            <textarea
              ref="reasonField"
              v-model="rejectReason"
              :disabled="submitting"
              placeholder="请填写结构化驳回原因，例如：封面与内容不符、摘要过短、存在违规描述。"
              rows="5"
            />
          </label>

          <p class="form-message">驳回后文章会退回草稿态，审核日志会记录审核人、时间和原因。</p>

          <p v-if="errorMessage" class="form-message error" role="alert">{{ errorMessage }}</p>

          <div class="dialog-actions">
            <button class="panel-action-button" :disabled="submitting" type="button" @click="closeRejectDialog">
              取消
            </button>
            <button class="panel-action-button primary" :disabled="submitting" type="submit">
              {{ submitting ? "提交中..." : "确认退回" }}
            </button>
          </div>
        </form>
      </section>
    </div>
  </section>
</template>

<script setup lang="ts">
import DOMPurify from "dompurify";
import MarkdownIt from "markdown-it";
import { computed, nextTick, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { articleCategoryMap, contentTypeMap } from "@/data/admin-config";
import {
  approveReviewArticle,
  batchReviewArticles,
  BrowserApiError,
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
const errorMessage = ref("");

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

const page = computed(() => parsePositiveInt(route.query.page, 1));
const size = computed(() => parsePositiveInt(route.query.size, 8));
const focusId = computed(() => parsePositiveInt(route.query.focus, 0));
const preview = ref<HTMLElement>();
const queueHeading = ref<HTMLElement>();
const reasonField = ref<HTMLTextAreaElement>();
const loading = ref(false);
const loadFailed = ref(false);
const contentHtml = ref("");
const contentLoading = ref(false);
const contentError = ref("");
const contentRetry = ref(0);
const busy = computed(() => submitting.value || loading.value || loadFailed.value);
const markdown = new MarkdownIt({ html: true, linkify: true });
let requestId = 0;

const focusedArticle = computed(() => {
  const articles = reviewPage.value?.list;
  return articles?.find((article) => article.id === focusId.value) ?? articles?.[0];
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
  loadFailed.value = false;
  errorMessage.value = "";
  try {
    const result = await getReviewArticlesPage({ page: page.value, size: size.value });
    if (request !== requestId) return;

    reviewPage.value = result;
    selectedIds.value = [];

    if (!result.list.length && page.value > 1) {
      await router.replace({ path: "/articles/review", query: buildQuery(Math.max(1, Math.min(page.value - 1, result.totalPages))) });
    } else if (advanceAfter !== undefined) {
      const next = result.list[Math.min(advanceAfter, result.list.length - 1)];
      await router.replace({ path: "/articles/review", query: buildQuery(page.value, next?.id) });
    }
  } catch (error) {
    if (request !== requestId) return;
    loadFailed.value = true;
    errorMessage.value = error instanceof BrowserApiError ? error.message : "审核队列读取失败，请稍后重试。";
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
    preview.value?.scrollIntoView({ block: "nearest" });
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
  const current = focusedArticle.value;
  let advanceAfter: number | undefined;
  if (current && articleIds.includes(current.id)) {
    const articles = reviewPage.value?.list ?? [];
    const currentIndex = articles.findIndex((article) => article.id === current.id);
    advanceAfter = articles.slice(0, currentIndex).filter((article) => !articleIds.includes(article.id)).length;
  }

  try {
    submitting.value = true;
    errorMessage.value = "";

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

    closeRejectDialog();
    await loadReviewPage(advanceAfter);
    await nextTick();
    preview.value?.focus({ preventScroll: true });
  } catch (error) {
    errorMessage.value = error instanceof BrowserApiError ? error.message : "审核操作失败，请稍后重试。";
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
  if (selectedIds.value.length === 0) {
    errorMessage.value = "请先选择要批量处理的文章。";
    return;
  }

  const confirmed = await confirmAction({
    title: `批量通过 ${selectedIds.value.length} 篇文章`,
    description: "这些文章会同时完成审核，请确认抽检已经完成。",
    confirmText: "确认批量通过",
    badge: "文章审核",
  });

  if (!confirmed) return;
  await runReviewAction(selectedIds.value, "APPROVE");
}

function openSingleReject(article: ReviewArticle) {
  errorMessage.value = "";
  rejectReason.value = "";
  rejectDialog.value = {
    articleIds: [article.id],
    title: `退回《${article.title}》`,
  };
}

function openBatchReject() {
  if (selectedIds.value.length === 0) {
    errorMessage.value = "请先选择要批量驳回的文章。";
    return;
  }

  errorMessage.value = "";
  rejectReason.value = "";
  rejectDialog.value = {
    articleIds: selectedIds.value,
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
    errorMessage.value = "请输入驳回原因，便于后续追溯与作者修改。";
    return;
  }

  await runReviewAction(rejectDialog.value.articleIds, "REJECT", rejectReason.value.trim());
}

watch(
  [page, size],
  () => {
    void loadReviewPage();
  },
  { immediate: true }
);
watch([focusedArticle, contentRetry], async ([article], _previous, onCleanup) => {
  contentHtml.value = "";
  contentError.value = "";
  contentLoading.value = !!article;
  if (!article) return;

  const request = new AbortController();
  onCleanup(() => request.abort());
  try {
    const { content, contentFormat } = await getReviewArticleContent(article.id, request.signal);
    if (request.signal.aborted || !content?.trim()) return;

    const html = contentFormat === "MARKDOWN" ? markdown.render(content) : content;
    contentHtml.value = DOMPurify.sanitize(html, {
      ALLOWED_TAGS: [
        "a", "audio", "blockquote", "br", "caption", "code", "del", "div", "em", "figcaption", "figure",
        "h1", "h2", "h3", "h4", "h5", "h6", "hr", "img", "li", "mark", "ol", "p", "pre", "s",
        "source", "span", "strong", "sub", "sup", "table", "tbody", "td", "tfoot", "th", "thead", "tr",
        "u", "ul", "video",
      ],
      ALLOWED_ATTR: ["alt", "colspan", "controls", "href", "rowspan", "src", "start", "title", "type"],
      ALLOW_ARIA_ATTR: false,
      ALLOW_DATA_ATTR: false,
    }).trim();
  } catch (error) {
    if (!request.signal.aborted) {
      contentError.value = error instanceof BrowserApiError ? error.message : "正文读取失败，请重试。";
    }
  } finally {
    if (!request.signal.aborted) contentLoading.value = false;
  }
});
watch(rejectDialog, (dialog) => { if (dialog) reasonField.value?.focus(); }, { flush: "post" });
</script>
