<template>
  <section class="page-shell">
    <div class="workspace-intro">
        <h1>维护标签</h1>
        <p>文章数统计已关联的文章。可通过下方的「作者标签映射」为已有文章同步系统标签。</p>
      </div>

    <section class="panel">
      <div class="panel-header">
        <div>
          <h2>系统标签 <span v-if="systemTagPage" class="meta-line">· {{ systemTagPage.total }} 个</span></h2>
        </div>
        <div class="inline-actions">
          <a class="panel-action-button" href="#author-tag-mappings">作者标签映射</a>
          <button class="panel-action-button" type="button" @click="loadSystemTags">刷新</button>
          <button class="panel-action-button primary" type="button" @click="openCreateDialog">新增系统标签</button>
        </div>
      </div>

      <div class="toolbar-grid">
        <label class="field">
          <span>标签维度</span>
          <select :value="currentDimension || 'all'" @change="handleDimensionChange">
            <option value="all">全部维度</option>
            <option v-for="dimension in dimensionOptions" :key="dimension" :value="dimension">{{ dimension }}</option>
          </select>
        </label>
        <label class="field">
          <span>状态</span>
          <select :value="currentStatus || 'all'" @change="handleStatusChange">
            <option value="all">全部状态</option>
            <option value="ACTIVE">启用</option>
            <option value="DISABLED">停用</option>
          </select>
        </label>
        <label class="field">
          <span>关键词</span>
          <input :value="currentKeyword" placeholder="搜索名称 / 编码 / 描述" @change="handleKeywordChange" @keydown.enter.prevent="handleKeywordChange" />
        </label>
      </div>

      <p v-if="message" class="form-message success">{{ message }}</p>
      <p v-if="errorMessage" class="form-message error">{{ errorMessage }}</p>

      <div v-if="systemTagPage" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>名称</th>
              <th>编码</th>
              <th>维度</th>
              <th>状态</th>
              <th>排序 / 权重</th>
              <th>文章数</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="systemTagPage.list.length === 0">
              <td class="text-cb-text-secondary py-8 text-center" colspan="7">当前筛选条件下没有系统标签记录。</td>
            </tr>
            <tr v-for="tag in systemTagPage.list" :key="tag.id">
              <td>
                <div class="title-cell">
                  <strong>{{ tag.name }}</strong>
                  <span>{{ tag.description || "未填写描述" }}</span>
                </div>
              </td>
              <td class="mono">{{ tag.code }}</td>
              <td><span class="pill pill-neutral">{{ tag.dimension }}</span></td>
              <td>
                <span :class="['pill', tag.status === 'ACTIVE' ? 'pill-safe' : 'pill-danger']">
                  {{ tag.status === "ACTIVE" ? "启用" : tag.status === "DISABLED" ? "停用" : tag.status }}
                </span>
              </td>
              <td class="mono">{{ tag.sort }} / {{ tag.recommendWeight }}</td>
              <td class="mono">{{ tag.articleCount ?? 0 }}</td>
              <td>
                <div class="inline-actions">
                  <button class="table-action-button" type="button" @click="openEditDialog(tag)">编辑</button>
                  <button class="table-action-button danger" type="button" :disabled="submitting" @click="handleDelete(tag)">
                    删除
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <PaginationControls
        v-if="systemTagPage"
        label="系统标签分页"
        :page="systemTagPage.pageNo"
        :total="systemTagPage.total"
        :total-pages="systemTagPage.totalPages"
        @change="handlePageChange"
      />
    </section>

    <TagMappingPanel @applied="loadSystemTags" />

    <AdminFormDialog
      v-if="dialogOpen"
      :title="dialogMode === 'create' ? '新增系统标签' : '编辑系统标签'"
      :busy="submitting"
      close-on-backdrop
      @close="dialogOpen = false"
    >
      <template #header-actions>
        <button
          class="header-icon-button"
          type="button"
          aria-label="关闭"
          :disabled="submitting"
          @click="dialogOpen = false"
        >×</button>
      </template>

      <form class="dialog-form" @submit.prevent="handleSubmit">
        <label class="field">
          <span>标签名称</span>
          <input v-model="formValues.name" autofocus />
        </label>

        <div class="dialog-grid">
          <label class="field">
            <span>稳定编码</span>
            <input v-model="formValues.code" />
          </label>
          <label class="field">
            <span>维度</span>
            <select v-model="formValues.dimension">
              <option v-for="dimension in dimensionOptions" :key="dimension" :value="dimension">{{ dimension }}</option>
            </select>
          </label>
        </div>

        <label class="field">
          <span>描述</span>
          <textarea v-model="formValues.description" rows="3" />
        </label>

        <div class="dialog-grid">
          <label class="field">
            <span>状态</span>
            <select v-model="formValues.status">
              <option value="ACTIVE">启用</option>
              <option value="DISABLED">停用</option>
            </select>
          </label>
          <label class="field">
            <span>排序</span>
            <input v-model.number="formValues.sort" min="0" type="number" />
          </label>
        </div>

        <label class="field">
          <span>推荐权重</span>
          <input v-model.number="formValues.recommendWeight" min="0" step="0.1" type="number" />
        </label>

        <p v-if="errorMessage" class="form-message error" role="alert">{{ errorMessage }}</p>

        <div class="dialog-actions">
          <button class="panel-action-button" type="button" :disabled="submitting" @click="dialogOpen = false">取消</button>
          <button class="panel-action-button primary" :disabled="submitting" type="submit">
            {{ submitting ? "提交中..." : dialogMode === "create" ? "创建系统标签" : "保存修改" }}
          </button>
        </div>
      </form>
    </AdminFormDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import TagMappingPanel from "./TagMappingPanel.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import {
  BrowserApiError,
  createSystemTag,
  deleteSystemTag,
  getSystemTagsPage,
  updateSystemTag,
} from "@/services/admin-api";
import type { AdminSystemTag, AdminSystemTagFormValues, PaginatedResult } from "@/types/admin";

type DialogMode = "create" | "edit";

const route = useRoute();
const router = useRouter();

const dimensionOptions = ["topic", "stack", "scene", "intent", "audience"];

const initialFormState: AdminSystemTagFormValues = {
  name: "",
  code: "",
  dimension: "topic",
  description: "",
  status: "ACTIVE",
  sort: 100,
  recommendWeight: 1,
};

const systemTagPage = ref<PaginatedResult<AdminSystemTag> | null>(null);
const dialogOpen = ref(false);
const dialogMode = ref<DialogMode>("create");
const formValues = ref<AdminSystemTagFormValues>({ ...initialFormState });
const submitting = ref(false);
const message = ref("");
const errorMessage = ref("");

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

const page = computed(() => parsePositiveInt(route.query.page, 1));
const size = computed(() => parsePositiveInt(route.query.size, 12));
const currentDimension = computed(() => (typeof route.query.dimension === "string" ? route.query.dimension : undefined));
const currentStatus = computed(() => (typeof route.query.status === "string" ? route.query.status : undefined));
const currentKeyword = computed(() => (typeof route.query.keyword === "string" ? route.query.keyword : ""));

function buildQuery(nextPage = page.value, overrides?: Partial<Record<"dimension" | "status" | "keyword", string | undefined>>) {
  const { dimension, status, keyword } = {
    dimension: currentDimension.value,
    status: currentStatus.value,
    keyword: currentKeyword.value,
    ...overrides,
  };
  return {
    ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    ...(size.value !== 12 ? { size: String(size.value) } : {}),
    ...(dimension ? { dimension } : {}),
    ...(status ? { status } : {}),
    ...(keyword ? { keyword } : {}),
  };
}

async function loadSystemTags() {
  try {
    errorMessage.value = "";
    systemTagPage.value = await getSystemTagsPage({
      page: page.value,
      size: size.value,
      keyword: currentKeyword.value || null,
      dimension: currentDimension.value || null,
      status: currentStatus.value || null,
    });
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : "系统标签数据读取失败，请稍后重试。";
  }
}

function openCreateDialog() {
  dialogMode.value = "create";
  formValues.value = { ...initialFormState };
  message.value = "";
  errorMessage.value = "";
  dialogOpen.value = true;
}

function openEditDialog(tag: AdminSystemTag) {
  dialogMode.value = "edit";
  formValues.value = {
    id: tag.id,
    name: tag.name,
    code: tag.code,
    dimension: tag.dimension,
    description: tag.description || "",
    status: tag.status,
    sort: tag.sort,
    recommendWeight: tag.recommendWeight,
  };
  message.value = "";
  errorMessage.value = "";
  dialogOpen.value = true;
}

function handlePageChange(nextPage: number) {
  router.push({ path: "/tags", query: buildQuery(nextPage) });
}

function handleDimensionChange(event: Event) {
  const value = (event.target as HTMLSelectElement).value;
  router.push({ path: "/tags", query: buildQuery(1, { dimension: value === "all" ? undefined : value }) });
}

function handleStatusChange(event: Event) {
  const value = (event.target as HTMLSelectElement).value;
  router.push({ path: "/tags", query: buildQuery(1, { status: value === "all" ? undefined : value }) });
}

function handleKeywordChange(event: Event) {
  const value = (event.target as HTMLInputElement).value.trim();
  router.push({ path: "/tags", query: buildQuery(1, { keyword: value || undefined }) });
}

async function handleSubmit() {
  if (!formValues.value.name.trim()) {
    errorMessage.value = "系统标签名称不能为空。";
    return;
  }
  if (!formValues.value.code.trim()) {
    errorMessage.value = "系统标签编码不能为空。";
    return;
  }

  try {
    submitting.value = true;
    errorMessage.value = "";

    const payload = {
      ...formValues.value,
      name: formValues.value.name.trim(),
      code: formValues.value.code.trim(),
      dimension: formValues.value.dimension.trim(),
      description: formValues.value.description?.trim() || "",
    };

    if (dialogMode.value === "create") {
      await createSystemTag(payload);
      message.value = "系统标签已创建。";
    } else {
      await updateSystemTag(payload);
      message.value = "系统标签已更新。";
    }

    dialogOpen.value = false;
    await loadSystemTags();
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : "系统标签操作失败，请稍后重试。";
  } finally {
    submitting.value = false;
  }
}

async function handleDelete(tag: AdminSystemTag) {
  const confirmed = await confirmAction({
    title: `删除系统标签「${tag.name}」`,
    description: "删除后会同时影响映射关系、推荐语义和后台治理视图。",
    note: "建议先确认没有正在使用该系统标签的映射配置或人工修正记录。",
    confirmText: "确认删除",
    badge: "System Tag",
    tone: "danger",
  });

  if (!confirmed) {
    return;
  }

  try {
    submitting.value = true;
    errorMessage.value = "";
    await deleteSystemTag(tag.id);
    message.value = "系统标签已删除。";

    if (systemTagPage.value && systemTagPage.value.list.length === 1 && page.value > 1) {
      router.push({ path: "/tags", query: buildQuery(page.value - 1) });
      return;
    }

    await loadSystemTags();
  } catch (error) {
    errorMessage.value =
      error instanceof BrowserApiError ? error.message : "删除失败，请稍后重试。";
  } finally {
    submitting.value = false;
  }
}

watch([page, size, currentDimension, currentStatus, currentKeyword], loadSystemTags, { immediate: true });
</script>
