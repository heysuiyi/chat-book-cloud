<template>
  <section class="page-shell">
    <WorkspaceFilters aria-label="标签管理">
      <div class="tag-toolbar">
        <nav class="workspace-statuses" aria-label="标签工作区">
          <RouterLink to="/tags" :aria-current="!showAuthors ? 'page' : undefined"
            >平台标签</RouterLink
          >
          <RouterLink to="/tags/author" :aria-current="showAuthors ? 'page' : undefined"
            >作者标签归类</RouterLink
          >
        </nav>
        <button
          v-if="!showAuthors"
          class="panel-action-button primary"
          type="button"
          @click="openCreateDialog"
        >
          新建平台标签
        </button>
      </div>

      <form
        class="tag-filters"
        role="search"
        :aria-label="showAuthors ? '筛选作者标签' : '筛选平台标签'"
        @submit.prevent="searchTags"
      >
        <label class="field tag-search">
          <span>关键词</span>
          <input
            v-model="keyword"
            :placeholder="showAuthors ? '搜索作者使用的标签' : '搜索标签名称或说明'"
          />
        </label>
        <label v-if="showAuthors" class="field">
          <span>归类状态</span>
          <select :value="authorStatus" @change="filterAuthors">
            <option value="">待归类</option>
            <option value="mapped">已归类</option>
            <option value="all">全部</option>
          </select>
        </label>
        <template v-else>
          <label class="field">
            <span>标签分组</span>
            <select :value="dimension || ''" @change="updateCatalogFilter('dimension', $event)">
              <option value="">全部分组</option>
              <option v-for="kind in visibleKinds" :key="kind.value" :value="kind.value">
                {{ kind.label }}
              </option>
            </select>
          </label>
          <label class="field">
            <span>状态</span>
            <select :value="status || ''" @change="updateCatalogFilter('status', $event)">
              <option value="">全部状态</option>
              <option value="ACTIVE">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
        </template>
        <button class="panel-action-button" type="submit">搜索</button>
      </form>
    </WorkspaceFilters>

    <TagMappingPanel v-if="showAuthors" :keyword="appliedKeyword" :mapped="mapped" />
    <template v-else>
      <p v-if="message" class="form-message success" role="status">{{ message }}</p>
      <RequestStatePanel
        v-if="errorMessage"
        state="error"
        title="平台标签读取失败"
        :description="errorMessage"
        @retry="loadSystemTags"
      />
      <RequestStatePanel v-else-if="loading" state="loading" title="正在读取平台标签…" />
      <RequestStatePanel
        v-else-if="!tagPage?.list.length"
        title="没有符合条件的标签"
        description="可以调整筛选条件或新建平台标签。"
      />
      <section v-else class="tag-catalog" aria-label="平台标签列表">
        <p class="meta-line">共 {{ tagPage.total }} 个标签</p>
        <ul class="tag-cards" role="list">
          <li v-for="tag in tagPage.list" :key="tag.id" class="panel tag-card">
            <header class="tag-card-heading">
              <h2>{{ tag.name }}</h2>
              <span class="pill" :class="tag.status === 'ACTIVE' ? 'pill-safe' : 'pill-neutral'">
                {{ tag.status === "ACTIVE" ? "已启用" : "已停用" }}
              </span>
            </header>
            <p class="tag-kind">{{ tagKindLabel(tag.dimension) }}</p>
            <p v-if="tag.description" class="tag-description">{{ tag.description }}</p>
            <footer class="tag-card-footer">
              <span class="meta-line">关联 {{ tag.articleCount ?? 0 }} 篇文章</span>
              <button
                class="table-action-button"
                type="button"
                :aria-label="'编辑标签 ' + tag.name"
                @click="openEditDialog(tag)"
              >
                编辑
              </button>
            </footer>
          </li>
        </ul>
        <PaginationControls
          label="平台标签分页"
          :page="tagPage.pageNo"
          :total="tagPage.total"
          :total-pages="tagPage.totalPages"
          @change="changePage"
        />
      </section>
    </template>

    <AdminFormDialog
      v-if="dialogOpen"
      :title="form.id === undefined ? '新建平台标签' : '编辑平台标签'"
      :busy="saving"
      close-on-backdrop
      @close="dialogOpen = false"
    >
      <form class="dialog-form" @submit.prevent="saveTag">
        <label class="field">
          <span>名称</span>
          <input v-model.trim="form.name" maxlength="32" required autofocus />
        </label>
        <div class="dialog-grid">
          <label class="field">
            <span>标签分组</span>
            <select v-model="form.dimension">
              <option v-for="kind in formKinds" :key="kind.value" :value="kind.value">
                {{ kind.label }}
              </option>
            </select>
          </label>
          <label class="field">
            <span>状态</span>
            <select v-model="form.status">
              <option value="ACTIVE">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
        </div>
        <p v-if="form.id !== undefined && form.status === 'DISABLED'" class="meta-line">
          停用后，标签会从文章展示和可选归类中隐藏，已有归类和读者关注记录会保留。
        </p>
        <label class="field">
          <span>使用说明</span>
          <textarea
            v-model.trim="form.description"
            maxlength="255"
            rows="3"
            placeholder="说明哪些文章适合使用该标签"
          />
        </label>
        <details v-if="form.id !== undefined" class="tag-advanced">
          <summary>高级设置</summary>
          <div class="dialog-grid">
            <label class="field"
              ><span>显示排序</span
              ><input v-model.number="form.sort" type="number" min="0" required
            /></label>
            <label class="field"
              ><span>推荐权重</span
              ><input
                v-model.number="form.recommendWeight"
                type="number"
                min="0"
                step="0.01"
                required
            /></label>
          </div>
          <button
            class="table-action-button danger"
            type="button"
            :disabled="saving"
            @click="deleteTag"
          >
            删除标签
          </button>
        </details>
        <p v-if="dialogError" class="form-message error" role="alert">{{ dialogError }}</p>
        <div class="dialog-actions">
          <button
            class="panel-action-button"
            :disabled="saving"
            type="button"
            @click="dialogOpen = false"
          >
            取消
          </button>
          <button class="panel-action-button primary" :disabled="saving" type="submit">
            {{ saving ? "保存中…" : "保存标签" }}
          </button>
        </div>
      </form>
    </AdminFormDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import {
  createSystemTag,
  deleteSystemTag,
  getSystemTagsPage,
  updateSystemTag,
} from "@/services/admin-api";
import type { AdminSystemTag, AdminSystemTagFormValues, PaginatedResult } from "@/types/admin";
import TagMappingPanel from "./TagMappingPanel.vue";
import { filterTagKinds, tagKindLabel, tagKinds } from "./tag-kinds";

const route = useRoute();
const router = useRouter();
const showAuthors = computed(
  () => route.path === "/tags/author" || route.hash === "#author-tag-mappings"
);
const authorStatus = computed(() =>
  typeof route.query.mapping === "string" ? route.query.mapping : ""
);
const mapped = computed(() =>
  authorStatus.value === "all" ? undefined : authorStatus.value === "mapped"
);
const appliedKeyword = computed(() =>
  typeof route.query.keyword === "string" ? route.query.keyword : ""
);
const dimension = computed(() =>
  typeof route.query.dimension === "string" ? route.query.dimension : undefined
);
const status = computed(() =>
  typeof route.query.status === "string" ? route.query.status : undefined
);
const page = computed(() => positiveInteger(route.query.page, 1));
const size = computed(() => positiveInteger(route.query.size, 12));
const keyword = ref("");

const initialForm: AdminSystemTagFormValues = {
  name: "",
  code: "",
  dimension: "topic",
  description: "",
  status: "ACTIVE",
  sort: 100,
  recommendWeight: 1,
};
const form = ref<AdminSystemTagFormValues>({ ...initialForm });
const savedTag = ref<AdminSystemTag>();
const formKinds = computed(() =>
  tagKinds.some((kind) => kind.value === form.value.dimension)
    ? tagKinds
    : [...tagKinds, { value: form.value.dimension, label: tagKindLabel(form.value.dimension) }]
);
const visibleKinds = computed(() =>
  dimension.value && !filterTagKinds.some((kind) => kind.value === dimension.value)
    ? [...filterTagKinds, { value: dimension.value, label: tagKindLabel(dimension.value) }]
    : filterTagKinds
);
const tagPage = ref<PaginatedResult<AdminSystemTag>>();
const loading = ref(false);
const saving = ref(false);
const dialogOpen = ref(false);
const dialogError = ref("");
const message = ref("");
const errorMessage = ref("");
let requestId = 0;

function positiveInteger(value: unknown, fallback: number) {
  const numeric = Number(value);
  return Number.isSafeInteger(numeric) && numeric > 0 ? numeric : fallback;
}

function searchTags() {
  void router.push({
    path: showAuthors.value ? "/tags/author" : "/tags",
    query: {
      ...route.query,
      page: undefined,
      keyword: keyword.value.trim() || undefined,
    },
  });
}

function filterAuthors(event: Event) {
  const mapping = (event.target as HTMLSelectElement).value || undefined;
  void router.push({ path: "/tags/author", query: { ...route.query, page: undefined, mapping } });
}

function updateCatalogFilter(key: "dimension" | "status", event: Event) {
  const value = (event.target as HTMLSelectElement).value || undefined;
  void router.push({ path: "/tags", query: { ...route.query, page: undefined, [key]: value } });
}

function changePage(nextPage: number) {
  void router.push({
    path: "/tags",
    query: { ...route.query, page: nextPage === 1 ? undefined : nextPage },
  });
}

async function loadSystemTags() {
  const request = ++requestId;
  loading.value = true;
  errorMessage.value = "";
  try {
    const result = await getSystemTagsPage({
      page: page.value,
      size: size.value,
      keyword: appliedKeyword.value || null,
      dimension: dimension.value,
      status: status.value,
    });
    if (request !== requestId || showAuthors.value) return;
    if (result.pageNo > result.totalPages) {
      changePage(result.totalPages);
      return;
    }
    tagPage.value = result;
  } catch (error) {
    if (request === requestId)
      errorMessage.value = error instanceof Error ? error.message : "请稍后重试。";
  } finally {
    if (request === requestId) loading.value = false;
  }
}

function openCreateDialog() {
  savedTag.value = undefined;
  form.value = { ...initialForm };
  dialogError.value = "";
  dialogOpen.value = true;
}

function openEditDialog(tag: AdminSystemTag) {
  savedTag.value = tag;
  form.value = {
    id: tag.id,
    name: tag.name,
    code: tag.code,
    dimension: tag.dimension,
    description: tag.description ?? "",
    status: tag.status,
    sort: tag.sort,
    recommendWeight: tag.recommendWeight,
  };
  dialogError.value = "";
  dialogOpen.value = true;
}

async function saveTag() {
  if (saving.value) return;
  if (!form.value.name.trim()) {
    dialogError.value = "请输入标签名称。";
    return;
  }
  saving.value = true;
  dialogError.value = "";
  try {
    const creating = form.value.id === undefined;
    const reactivating = savedTag.value?.status === "DISABLED" && form.value.status === "ACTIVE";
    await (creating ? createSystemTag(form.value) : updateSystemTag(form.value));
    message.value = reactivating
      ? "平台标签已重新启用。"
      : creating ? "平台标签已创建。" : "平台标签已更新。";
    dialogOpen.value = false;
    await loadSystemTags();
  } catch (error) {
    dialogError.value = error instanceof Error ? error.message : "标签保存失败，请稍后重试。";
  } finally {
    saving.value = false;
  }
}

async function deleteTag() {
  const tag = savedTag.value;
  if (!tag || saving.value) return;
  const confirmed = await confirmAction({
    title: `删除平台标签「${tag.name}」`,
    description: "删除会永久移除文章关联、作者标签归类及读者对该主题的关注记录。",
    confirmText: "删除标签",
    badge: "标签管理",
    tone: "danger",
  });
  if (!confirmed) return;
  saving.value = true;
  dialogError.value = "";
  try {
    await deleteSystemTag(tag.id);
    dialogOpen.value = false;
    message.value = "平台标签已删除。";
    await loadSystemTags();
  } catch (error) {
    dialogError.value = error instanceof Error ? error.message : "删除失败，请稍后重试。";
  } finally {
    saving.value = false;
  }
}

watch(
  [showAuthors, appliedKeyword],
  () => {
    keyword.value = appliedKeyword.value;
  },
  { immediate: true }
);
watch(
  [showAuthors, page, size, dimension, status, appliedKeyword],
  () => {
    if (!showAuthors.value) void loadSystemTags();
  },
  { immediate: true }
);
</script>

<style scoped>
.tag-toolbar,
.tag-card-heading,
.tag-card-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}

.tag-toolbar [aria-current="page"] {
  color: var(--cb-nav-active-text);
  background: var(--cb-nav-active-bg);
}

.tag-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 10px;
}

.tag-filters .field {
  flex: 1 1 9rem;
  min-width: 0;
}

.tag-filters .tag-search {
  flex: 2 1 17rem;
}

.tag-catalog,
.tag-cards,
.tag-advanced {
  display: grid;
  gap: 12px;
}

.tag-cards {
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 16rem), 1fr));
}

.tag-cards .tag-card {
  gap: 8px;
  overflow-wrap: anywhere;
}

.tag-card-heading h2 {
  font-size: 1rem;
}

.tag-kind,
.tag-description {
  color: var(--cb-text-secondary);
  font-size: 0.85rem;
}

.tag-kind {
  width: fit-content;
  padding: 2px 8px;
  border-radius: var(--cb-radius-base);
  background: var(--cb-workspace-table-stripe);
}

.tag-card-footer {
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--cb-border-subtle);
}

.tag-advanced summary {
  cursor: pointer;
}

.tag-advanced > :not(summary) {
  margin-top: 10px;
}
</style>
