<template>
  <ModelConfigPanel v-if="legacyOnly" />
  <section v-else class="panel directory-panel" aria-labelledby="directory-heading">
    <header class="panel-header directory-header">
      <div>
        <h2 id="directory-heading">Agent 模型管理</h2>
        <p v-if="directory">
          <strong>{{ directory.state.managed ? "渠道目录已启用" : "创作端正在使用旧配置" }}</strong>
          <span> · 配置版本 {{ directory.state.revision }}</span>
        </p>
      </div>
      <button type="button" :disabled="busy" @click="refresh">刷新</button>
    </header>
    <p v-if="error" role="alert" class="directory-error">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="loading && !directory" role="status">正在读取模型目录…</p>

    <template v-if="directory">
      <div v-if="!directory.state.managed" class="directory-actions">
        <button type="button" :disabled="busy" @click="submit('/import', 'POST', {}, '已核对和导入旧配置')">
          导入旧配置
        </button>
        <button type="button" :disabled="busy || !directory.state.defaultProviderId"
          @click="submit('/activate', 'POST', {}, '渠道目录已启用')">
          启用渠道目录
        </button>
      </div>
      <div class="directory-navigation">
        <nav aria-label="模型管理">
          <button v-for="item in views" :key="item.id" type="button" :aria-pressed="view === item.id"
            @click="view = item.id">{{ item.label }}</button>
        </nav>
        <label>
          当前厂商
          <select v-model="providerId" :disabled="busy">
            <option v-for="provider in directory.providers" :key="provider.id" :value="provider.id">
              {{ provider.displayName }}
            </option>
          </select>
        </label>
      </div>
      <ProviderSettings v-if="view === 'providers' && selectedProvider" :directory="directory"
        :provider="selectedProvider" :busy="busy" :submit="submit" />
      <ChannelSettings v-if="view === 'channels' && selectedProvider" :key="providerId"
        :directory="directory" :provider="selectedProvider" :busy="busy" :submit="submit" />
      <ModelSettings v-if="view === 'models' && selectedProvider" :key="providerId"
        :directory="directory" :provider="selectedProvider" :busy="busy" :submit="submit" />
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { BrowserApiError, requestModelDirectory } from "@/services/admin-api";
import ModelConfigPanel from "@/views/ModelConfigPanel.vue";
import ChannelSettings from "./ChannelSettings.vue";
import ModelSettings from "./ModelSettings.vue";
import ProviderSettings from "./ProviderSettings.vue";
import type { ModelDirectory, SubmitChange } from "./model-directory";

const views = [
  { id: "providers", label: "厂商与默认模型" },
  { id: "channels", label: "渠道" },
  { id: "models", label: "模型" },
];
const view = ref("providers");
const directory = ref<ModelDirectory>();
const providerId = ref("");
const legacyOnly = ref(false);
const loading = ref(false);
const saving = ref(false);
const error = ref("");
const notice = ref("");
const busy = computed(() => loading.value || saving.value);
const selectedProvider = computed(() => directory.value?.providers.find((provider) => provider.id === providerId.value));

async function refresh() {
  loading.value = true;
  error.value = "";
  try {
    const next = await requestModelDirectory<ModelDirectory>();
    directory.value = next;
    if (!next.providers.some((provider) => provider.id === providerId.value)) {
      providerId.value = next.state.defaultProviderId || next.providers[0]?.id || "";
    }
  } catch (cause) {
    if (!directory.value && cause instanceof BrowserApiError && (cause.status === 404 || cause.code === 404)) {
      legacyOnly.value = true;
    } else {
      error.value = cause instanceof Error ? cause.message : "读取渠道目录失败";
    }
  } finally {
    loading.value = false;
  }
}

const submit: SubmitChange = async (path, method, payload, success) => {
  if (!directory.value || busy.value) return false;
  saving.value = true;
  error.value = "";
  notice.value = "";
  try {
    await requestModelDirectory(path, method, payload === undefined ? undefined : {
      ...payload, revision: directory.value.state.revision,
    });
    notice.value = success;
    await refresh();
    return true;
  } catch (cause) {
    if (cause instanceof BrowserApiError && cause.status === 409) await refresh();
    error.value = cause instanceof Error ? cause.message : "保存失败";
    return false;
  } finally {
    saving.value = false;
  }
};

onMounted(refresh);
</script>

<style src="./model-directory.css"></style>
