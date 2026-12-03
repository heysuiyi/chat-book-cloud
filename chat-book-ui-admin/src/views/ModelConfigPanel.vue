<template>
  <section class="panel model-config" aria-labelledby="model-config-heading">
    <header class="model-config-header">
      <h2 id="model-config-heading">Agent 模型配置</h2>
      <button class="panel-action-button" type="button" :disabled="busy || loadingModels" @click="load">
        刷新配置
      </button>
    </header>

    <p v-if="notice?.area === 'load'" class="form-message error" role="alert">{{ notice.text }}</p>
    <p v-if="!config && busy" class="meta-line" role="status">正在读取模型配置…</p>

    <template v-if="config">
      <form
        class="model-default"
        aria-labelledby="model-default-heading"
        @submit.prevent="saveDefault"
      >
        <div class="model-section-heading">
          <h3 id="model-default-heading">全站默认厂商</h3>
          <p class="meta-line">当前生效：{{ activeProviderLabel }}</p>
        </div>
        <div class="model-default-controls">
          <label class="field model-field">
            <span class="sr-only">选择全站默认厂商</span>
            <select v-model="defaultProvider" :disabled="busy">
              <option v-for="item in config.providers" :key="item.id" :value="item.id">
                {{ item.label }}
              </option>
            </select>
          </label>
          <button
            class="panel-action-button"
            type="submit"
            :disabled="busy || defaultProvider === config.defaultProvider"
          >
            保存默认厂商
          </button>
        </div>
        <p
          v-if="notice?.area === 'default'"
          class="form-message model-default-notice"
          :class="{ error: notice.error }"
          role="status"
        >
          {{ notice.text }}
        </p>
      </form>

      <section class="model-provider" aria-labelledby="model-provider-heading">
        <header class="model-config-header model-provider-header">
          <h3 id="model-provider-heading">厂商配置</h3>
          <label class="field model-field model-provider-select">
            <span class="sr-only">选择要编辑的厂商</span>
            <select :value="providerId" :disabled="busy || loadingModels" @change="switchProvider">
              <option v-for="item in config.providers" :key="item.id" :value="item.id">
                {{ item.label }}
              </option>
            </select>
          </label>
        </header>

        <form
          v-if="provider"
          aria-labelledby="model-provider-heading"
          @submit.prevent="saveProvider"
        >
          <div class="model-provider-body">
            <section class="model-group" aria-labelledby="model-access-heading">
              <div class="model-section-heading">
                <h4 id="model-access-heading">接入设置</h4>
                <p class="meta-line">API Key {{ provider.configured ? "已配置" : "未配置" }}</p>
              </div>
              <label class="model-checkbox">
                <input v-model="enabled" type="checkbox" :disabled="busy" />
                启用厂商
              </label>
              <label class="field model-field">
                <span>{{ provider.configured ? "更换 API Key" : "API Key" }}</span>
                <input
                  v-model="apiKey"
                  type="password"
                  autocomplete="new-password"
                  :disabled="busy || loadingModels || clearApiKey" @input="resetCatalog"
                  :placeholder="provider.configured ? '留空保留现有密钥' : '输入 API Key'"
                />
              </label>
              <button v-if="supportsCatalog" class="panel-action-button" type="button"
                :disabled="!canQuery" @click="loadModels">
                {{ loadingModels ? "正在获取…" : catalog.length ? "刷新模型列表" : "获取模型列表" }}
              </button>
              <label v-if="provider.configured" class="model-checkbox">
                <input v-model="clearApiKey" type="checkbox" :disabled="busy || loadingModels" @change="clearChanged" />
                清除现有 API Key
              </label>
            </section>

            <section class="model-group" aria-labelledby="model-tasks-heading">
              <h4 id="model-tasks-heading">任务模型</h4>
              <template v-if="supportsCatalog">
                <p v-if="catalogError" class="form-message error" role="alert">{{ catalogError }}</p>
                <p v-else-if="!catalog.length" class="meta-line">
                  {{ clearApiKey ? "清除密钥后厂商将停用。" : "使用输入的 API Key 或已保存的密钥获取可用模型。" }}
                </p>
                <div v-if="catalog.length && !clearApiKey" class="model-task-grid">
                  <label v-for="task in tasks" :key="task.id" class="field model-field">
                    <span>{{ task.label }}</span>
                    <select v-model="models[task.id]" :disabled="busy || loadingModels">
                      <option disabled value="">选择模型</option>
                      <option v-for="model in catalog" :key="model.id" :value="model.id">
                        {{ model.label === model.id ? model.id : model.label + " (" + model.id + ")" }}
                      </option>
                    </select>
                  </label>
                </div>
              </template>
              <template v-else>
                <p class="meta-line">该厂商未提供 API Key 对应的模型列表，请填写厂商提供的模型 ID。</p>
                <div v-if="!clearApiKey" class="model-task-grid">
                  <label v-for="task in tasks" :key="task.id" class="field model-field">
                    <span>{{ task.label }}</span>
                    <input v-model.trim="models[task.id]" type="text" maxlength="128" :disabled="busy" />
                  </label>
                </div>
                <label v-if="!clearApiKey" class="field model-field">
                  <span>额外模型 ID（每行一个）</span>
                  <textarea v-model="manualModels" rows="2" :disabled="busy" />
                </label>
              </template>
            </section>
          </div>

          <footer class="model-provider-footer">
            <div class="model-provider-meta">
              <p class="meta-line">
                版本 {{ provider.version }}
                <template v-if="provider.updatedAt">
                  · 更新于 {{ new Date(provider.updatedAt).toLocaleString() }}
                  <template v-if="provider.updatedBy"> · 操作人 {{ provider.updatedBy }}</template>
                </template>
              </p>
              <p
                v-if="notice?.area === 'provider'"
                class="form-message"
                :class="{ error: notice.error }"
                role="status"
              >
                {{ notice.text }}
              </p>
            </div>
            <button class="panel-action-button primary" type="submit" :disabled="!canSave">
              保存厂商配置
            </button>
          </footer>
        </form>
      </section>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  BrowserApiError,
  getModelConfiguration,
  queryModelCatalog,
  saveModelDefault,
  saveModelProvider,
} from "@/services/admin-api";
import type { AdminCatalogModel, ModelConfiguration, ModelTaskDefaults } from "@/services/admin-api";
import { supportsModelCatalog } from "@/services/model-catalog-capability";

const tasks = [
  { id: "chat", label: "聊天模型" },
  { id: "notebook", label: "计划整理模型" },
  { id: "generate", label: "首稿生成模型" },
  { id: "optimize", label: "改写与校验模型" },
] as const;
const config = ref<ModelConfiguration>();
const providerId = ref("");
const defaultProvider = ref("");
const provider = computed(() =>
  config.value?.providers.find((item) => item.id === providerId.value)
);
const activeProviderLabel = computed(() => {
  const current = config.value;
  return (
    current?.providers.find((item) => item.id === current.defaultProvider)?.label ??
    current?.defaultProvider
  );
});
const blankModels = (): ModelTaskDefaults => ({ chat: "", notebook: "", generate: "", optimize: "" });
const models = ref(blankModels());
const catalog = ref<AdminCatalogModel[]>([]);
const catalogError = ref("");
const loadingModels = ref(false);
const enabled = ref(false);
const apiKey = ref("");
const clearApiKey = ref(false);
const manualModels = ref("");
const busy = ref(false);
const notice = ref<{ area: "load" | "default" | "provider"; text: string; error?: boolean }>();

const supportsCatalog = computed(() => supportsModelCatalog(provider.value));
const hasCredential = computed(() => Boolean(apiKey.value.trim() || provider.value?.configured));
const canQuery = computed(() => Boolean(supportsCatalog.value && hasCredential.value
  && !clearApiKey.value && !busy.value && !loadingModels.value));
const completeModels = computed(() => tasks.every(task =>
  supportsCatalog.value
    ? catalog.value.some(model => model.id === models.value[task.id])
    : Boolean(models.value[task.id])
));
const canSave = computed(() => Boolean(provider.value && !busy.value && !loadingModels.value && (
  clearApiKey.value || (!enabled.value && !apiKey.value.trim()) || (hasCredential.value && completeModels.value)
)));

function resetCatalog() {
  catalog.value = [];
  catalogError.value = "";
  if (supportsCatalog.value) models.value = blankModels();
}

function applyCatalog(next: AdminCatalogModel[], preferred: ModelTaskDefaults) {
  catalog.value = next;
  models.value = blankModels();
  for (const { id } of tasks) {
    if (next.some(model => model.id === preferred[id])) models.value[id] = preferred[id];
  }
}

async function loadModels() {
  if (!canQuery.value || !provider.value) return;
  const current = provider.value;
  const preferred = catalog.value.length ? { ...models.value }
    : current.version > 0 ? current.models : blankModels();
  const key = apiKey.value.trim() || undefined;
  resetCatalog();
  loadingModels.value = true;
  try {
    const response = await queryModelCatalog(current.id, current.version, key);
    applyCatalog(response.models, preferred);
    if (!response.models.length) catalogError.value = "该 API Key 当前没有可用的写作模型。";
  } catch (error) {
    if (error instanceof BrowserApiError && [404, 405].some(code => code === error.status || code === error.code)) {
      catalogError.value = "当前 Agent 服务尚未提供目录查询接口，请更新后端后重试。";
    } else {
      catalogError.value = error instanceof BrowserApiError ? error.message : "获取厂商模型失败";
    }
  } finally {
    loadingModels.value = false;
  }
}

function clearChanged() {
  resetCatalog();
  if (!clearApiKey.value && !apiKey.value.trim()) void loadModels();
}

function fillProvider() {
  if (!provider.value) return;
  enabled.value = provider.value.enabled;
  resetCatalog();
  if (!supportsCatalog.value) {
    models.value = provider.value.configured && provider.value.version > 0 ? { ...provider.value.models } : blankModels();
  }
  manualModels.value = provider.value.manualModels.join("\n");
  apiKey.value = "";
  clearApiKey.value = false;
}

function switchProvider(event: Event) {
  providerId.value = (event.target as HTMLSelectElement).value;
  fillProvider();
  if (notice.value?.area === "provider") notice.value = undefined;
  if (provider.value?.configured) void loadModels();
}

async function load() {
  busy.value = true;
  notice.value = undefined;
  try {
    config.value = await getModelConfiguration();
    defaultProvider.value = config.value.defaultProvider;
    providerId.value ||= defaultProvider.value;
    fillProvider();
  } catch (error) {
    notice.value = {
      area: "load",
      text: error instanceof BrowserApiError ? error.message : "读取模型配置失败",
      error: true,
    };
  } finally {
    busy.value = false;
  }
  if (provider.value?.configured) void loadModels();
}

async function saveDefault() {
  if (!config.value || busy.value || loadingModels.value) return;
  busy.value = true;
  notice.value = undefined;
  try {
    const saved = await saveModelDefault(defaultProvider.value, config.value.defaultVersion);
    config.value.defaultProvider = saved.defaultProvider;
    config.value.defaultVersion = saved.defaultVersion;
    defaultProvider.value = saved.defaultProvider;
    notice.value = { area: "default", text: "默认厂商已保存" };
  } catch (error) {
    notice.value = {
      area: "default",
      text: error instanceof BrowserApiError ? error.message : "保存默认厂商失败",
      error: true,
    };
  } finally {
    busy.value = false;
  }
}

async function saveProvider() {
  if (!canSave.value || !config.value || !provider.value) return;
  busy.value = true;
  notice.value = undefined;
  try {
    const saved = await saveModelProvider(providerId.value, {
      version: provider.value.version,
      enabled: enabled.value && !clearApiKey.value,
      models: !clearApiKey.value && completeModels.value ? { ...models.value } : undefined,
      manualModels: supportsCatalog.value ? undefined : manualModels.value
        .split("\n")
        .map((value) => value.trim())
        .filter(Boolean),
      apiKey: clearApiKey.value ? undefined : apiKey.value.trim() || undefined,
      clearApiKey: clearApiKey.value,
    });
    config.value.providers = config.value.providers.map((item) =>
      item.id === saved.id ? saved : item
    );
    const verifiedCatalog = catalog.value;
    fillProvider();
    if (saved.configured && verifiedCatalog.length) applyCatalog(verifiedCatalog, saved.models);
    notice.value = { area: "provider", text: "厂商配置已保存" };
  } catch (error) {
    notice.value = {
      area: "provider",
      text: error instanceof BrowserApiError ? error.message : "保存厂商配置失败",
      error: true,
    };
  } finally {
    busy.value = false;
  }
}

onMounted(load);
</script>

<style scoped>
.model-config {
  container-type: inline-size;
}

.model-config-header,
.model-provider-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
}

.model-config-header h2 {
  font-size: 1.125rem;
}

.model-default {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 22rem);
  align-items: center;
  gap: 10px 20px;
  padding: 14px 16px;
  border: 1px solid var(--cb-border-subtle);
  border-radius: var(--cb-radius-base);
  background: var(--cb-section-surface);
}

.model-section-heading,
.model-provider-meta {
  display: grid;
  gap: 4px;
}

.model-default-controls {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
}

.model-default-notice {
  grid-column: span 2;
}

.model-provider {
  border-top: 1px solid var(--cb-border-subtle);
}

.model-provider-header {
  padding-block: 14px;
}

.model-provider-select {
  width: min(100%, 15rem);
}

.model-provider-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.85fr);
  border: 1px solid var(--cb-border-subtle);
  border-radius: var(--cb-radius-base);
}

.model-group {
  display: grid;
  align-content: start;
  gap: 12px;
  min-width: 0;
  padding: clamp(14px, 2vw, 22px);
}

.model-group + .model-group {
  border-inline-start: 1px solid var(--cb-border-subtle);
}

.model-group h4 {
  font-size: 0.9rem;
}

.model-task-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
}

.model-field {
  min-width: 0;
  gap: 5px;
}

.model-field :is(input, select, textarea) {
  width: 100%;
  min-height: 38px;
  padding: 7px 10px;
  border-radius: var(--cb-radius-base);
}

.model-field textarea {
  resize: vertical;
}

.model-checkbox {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 0.875rem;
}

.model-checkbox input {
  width: 1rem;
  height: 1rem;
  accent-color: var(--cb-primary);
}

.model-provider-footer {
  padding-top: 14px;
}

.model-provider-meta {
  flex: 1 1 15rem;
  overflow-wrap: anywhere;
}

@container (width <= 650px) {
  .model-default,
  .model-provider-body {
    grid-template-columns: minmax(0, 1fr);
  }

  .model-default-notice {
    grid-column: auto;
  }

  .model-group + .model-group {
    border-block-start: 1px solid var(--cb-border-subtle);
    border-inline-start: 0;
  }
}

@container (width <= 360px) {
  .model-task-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .model-provider-select,
  .model-provider-footer button {
    width: 100%;
  }
}
</style>
