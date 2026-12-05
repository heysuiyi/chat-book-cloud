<template>
  <section id="author-tag-mappings" class="panel">
    <div class="panel-header">
      <div>
        <h2>作者标签映射</h2>
        <p class="meta-line">将作者标签映射到系统标签，并同步到使用该作者标签的已有文章。</p>
      </div>
    </div>

    <form class="mapping-search" @submit.prevent="searchMappings">
      <label class="field">
        <span>作者标签</span>
        <input v-model.trim="keyword" placeholder="搜索作者标签" />
      </label>
      <button class="panel-action-button" type="submit" :disabled="loading || opening">搜索</button>
    </form>

    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="listError" class="form-message error" role="alert">{{ listError }}</p>
    <p v-if="loading" class="meta-line" role="status">正在加载作者标签…</p>

    <template v-else-if="mappings">
      <div class="inline-actions mapping-actions">
        <span class="meta-line" aria-live="polite">已选 {{ selectedAuthorTagIds.length }} 项</span>
        <button
          class="panel-action-button primary"
          type="button"
          :disabled="!selectedAuthorTagIds.length || opening"
          @click="openBatchEditor"
        >
          批量映射
        </button>
      </div>
      <div class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th class="selection-cell" scope="col">
                <input
                  type="checkbox"
                  aria-label="选择当前页的全部作者标签"
                  :checked="allSelected"
                  :indeterminate.prop="selectedAuthorTagIds.length > 0 && !allSelected"
                  :disabled="!mappings.list.length || opening"
                  @change="togglePageSelection"
                />
              </th>
              <th>作者标签</th>
              <th>文章数</th>
              <th>映射的系统标签</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!mappings.list.length">
              <td colspan="5">未找到作者标签。</td>
            </tr>
            <tr v-for="mapping in mappings.list" :key="mapping.authorTagId">
              <td class="selection-cell">
                <input
                  v-model="selectedAuthorTagIds"
                  type="checkbox"
                  :value="mapping.authorTagId"
                  :aria-label="`选择作者标签「${mapping.authorTagName}」`"
                  :disabled="opening"
                />
              </td>
              <td>{{ mapping.authorTagName }}</td>
              <td class="mono">{{ mapping.articleCount }}</td>
              <td>{{ mapping.systemTags.map((tag) => tag.name).join("、") || "未映射" }}</td>
              <td>
                <button class="table-action-button" type="button" :disabled="opening" @click="openEditor({ mode: 'single', mapping })">
                  编辑映射
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <PaginationControls
        label="标签映射分页"
        :page="mappings.pageNo"
        :total="mappings.total"
        :total-pages="mappings.totalPages"
        @change="changePage"
      />
    </template>

    <div v-if="editor" class="dialog-backdrop" @click.self="closeEditor">
      <section class="dialog-panel" role="dialog" aria-modal="true" aria-labelledby="tag-mapping-title" @keydown.esc="closeEditor">
        <div class="panel-header">
          <h3 id="tag-mapping-title">{{ editor.mode === "single" ? "编辑作者标签映射" : "批量映射" }}</h3>
        </div>
        <form class="dialog-form" @submit.prevent="saveAndApply">
          <div v-if="editor.mode === 'single'" class="field">
            <span>作者标签</span>
            <strong>{{ editor.mapping.authorTagName }}</strong>
          </div>
          <p v-else class="meta-line">
            为选中的 {{ editor.authorTagIds.length }} 个作者标签追加系统标签，并同步已有文章。
          </p>
          <fieldset :disabled="saving || mappingSaved">
            <legend>系统标签</legend>
            <p v-if="!options.length" class="meta-line">请先启用要映射的系统标签。</p>
            <div class="tag-options">
              <label v-for="tag in options" :key="tag.id">
                <input v-model="selectedSystemTagIds" type="checkbox" :value="tag.id" />
                <span>{{ tag.name }} <small class="meta-line">{{ tag.dimension }}{{ tag.status === "ACTIVE" ? "" : " · 已停用" }}</small></span>
              </label>
            </div>
          </fieldset>
          <p v-if="hasSelectedDisabledTag" class="meta-line">请取消选择已停用的标签后再保存。</p>
          <p v-if="editorError" class="form-message error" role="alert">{{ editorError }}</p>
          <div class="dialog-actions">
            <button class="panel-action-button" type="button" :disabled="saving" @click="closeEditor">关闭</button>
            <button class="panel-action-button primary" type="submit" :disabled="!canSave">
              {{ saving ? "处理中…" : mappingSaved ? "重试同步" : editor.mode === "batch" ? "批量添加并同步" : "保存并同步文章" }}
            </button>
          </div>
        </form>
      </section>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import {
  applyTagMapping,
  batchAddTagMappings,
  BrowserApiError,
  getSystemTagList,
  getTagMappingsPage,
  updateTagMapping,
} from "@/services/admin-api";
import type { AdminSystemTag, AdminTagMapping, PaginatedResult } from "@/types/admin";

type Editor = { mode: "single"; mapping: AdminTagMapping } | { mode: "batch"; authorTagIds: number[] };

const emit = defineEmits<{ applied: [] }>();
const keyword = ref("");
const appliedKeyword = ref("");
const mappings = ref<PaginatedResult<AdminTagMapping>>();
const loading = ref(false);
const opening = ref(false);
const saving = ref(false);
const listError = ref("");
const editorError = ref("");
const message = ref("");
const editor = ref<Editor>();
const options = ref<AdminSystemTag[]>([]);
const selectedAuthorTagIds = ref<number[]>([]);
const selectedSystemTagIds = ref<number[]>([]);
const mappingSaved = ref(false);

const allSelected = computed(() => {
  const pageSize = mappings.value?.list.length ?? 0;
  return pageSize > 0 && selectedAuthorTagIds.value.length === pageSize;
});
const hasSelectedDisabledTag = computed(() =>
  options.value.some((tag) => tag.status !== "ACTIVE" && selectedSystemTagIds.value.includes(tag.id)),
);
const canSave = computed(() =>
  !saving.value && !hasSelectedDisabledTag.value &&
  (editor.value?.mode === "single" || selectedSystemTagIds.value.length > 0),
);

function togglePageSelection(event: Event) {
  const { checked } = event.target as HTMLInputElement;
  selectedAuthorTagIds.value = checked ? mappings.value?.list.map((mapping) => mapping.authorTagId) ?? [] : [];
}

function searchMappings() {
  if (!loading.value && !opening.value) void loadMappings(1, keyword.value);
}

function changePage(nextPage: number) {
  if (!opening.value) void loadMappings(nextPage, appliedKeyword.value);
}

async function loadMappings(page = 1, search = keyword.value) {
  loading.value = true;
  listError.value = "";
  try {
    mappings.value = await getTagMappingsPage(page, 10, search);
    appliedKeyword.value = search;
    selectedAuthorTagIds.value = [];
  } catch (error) {
    listError.value = error instanceof BrowserApiError ? error.message : "作者标签读取失败，请重新搜索。";
  } finally {
    loading.value = false;
  }
}

function openBatchEditor() {
  if (selectedAuthorTagIds.value.length) {
    void openEditor({ mode: "batch", authorTagIds: [...selectedAuthorTagIds.value] });
  }
}

async function openEditor(nextEditor: Editor) {
  opening.value = true;
  listError.value = "";
  message.value = "";
  try {
    const activeTags = await getSystemTagList();
    const activeIds = new Set(activeTags.map((tag) => tag.id));
    const currentTags = nextEditor.mode === "single" ? nextEditor.mapping.systemTags : [];
    options.value = [...activeTags, ...currentTags.filter((tag) => !activeIds.has(tag.id))];
    selectedSystemTagIds.value = currentTags.map((tag) => tag.id);
    mappingSaved.value = false;
    editorError.value = "";
    editor.value = nextEditor;
  } catch (error) {
    listError.value = error instanceof BrowserApiError ? error.message : "系统标签读取失败，请重试。";
  } finally {
    opening.value = false;
  }
}

function closeEditor() {
  if (!saving.value) {
    editor.value = undefined;
  }
}

async function saveAndApply() {
  if (!editor.value || !canSave.value) return;

  const target = editor.value;
  saving.value = true;
  editorError.value = "";
  try {
    if (target.mode === "batch") {
      await batchAddTagMappings(target.authorTagIds, selectedSystemTagIds.value);
      message.value = `已为 ${target.authorTagIds.length} 个作者标签添加映射并同步文章。`;
    } else {
      const { authorTagId } = target.mapping;
      if (!mappingSaved.value) {
        await updateTagMapping(authorTagId, selectedSystemTagIds.value);
        mappingSaved.value = true;
      }
      await applyTagMapping(authorTagId);
      message.value = "映射已保存，已有文章的系统标签已同步。";
    }
    editor.value = undefined;
    selectedAuthorTagIds.value = [];
    emit("applied");
    await loadMappings(mappings.value?.pageNo, appliedKeyword.value);
  } catch (error) {
    const detail = error instanceof BrowserApiError ? error.message : "请稍后重试。";
    if (mappingSaved.value) {
      editorError.value = `映射已保存，文章同步失败。${detail}`;
      await loadMappings(mappings.value?.pageNo, appliedKeyword.value);
    } else {
      editorError.value = `映射保存失败。${detail}`;
    }
  } finally {
    saving.value = false;
  }
}

onMounted(() => loadMappings());
</script>

<style scoped>
.mapping-search {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 0.75rem;
}

.mapping-actions {
  justify-content: flex-end;
}

.selection-cell {
  width: 1%;
}

.tag-options {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 12rem), 1fr));
  gap: 0.5rem;
  max-height: 16rem;
  margin-top: 0.5rem;
  overflow: auto;
}

.tag-options label {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  padding: 0.5rem;
  border: 1px solid var(--cb-border-subtle);
  border-radius: 0.5rem;
  cursor: pointer;
}
</style>
