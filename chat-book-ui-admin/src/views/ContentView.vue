<template>
  <section class="page-shell">
    <section class="panel">
      <nav class="workspace-statuses" aria-label="按文章状态查看">
        <RouterLink
          v-for="option in statusOptions"
          :key="option.label"
          :to="{ path: '/articles/content', query: { ...route.query, page: undefined, status: option.status } }"
          :aria-current="(route.query.status ?? undefined) === option.status ? 'true' : undefined"
        >{{ option.label }}</RouterLink>
      </nav>
      <div class="panel-header">
        <div>
          <h2>筛选文章</h2>
        </div>
      </div>
      <div class="toolbar-grid">
        <label class="field">
          <span>关键词</span>
          <input
            v-model="filter.keyword"
            placeholder="搜索标题或摘要"
            @keydown.enter="applyFilters"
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
      </div>
      <div class="inline-actions" style="margin-top: 1rem">
        <button class="panel-action-button primary" type="button" @click="applyFilters">
          搜索
        </button>
        <button class="panel-action-button" type="button" @click="resetFilters">重置</button>
      </div>
    </section>

    <template v-if="articlePage">
      <section class="panel">
        <div class="panel-header">
          <div>
            <h2>文章 <span class="meta-line">· {{ articlePage.total }} 篇</span></h2>
          </div>
        </div>

        <div class="review-bulk-bar">
          <label class="review-select-toggle">
            <input
              :checked="allSelected"
              :indeterminate.prop="selectedIds.length > 0 && !allSelected"
              :disabled="submitting || !articlePage.list.length"
              type="checkbox"
              @change="toggleAllSelection"
            />
            <span>当前页全选</span>
          </label>
          <div v-if="selectedIds.length" class="inline-actions">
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
              class="panel-action-button primary"
              :disabled="submitting || selectedIds.length === 0"
              type="button"
              @click="handleBatchPublish"
            >
              批量发布
            </button>
            <button
              class="panel-action-button"
              :disabled="submitting || selectedIds.length === 0"
              type="button"
              @click="handleBatchUnpublish"
            >
              批量下架
            </button>
            <button
              class="panel-action-button danger"
              :disabled="submitting || selectedIds.length === 0"
              type="button"
              @click="handleBatchDelete"
            >
              批量删除
            </button>
          </div>
        </div>

        <p v-if="message" class="form-message success">{{ message }}</p>
        <p v-if="errorMessage" class="form-message error">{{ errorMessage }}</p>

        <RequestStatePanel
          v-if="articlePage.list.length === 0"
          title="没有找到符合条件的文章"
          description="尝试调整筛选条件后重新搜索。"
        />

        <div v-else class="table-wrap" tabindex="0" role="region" aria-label="文章列表">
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
                    :disabled="submitting"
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
                      article.status === 2
                        ? 'pill-safe'
                        : article.status === 1
                          ? 'pill-warn'
                          : article.status === 0
                            ? 'pill-neutral'
                            : 'pill-danger',
                    ]"
                  >
                    {{ articleStatusMap[article.status] ?? "未知" }}
                  </span>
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
                    <button
                      v-if="article.status !== 2"
                      class="table-action-button primary"
                      :disabled="submitting"
                      type="button"
                      @click="handlePublish(article)"
                    >
                      发布
                    </button>
                    <button
                      v-if="article.status === 2"
                      class="table-action-button"
                      :disabled="submitting"
                      type="button"
                      @click="handleUnpublish(article)"
                    >
                      下架
                    </button>
                    <button
                      v-if="article.status === -1"
                      class="table-action-button"
                      :disabled="submitting"
                      type="button"
                      @click="handleRestore(article)"
                    >
                      恢复
                    </button>
                    <button
                      v-if="article.status !== -1"
                      class="table-action-button danger"
                      :disabled="submitting"
                      type="button"
                      @click="handleDelete(article)"
                    >
                      删除
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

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
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { articleCategoryMap, articleStatusMap, contentTypeMap } from "@/data/admin-config";
import {
  batchDeleteArticles,
  batchPublish,
  batchUnpublish,
  BrowserApiError,
  deleteArticle,
  getContentArticlesPage,
  publishArticle,
  restoreArticle,
  unpublishArticle,
} from "@/services/admin-api";
import type { ContentArticle, ContentPageParams, PaginatedResult } from "@/types/admin";

const route = useRoute();
const router = useRouter();

const articlePage = ref<PaginatedResult<ContentArticle> | null>(null);
const selectedIds = ref<number[]>([]);
const submitting = ref(false);
const message = ref("");
const errorMessage = ref("");

const statusOptions = [
  { label: "全部", status: undefined },
  { label: "已发布", status: "2" },
  { label: "待审核", status: "1" },
  { label: "草稿", status: "0" },
  { label: "已删除", status: "-1" },
] as const;

function queryNumber(value: unknown) {
  return typeof value === "string" && value.trim() && Number.isFinite(Number(value)) ? Number(value) : null;
}

function filtersFromRoute(): ContentPageParams {
  return {
    keyword: typeof route.query.keyword === "string" ? route.query.keyword : "",
    status: queryNumber(route.query.status),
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

const allSelected = computed(
  () =>
    !!articlePage.value?.list.length &&
    articlePage.value.list.every((a) => selectedIds.value.includes(a.id))
);

function buildQuery(nextPage: number) {
  const q: Record<string, string> = {};
  if (nextPage > 1) q.page = String(nextPage);
  if (filter.value.status != null) q.status = String(filter.value.status);
  if (filter.value.category != null) q.category = String(filter.value.category);
  if (filter.value.contentType != null) q.contentType = String(filter.value.contentType);
  if (filter.value.keyword) q.keyword = filter.value.keyword;
  return q;
}

let requestId = 0;

async function loadContent() {
  const request = ++requestId;
  try {
    errorMessage.value = "";
    const result = await getContentArticlesPage({
      ...filtersFromRoute(),
      pageNo: page.value,
      pageSize: 10,
    });
    if (request !== requestId) return;
    articlePage.value = result;
    selectedIds.value = [];
    if (!result.list.length && page.value > 1) {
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
  selectedIds.value = allSelected.value ? [] : articlePage.value.list.map((a) => a.id);
}

async function runAction(fn: (id: number) => Promise<void>, id: number, label: string) {
  try {
    submitting.value = true;
    errorMessage.value = "";
    await fn(id);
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

async function runBatchAction(fn: (ids: number[]) => Promise<void>, ids: number[], label: string) {
  try {
    submitting.value = true;
    errorMessage.value = "";
    await fn(ids);
    message.value = `批量${label}成功（${ids.length} 篇）。`;
    await loadContent();
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : `批量${label}失败，请稍后重试。`;
  } finally {
    submitting.value = false;
    setTimeout(() => {
      message.value = "";
    }, 3000);
  }
}

async function handlePublish(article: ContentArticle) {
  const confirmed = await confirmAction({
    title: `发布文章 ${article.title}`,
    description: "发布后文章会进入线上可见状态，并参与前台分发与运营曝光。",
    confirmText: "确认发布",
    badge: "文章管理",
  });

  if (!confirmed) return;
  await runAction(publishArticle, article.id, "发布");
}

async function handleUnpublish(article: ContentArticle) {
  const confirmed = await confirmAction({
    title: `下架文章 ${article.title}`,
    description: "下架后文章将停止对外展示，但仍保留后台治理与恢复能力。",
    confirmText: "确认下架",
    badge: "文章管理",
    tone: "warning",
  });

  if (!confirmed) return;
  await runAction(unpublishArticle, article.id, "下架");
}

async function handleDelete(article: ContentArticle) {
  const confirmed = await confirmAction({
    title: `删除文章 ${article.title}`,
    description: "删除后文章将停止公开展示，并移入「已删除」。",
    note: "可以在「已删除」中将文章恢复为草稿。",
    confirmText: "确认删除",
    badge: "文章管理",
    tone: "danger",
  });

  if (!confirmed) return;
  await runAction(deleteArticle, article.id, "删除");
}

async function handleRestore(article: ContentArticle) {
  const confirmed = await confirmAction({
    title: `恢复《${article.title}》`,
    description: "恢复后文章回到草稿。",
    confirmText: "确认恢复",
    badge: "文章管理",
  });

  if (!confirmed) return;
  await runAction(restoreArticle, article.id, "恢复");
}

async function handleBatchPublish() {
  if (selectedIds.value.length === 0) {
    errorMessage.value = "请先选择要批量发布的文章。";
    return;
  }
  const confirmed = await confirmAction({
    title: `批量发布 ${selectedIds.value.length} 篇文章`,
    description: "这些文章会同时进入线上分发流程，请确认内容已经满足运营要求。",
    confirmText: "确认批量发布",
    badge: "文章管理",
  });

  if (!confirmed) return;
  await runBatchAction(batchPublish, [...selectedIds.value], "发布");
}

async function handleBatchUnpublish() {
  if (selectedIds.value.length === 0) {
    errorMessage.value = "请先选择要批量下架的文章。";
    return;
  }
  const confirmed = await confirmAction({
    title: `批量下架 ${selectedIds.value.length} 篇文章`,
    description: "下架后这些文章会同时停止对外展示。",
    confirmText: "确认批量下架",
    badge: "文章管理",
    tone: "warning",
  });

  if (!confirmed) return;
  await runBatchAction(batchUnpublish, [...selectedIds.value], "下架");
}

async function handleBatchDelete() {
  if (selectedIds.value.length === 0) {
    errorMessage.value = "请先选择要批量删除的文章。";
    return;
  }
  const confirmed = await confirmAction({
    title: `批量删除 ${selectedIds.value.length} 篇文章`,
    description: "这些文章将停止公开展示，并移入「已删除」。",
    note: "可以在「已删除」中将文章恢复为草稿。",
    confirmText: "确认批量删除",
    badge: "文章管理",
    tone: "danger",
  });

  if (!confirmed) return;
  await runBatchAction(batchDeleteArticles, [...selectedIds.value], "删除");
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
