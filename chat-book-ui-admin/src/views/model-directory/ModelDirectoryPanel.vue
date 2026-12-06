<template>
  <section class="page-shell directory-panel" aria-labelledby="workspace-page-title">
    <Teleport defer to="#workspace-actions">
      <button class="panel-action-button" type="button" :disabled="busy" @click="refresh">
        {{ loading ? "读取中…" : "刷新目录" }}
      </button>
    </Teleport>
    <div v-if="directory && error" class="directory-feedback" data-tone="danger" role="alert">{{ error }}</div>
    <div v-else-if="notice" class="directory-feedback" data-tone="success" role="status">
      {{ notice }}
    </div>
    <template v-if="directory">
      <div
        v-if="!directory.state.managed"
        class="directory-feedback directory-inline directory-publish"
        data-tone="warning"
      >
        <div>
          <strong>目录待发布</strong>
          <p>确认默认厂商的任务模型可用后发布。</p>
        </div>
        <div class="directory-inline">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="submit('/import', 'POST', {}, '已核对并导入旧配置')"
          >
            导入旧配置
          </button>
          <button
            class="directory-button"
            data-variant="primary"
            type="button"
            :disabled="busy || !defaultsReady(directory.state.defaultProviderId, directory)"
            @click="submit('/activate', 'POST', {}, '渠道目录已发布')"
          >
            发布目录
          </button>
        </div>
      </div>

      <div v-if="directory.providers.length" class="directory-workspace">
        <nav class="directory-providers" aria-label="厂商">
          <span class="directory-provider-label">厂商</span>
          <button
            v-for="provider in directory.providers"
            :key="provider.id"
            class="directory-provider"
            type="button"
            :aria-pressed="providerId === provider.id"
            :disabled="busy"
            @click="selectProvider(provider.id)"
          >
            <span class="directory-provider-name">
              {{ provider.displayName }}
              <span
                v-if="directory.state.defaultProviderId === provider.id"
                class="directory-badge"
                data-tone="accent"
                >默认</span
              >
            </span>
            <span v-if="!provider.enabled" class="directory-muted">已下架</span>
          </button>
        </nav>

        <div v-if="selectedProvider" class="directory-content">
          <nav
            ref="viewNavigation"
            class="directory-tabs directory-navigation"
            aria-label="厂商配置"
          >
            <button
              v-for="item in views"
              :key="item.id"
              type="button"
              :aria-pressed="view === item.id"
              :disabled="busy"
              @click="view = item.id"
            >
              {{ item.label }}
            </button>
          </nav>

          <ModelRouteOverview
            v-if="view === 'overview'"
            :key="`overview:${providerId}`"
            :directory="directory"
            :provider="selectedProvider"
            :busy="busy"
            @open-model="openModel"
            @open-channel="openChannel"
            @open-defaults="openView('defaults')"
          />
          <ChannelSettings
            v-else-if="view === 'channels'"
            :key="`channels:${providerId}`"
            v-model:selected-id="channelId"
            :directory="directory"
            :provider="selectedProvider"
            :busy="busy"
            :error="error"
            :submit="submit"
            @open-model="openModel"
          />
          <ModelSettings
            v-else-if="view === 'models'"
            :key="`models:${providerId}`"
            v-model:selected-id="modelId"
            :directory="directory"
            :provider="selectedProvider"
            :busy="busy"
            :error="error"
            :submit="submit"
            @open-channel="openChannel"
          />
          <ProviderSettings
            v-else-if="view === 'defaults'"
            :key="`defaults:${providerId}`"
            :directory="directory"
            :provider="selectedProvider"
            :busy="busy"
            :error="error"
            :submit="submit"
          />
        </div>
      </div>
      <RequestStatePanel v-else title="暂无厂商" />
    </template>
    <RequestStatePanel v-else-if="error" state="error" title="模型目录加载失败"
      :description="error" @retry="refresh" />
    <RequestStatePanel v-else state="loading" title="正在读取模型目录…" />
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from "vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { BrowserApiError, requestModelDirectory } from "@/services/admin-api";
import ChannelSettings from "./ChannelSettings.vue";
import ModelRouteOverview from "./ModelRouteOverview.vue";
import ModelSettings from "./ModelSettings.vue";
import ProviderSettings from "./ProviderSettings.vue";
import { defaultsReady, type ModelDirectory, type SubmitChange } from "./model-directory";

const views = [
  { id: "overview", label: "路由总览" },
  { id: "channels", label: "渠道" },
  { id: "models", label: "模型" },
  { id: "defaults", label: "任务默认项" },
] as const;
const view = ref<(typeof views)[number]["id"]>("overview");
const viewNavigation = ref<HTMLElement>();
const directory = ref<ModelDirectory>();
const providerId = ref("");
const channelId = ref<number | null>(null);
const modelId = ref<number | null>(null);
const loading = ref(false);
const saving = ref(false);
const error = ref("");
const notice = ref("");
const busy = computed(() => loading.value || saving.value);
const selectedProvider = computed(() =>
  directory.value?.providers.find((provider) => provider.id === providerId.value)
);

function selectProvider(id: string) {
  if (id === providerId.value) return;
  providerId.value = id;
  channelId.value = null;
  modelId.value = null;
  error.value = "";
  notice.value = "";
}

function openChannel(id: number) {
  channelId.value = id;
  void openView("channels");
}

function openModel(id: number) {
  modelId.value = id;
  void openView("models");
}

async function openView(id: (typeof views)[number]["id"]) {
  view.value = id;
  await nextTick();
  viewNavigation.value?.querySelector<HTMLButtonElement>('button[aria-pressed="true"]')?.focus();
}

async function refresh() {
  if (loading.value) return false;
  loading.value = true;
  error.value = "";
  try {
    const next = await requestModelDirectory<ModelDirectory>();
    directory.value = next;
    if (!next.providers.some((provider) => provider.id === providerId.value)) {
      const defaultProvider = next.providers.find(
        (provider) => provider.id === next.state.defaultProviderId
      );
      selectProvider(defaultProvider?.id ?? next.providers[0]?.id ?? "");
    }
    return true;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "读取渠道目录失败";
    return false;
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
    await requestModelDirectory(
      path,
      method,
      payload === undefined
        ? undefined
        : {
            ...payload,
            revision: directory.value.state.revision,
          }
    );
    if (!(await refresh())) {
      error.value = "操作已提交，但目录刷新失败。请刷新后再继续。";
      return false;
    }
    await nextTick();
    notice.value = success;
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
