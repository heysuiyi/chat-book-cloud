<template>
  <section class="panel author-tags" aria-label="作者标签列表">
    <header class="panel-header">
      <div>
        <h2>
          作者标签 <span v-if="mappings" class="meta-line">· {{ mappings.total }} 个</span>
        </h2>
        <p class="meta-line">为作者使用的词关联平台标签，保存后同步已有文章。</p>
      </div>
      <div class="inline-actions">
        <span v-if="selectedAuthorTagIds.length" class="meta-line" aria-live="polite"
          >已选 {{ selectedAuthorTagIds.length }} 项</span
        >
        <button
          class="panel-action-button primary"
          type="button"
          :disabled="!canActOnSelection"
          @click="openBatchEditor"
        >
          批量归类
        </button>
        <button
          class="panel-action-button"
          type="button"
          :disabled="!canActOnSelection"
          @click="syncSelectedMappings"
        >
          {{ syncing ? "同步中…" : "重新同步文章" }}
        </button>
      </div>
    </header>
    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="syncError" class="form-message error" role="alert">{{ syncError }}</p>
    <RequestStatePanel
      v-if="listError"
      state="error"
      title="作者标签读取失败"
      :description="listError"
      @retry="loadMappings(mappings?.pageNo)"
    />
    <RequestStatePanel v-else-if="loading" state="loading" title="正在读取作者标签…" />
    <RequestStatePanel
      v-else-if="!mappings?.list.length"
      :title="mapped === false && !keyword ? '当前没有待归类的作者标签' : '没有符合条件的作者标签'"
    />

    <template v-else>
      <label class="review-select-toggle">
        <input
          type="checkbox"
          :checked="allSelected"
          :indeterminate.prop="partiallySelected"
          :disabled="opening || syncing"
          @change="togglePageSelection"
        />
        全选本页
      </label>
      <ul class="author-tag-list" role="list">
        <li v-for="mapping in mappings.list" :key="mapping.authorTagId" class="author-tag-row">
          <input
            v-model="selectedAuthorTagIds"
            type="checkbox"
            :value="mapping.authorTagId"
            :aria-label="'选择作者标签 ' + mapping.authorTagName"
            :disabled="opening || syncing"
          />
          <div class="author-tag-name">
            <strong>{{ mapping.authorTagName }}</strong>
            <span class="meta-line">{{ mapping.articleCount }} 篇文章</span>
          </div>
          <div class="inline-actions">
            <span v-if="!mapping.systemTags.length" class="meta-line">待归类</span>
            <span v-for="tag in mapping.systemTags" :key="tag.id" class="pill pill-neutral">
              {{ tag.name }}{{ tag.status === "ACTIVE" ? "" : "（已停用）" }}
            </span>
          </div>
          <button
            class="table-action-button"
            type="button"
            :disabled="opening || syncing"
            @click="openEditor({ mode: 'single', mapping })"
          >
            {{ mapping.systemTags.length ? "编辑归类" : "归类" }}
          </button>
        </li>
      </ul>
      <PaginationControls
        label="作者标签分页"
        :page="mappings.pageNo"
        :total="mappings.total"
        :total-pages="mappings.totalPages"
        @change="changePage"
      />
    </template>

    <AdminFormDialog
      v-if="editor"
      :title="
        editor.mode === 'single'
          ? '归类「' + editor.mapping.authorTagName + '」'
          : '批量归类作者标签'
      "
      :busy="saving"
      close-on-backdrop
      @close="editor = undefined"
    >
      <form class="dialog-form" @submit.prevent="saveMappings">
        <p v-if="editor.mode === 'batch'" class="meta-line">
          为选中的 {{ editor.authorTagIds.length }} 个作者标签追加平台标签。
        </p>
        <label class="field">
          <span>搜索平台标签</span>
          <input v-model.trim="tagSearch" type="search" placeholder="搜索名称或分组" />
        </label>
        <fieldset :disabled="saving">
          <legend>平台标签 · 已选 {{ selectedSystemTagIds.length }} 个</legend>
          <p v-if="!filteredOptions.length" class="meta-line">
            {{ options.length ? "没有匹配的平台标签。" : "请先创建并启用平台标签。" }}
          </p>
          <div class="tag-options">
            <label v-for="tag in filteredOptions" :key="tag.id">
              <input
                v-model="selectedSystemTagIds"
                type="checkbox"
                :value="tag.id"
                :disabled="tag.status !== 'ACTIVE' && !selectedSystemTagIds.includes(tag.id)"
              />
              <span
                >{{ tag.name }}
                <small class="meta-line"
                  >{{ tagKindLabel(tag.dimension)
                  }}{{ tag.status === "ACTIVE" ? "" : " · 已停用" }}</small
                ></span
              >
            </label>
          </div>
        </fieldset>
        <p v-if="hasSelectedDisabledTag" class="meta-line">请先移除已停用的平台标签。</p>
        <p v-if="editorError" class="form-message error" role="alert">{{ editorError }}</p>
        <div class="dialog-actions">
          <button
            class="panel-action-button"
            type="button"
            :disabled="saving"
            @click="editor = undefined"
          >
            取消
          </button>
          <button class="panel-action-button primary" type="submit" :disabled="!canSave">
            {{ saving ? "同步中…" : "保存并同步文章" }}
          </button>
        </div>
      </form>
    </AdminFormDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import {
  batchAddTagMappings,
  getSystemTagList,
  getTagMappingsPage,
  syncTagMappings,
  updateTagMapping,
} from "@/services/admin-api";
import type { AdminSystemTag, AdminTagMapping, PaginatedResult } from "@/types/admin";
import { tagKindLabel } from "./tag-kinds";

type Editor =
  | { mode: "single"; mapping: AdminTagMapping }
  | { mode: "batch"; authorTagIds: number[] };

const props = defineProps<{ keyword: string; mapped?: boolean }>();
const mappings = ref<PaginatedResult<AdminTagMapping>>();
const loading = ref(false);
const opening = ref(false);
const saving = ref(false);
const syncing = ref(false);
const listError = ref("");
const editorError = ref("");
const syncError = ref("");
const message = ref("");
const editor = ref<Editor>();
const options = ref<AdminSystemTag[]>([]);
const tagSearch = ref("");
const selectedAuthorTagIds = ref<number[]>([]);
const selectedSystemTagIds = ref<number[]>([]);
let requestId = 0;

const canActOnSelection = computed(
  () => selectedAuthorTagIds.value.length > 0 && !opening.value && !loading.value && !syncing.value && !listError.value
);
const allSelected = computed(
  () =>
    !!selectedAuthorTagIds.value.length &&
    selectedAuthorTagIds.value.length === mappings.value?.list.length
);
const partiallySelected = computed(
  () => selectedAuthorTagIds.value.length > 0 && !allSelected.value
);
const filteredOptions = computed(() => {
  const query = tagSearch.value.toLowerCase();
  return options.value.filter(
    (tag) =>
      tag.name.toLowerCase().includes(query) ||
      tagKindLabel(tag.dimension).toLowerCase().includes(query)
  );
});
const hasSelectedDisabledTag = computed(() =>
  options.value.some(
    (tag) => tag.status !== "ACTIVE" && selectedSystemTagIds.value.includes(tag.id)
  )
);
const canSave = computed(
  () =>
    !saving.value &&
    !hasSelectedDisabledTag.value &&
    (editor.value?.mode === "single" || selectedSystemTagIds.value.length > 0)
);

function togglePageSelection(event: Event) {
  const { checked } = event.target as HTMLInputElement;
  selectedAuthorTagIds.value = checked
    ? (mappings.value?.list.map((mapping) => mapping.authorTagId) ?? [])
    : [];
}

function changePage(page: number) {
  if (!opening.value && !loading.value && !syncing.value) void loadMappings(page);
}

async function loadMappings(page = 1) {
  const request = ++requestId;
  loading.value = true;
  listError.value = "";
  try {
    let result = await getTagMappingsPage(page, 10, props.keyword, props.mapped);
    if (request !== requestId) return;
    if (result.pageNo > result.totalPages) {
      result = await getTagMappingsPage(result.totalPages, 10, props.keyword, props.mapped);
    }
    if (request !== requestId) return;
    mappings.value = result;
    selectedAuthorTagIds.value = [];
  } catch (error) {
    if (request === requestId)
      listError.value = error instanceof Error ? error.message : "请稍后重试。";
  } finally {
    if (request === requestId) loading.value = false;
  }
}

function openBatchEditor() {
  if (selectedAuthorTagIds.value.length) {
    void openEditor({ mode: "batch", authorTagIds: [...selectedAuthorTagIds.value] });
  }
}

async function syncSelectedMappings() {
  const authorTagIds = [...selectedAuthorTagIds.value];
  if (!authorTagIds.length || syncing.value) return;

  const confirmed = await confirmAction({
    title: "重新同步文章的平台标签？",
    description: `按现有归类重建所选 ${authorTagIds.length} 个作者标签关联文章的自动标签，保留手工添加的标签。`,
    confirmText: "确认同步",
    badge: "标签管理",
  });
  if (!confirmed || syncing.value) return;

  syncing.value = true;
  message.value = "";
  syncError.value = "";
  try {
    const result = await syncTagMappings(authorTagIds);
    if (!result) {
      message.value = "文章标签同步完成。";
    } else if (!result.removedRelations && !result.rebuiltRelations) {
      message.value = "同步完成，没有需要清理或重建的自动标签关联。";
    } else {
      message.value = `同步完成，清理 ${result.removedRelations} 条旧关联，重建 ${result.rebuiltRelations} 条关联。`;
    }
  } catch (error) {
    syncError.value = error instanceof Error ? error.message : "文章标签同步失败，请稍后重新同步。";
  } finally {
    syncing.value = false;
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
    tagSearch.value = "";
    editorError.value = "";
    editor.value = nextEditor;
  } catch (error) {
    listError.value = error instanceof Error ? error.message : "平台标签读取失败，请重试。";
  } finally {
    opening.value = false;
  }
}

async function saveMappings() {
  const target = editor.value;
  if (!target || !canSave.value) return;
  saving.value = true;
  editorError.value = "";
  try {
    if (target.mode === "batch") {
      await batchAddTagMappings(target.authorTagIds, selectedSystemTagIds.value);
      message.value = `已归类 ${target.authorTagIds.length} 个作者标签，并同步已有文章。`;
    } else {
      await updateTagMapping(target.mapping.authorTagId, selectedSystemTagIds.value);
      message.value = "归类已保存，已有文章已同步。";
    }
    editor.value = undefined;
    await loadMappings(mappings.value?.pageNo);
  } catch (error) {
    editorError.value = error instanceof Error ? error.message : "归类保存失败，请稍后重试。";
  } finally {
    saving.value = false;
  }
}

watch(
  () => [props.keyword, props.mapped],
  () => {
    syncError.value = "";
    return loadMappings();
  },
  { immediate: true }
);
</script>

<style scoped>
.author-tag-list {
  display: grid;
  gap: 6px;
}

.author-tag-row {
  display: grid;
  grid-template-columns: auto minmax(9rem, 1fr) minmax(0, 2fr) auto;
  align-items: center;
  gap: 8px 14px;
  padding: 10px 12px;
  border-radius: var(--cb-radius-base);
  background: var(--cb-workspace-table-stripe);
  overflow-wrap: anywhere;
}

.author-tag-row .pill {
  white-space: normal;
}

.author-tag-name {
  display: grid;
}

.tag-options {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 12rem), 1fr));
  gap: 8px;
  max-height: 16rem;
  margin-top: 8px;
  overflow: auto;
}

.tag-options label {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border: 1px solid var(--cb-border-subtle);
  border-radius: var(--cb-radius-base);
}

@media (width <= 600px) {
  .author-tag-row {
    grid-template-columns: auto minmax(0, 1fr) auto;
  }

  .author-tag-row .inline-actions {
    grid-column: 2 / -1;
    grid-row: 2;
  }
}
</style>
