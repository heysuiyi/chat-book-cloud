<template>
  <section class="panel">
    <div class="panel-header">
      <h2>Agent 模型配置</h2>
      <button class="panel-action-button" type="button" :disabled="busy" @click="load">刷新配置</button>
    </div>
    <p v-if="message" class="form-message" role="status">{{ message }}</p>
    <template v-if="config">
      <form class="stack-item" @submit.prevent="saveDefault">
        <label>全站默认厂商
          <select v-model="defaultProvider" :disabled="busy">
            <option v-for="item in config.providers" :key="item.id" :value="item.id">{{ item.label }}</option>
          </select>
        </label>
        <button class="panel-action-button" type="submit" :disabled="busy">保存默认厂商</button>
      </form>
      <label>编辑厂商
        <select :value="providerId" :disabled="busy" @change="switchProvider">
          <option v-for="item in config.providers" :key="item.id" :value="item.id">{{ item.label }}</option>
        </select>
      </label>
      <form v-if="provider" class="stack-item model-fields" @submit.prevent="saveProvider">
        <p class="meta-line">API Key {{ provider.configured ? '已配置' : '未配置' }} · 版本 {{ provider.version }}</p>
        <p v-if="provider.updatedAt" class="meta-line">更新于 {{ new Date(provider.updatedAt).toLocaleString() }} · 操作人 {{ provider.updatedBy }}</p>
        <label><input v-model="enabled" type="checkbox" :disabled="busy"> 启用厂商</label>
        <label>更换 API Key
          <input v-model="apiKey" type="password" autocomplete="new-password" :disabled="busy || clearApiKey" placeholder="留空保留现有密钥">
        </label>
        <label v-if="provider.configured"><input v-model="clearApiKey" type="checkbox" :disabled="busy"> 清除现有 API Key</label>
        <label v-for="task in tasks" :key="task.id">{{ task.label }}
          <input v-model.trim="models[task.id]" type="text" maxlength="128" :disabled="busy" required>
        </label>
        <label>手动加入目录的模型 ID（每行一个）
          <textarea v-model="manualModels" rows="3" :disabled="busy" />
        </label>
        <button class="panel-action-button" type="submit" :disabled="busy">保存厂商配置</button>
      </form>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { BrowserApiError, getModelConfiguration, saveModelDefault, saveModelProvider } from "@/services/admin-api";
import type { ModelConfiguration, ModelTaskDefaults } from "@/services/admin-api";

const tasks = [
  { id: "chat", label: "聊天模型" },
  { id: "notebook", label: "计划整理模型" },
  { id: "generate", label: "首稿生成模型" },
  { id: "optimize", label: "改写与校验模型" },
] as const;
const config = ref<ModelConfiguration>();
const providerId = ref("");
const defaultProvider = ref("");
const provider = computed(() => config.value?.providers.find(item => item.id === providerId.value));
const models = ref<ModelTaskDefaults>({ chat: "", notebook: "", generate: "", optimize: "" });
const enabled = ref(false);
const apiKey = ref("");
const clearApiKey = ref(false);
const manualModels = ref("");
const busy = ref(false);
const message = ref("");

function fillProvider() {
  if (!provider.value) return;
  enabled.value = provider.value.enabled;
  models.value = { ...provider.value.models };
  manualModels.value = provider.value.manualModels.join("\n");
  apiKey.value = "";
  clearApiKey.value = false;
}

function switchProvider(event: Event) {
  providerId.value = (event.target as HTMLSelectElement).value;
  fillProvider();
  message.value = "";
}

async function load() {
  busy.value = true;
  message.value = "";
  try {
    config.value = await getModelConfiguration();
    defaultProvider.value = config.value.defaultProvider;
    providerId.value ||= defaultProvider.value;
    fillProvider();
  } catch (error) {
    message.value = error instanceof BrowserApiError ? error.message : "读取模型配置失败";
  } finally {
    busy.value = false;
  }
}

async function saveDefault() {
  if (!config.value) return;
  busy.value = true;
  message.value = "";
  try {
    config.value = await saveModelDefault(defaultProvider.value, config.value.defaultVersion);
    defaultProvider.value = config.value.defaultProvider;
    fillProvider();
    message.value = "默认厂商已保存";
  } catch (error) {
    message.value = error instanceof BrowserApiError ? error.message : "保存默认厂商失败";
  } finally {
    busy.value = false;
  }
}

async function saveProvider() {
  if (!config.value || !provider.value) return;
  busy.value = true;
  message.value = "";
  try {
    const saved = await saveModelProvider(providerId.value, {
      version: provider.value.version,
      enabled: enabled.value,
      models: { ...models.value },
      manualModels: manualModels.value.split("\n").map(value => value.trim()).filter(Boolean),
      apiKey: clearApiKey.value ? undefined : apiKey.value || undefined,
      clearApiKey: clearApiKey.value,
    });
    config.value.providers = config.value.providers.map(item => item.id === saved.id ? saved : item);
    fillProvider();
    message.value = "厂商配置已保存";
  } catch (error) {
    message.value = error instanceof BrowserApiError ? error.message : "保存厂商配置失败";
  } finally {
    apiKey.value = "";
    busy.value = false;
  }
}

onMounted(load);
</script>

<style scoped>
.model-fields { display: grid; gap: .65rem; margin-block-start: .65rem; }
label { display: flex; flex-wrap: wrap; align-items: center; gap: .4rem .75rem; }
input:not([type="checkbox"]), select, textarea {
  min-width: min(18rem, 100%);
  border: 1px solid var(--border-color, #b5c2c5);
  border-radius: .35rem;
  padding: .35rem .5rem;
  background: transparent;
  color: inherit;
}
button { justify-self: start; }
</style>
