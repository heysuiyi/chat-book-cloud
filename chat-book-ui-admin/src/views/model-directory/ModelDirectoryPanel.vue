<template>
  <section class="page-shell directory-panel" aria-labelledby="workspace-page-title">
    <Teleport defer to="#workspace-actions">
      <button class="panel-action-button" type="button" :disabled="busy" @click="refresh">
        {{ loading ? "读取中…" : "刷新目录" }}
      </button>
    </Teleport>

    <template v-if="directory && selectedProvider">
      <div v-if="!directory.state.managed" class="directory-feedback directory-bar" data-tone="warning">
        <div>
          <strong>目录待发布</strong>
          <p>如有旧配置，请先导入，再核对各启用厂商的任务模型。</p>
          <p v-if="!defaultProvider">请在「任务默认」设置服务端默认厂商。</p>
          <p v-else-if="!defaultsReady(defaultProvider.id, directory)">
            默认厂商 {{ defaultProvider.displayName }} 仍有任务缺少可调用的模型。
            <button type="button" class="directory-link" :disabled="busy"
              @click="selectProvider(defaultProvider.id); openView('defaults')">前往检查</button>
          </p>
        </div>
        <div class="directory-inline">
          <button class="directory-button" type="button" :disabled="busy"
            @click="submit('/import', 'POST', {}, '已核对并导入旧配置')">导入旧配置</button>
          <button class="directory-button" data-variant="primary" type="button"
            :disabled="busy || !defaultsReady(directory.state.defaultProviderId, directory)"
            @click="submit('/activate', 'POST', {}, '渠道目录已发布')">发布目录</button>
        </div>
      </div>

      <div class="directory-workspace">
        <div class="directory-bar directory-scope">
          <label class="directory-inline">厂商
            <select :value="providerId" :disabled="busy"
              @change="selectProvider(($event.target as HTMLSelectElement).value)">
              <option v-for="provider in directory.providers" :key="provider.id" :value="provider.id">
                {{ provider.displayName }}{{ provider.id === defaultProvider?.id ? " · 默认" : "" }}{{ provider.enabled ? "" : " · 已下架" }}
              </option>
            </select>
          </label>
          <div class="directory-inline">
            <span v-if="directory.state.managed" class="directory-status" data-tone="success">目录已发布</span>
            <button type="button" class="directory-link" :disabled="busy" @click="openView('defaults')">
              {{ selectedProvider.enabled ? '厂商设置' : '厂商已下架，前往启用' }}
            </button>
          </div>
        </div>

        <nav ref="viewNavigation" class="directory-navigation" aria-label="厂商配置">
          <button v-for="(item,index) in views" :key="item.id" type="button"
            :aria-pressed="view === item.id" :disabled="busy" @click="openView(item.id)">
            <span v-if="item.id !== 'overview'" class="directory-step" aria-hidden="true">{{ index + 1 }}</span>
            <svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <rect x="3" y="9" width="6" height="6" rx="1.5"/><rect x="15" y="3" width="6" height="6" rx="1.5"/><rect x="15" y="15" width="6" height="6" rx="1.5"/><path d="M9 12h3M15 6h-3v12h3"/>
            </svg>
            <span>{{ item.label }}</span>
            <small v-if="item.id !== 'overview'">{{item.count}}/{{item.total}} {{item.unit}}</small>
          </button>
        </nav>

        <div v-if="error || notice" class="directory-feedback directory-bar directory-message"
          :data-tone="error ? 'danger' : 'success'" :role="error ? 'alert' : 'status'">
          {{ error || notice }}
          <button type="button" class="directory-link" aria-label="关闭提示" @click="error = notice = ''">关闭</button>
        </div>

        <div :key="providerId" class="directory-content">
          <ChannelSettings v-if="view === 'channels'" v-model:selected-id="channelId"
            v-bind="context" @open-model="openModel" @open-defaults="openView('defaults')" />
          <ModelSettings v-else-if="view === 'models'" v-model:selected-id="modelId"
            v-bind="context" @open-channel="openChannel" @open-defaults="openView('defaults')" />
          <ProviderSettings v-else-if="view === 'defaults'" v-bind="context"
            @open-model="openModel" />
          <ModelRouteOverview v-else :directory="directory" :provider="selectedProvider" :busy="busy"
            @open-model="openModel" @open-channel="openChannel" @open-defaults="openView('defaults')" />
        </div>
      </div>
    </template>
    <RequestStatePanel v-else-if="directory" title="暂无厂商" />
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
import { available, defaultsReady, taskDefaultId, tasks, type ModelDirectory, type SubmitChange } from "./model-directory";

type View = "channels" | "models" | "defaults" | "overview";
const view = ref<View>("channels");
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

const views = computed(() => {
  const current = directory.value!;
  const channels = current.channels.filter((item) => item.providerId === providerId.value);
  const models = current.models.filter((item) => item.providerId === providerId.value);
  const ready = new Set(models.filter((item) => available(item, current)).map((item) => item.id));
  const assigned = tasks.filter((task) => {
    const id = taskDefaultId(current, providerId.value, task.id);
    return id !== undefined && ready.has(id);
  });
  return [
    { id: "channels", label: "渠道接入", count: channels.filter((item) => item.enabled).length, total: channels.length, unit: "已启用" },
    { id: "models", label: "对外模型", count: ready.size, total: models.length, unit: "可调用" },
    { id: "defaults", label: "任务默认", count: assigned.length, total: tasks.length, unit: "可调用" },
    { id: "overview", label: "路由总览" },
  ] as const;
});
const context = computed(() => ({
  provider: selectedProvider.value!,
  directory: directory.value!,
  busy: busy.value,
  error: error.value,
  submit,
}));
const defaultProvider = computed(() =>
  directory.value?.providers.find((item) => item.id === directory.value?.state.defaultProviderId)
);

function selectProvider(id: string) {
  if (id === providerId.value) return;
  providerId.value = id;
  channelId.value = null;
  modelId.value = null;
  error.value = "";
  notice.value = "";
}

function openChannel(id?: number) {
  if (id !== undefined) channelId.value = id;
  void openView("channels");
}

function openModel(id?: number) {
  if (id !== undefined) modelId.value = id;
  void openView("models");
}

async function openView(id: View) {
  if (busy.value) return;
  view.value = id;
  notice.value = "";
  error.value = "";
  await nextTick();
  viewNavigation.value?.querySelector<HTMLButtonElement>('button[aria-pressed="true"]')?.focus();
}

async function refresh() {
  if (loading.value) return false;
  loading.value = true;
  error.value = "";
  notice.value = "";
  try {
    const next = await requestModelDirectory<ModelDirectory>();
    directory.value = next;
    if (!next.providers.some((provider) => provider.id === providerId.value)) {
      selectProvider(defaultProvider.value?.id ?? next.providers[0]?.id ?? "");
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
