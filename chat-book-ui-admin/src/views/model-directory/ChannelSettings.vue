<template>
  <section class="directory-section">
    <div class="directory-actions">
      <label>
        渠道
        <select v-model="selectedId" :disabled="busy || discovering">
          <option :value="null">新增渠道</option>
          <option v-for="channel in channels" :key="channel.id" :value="channel.id">{{ channel.name }}</option>
        </select>
      </label>
      <button v-if="selected" type="button" :disabled="busy || discovering" @click="toggle">
        {{ selected.enabled ? "下架渠道" : "启用渠道" }}
      </button>
    </div>
    <p v-if="selected">
      {{ selected.enabled ? "已启用" : "已下架" }} · {{ selected.configured ? "已配置凭证" : "缺少凭证" }}
      <span v-if="affectedDefaults.length"> · 默认项：{{ affectedDefaults.join("、") }}</span>
    </p>
    <form class="directory-form" @submit.prevent="save">
      <label>名称 <input v-model.trim="name" required maxlength="120" :disabled="busy" /></label>
      <label>编码 <input v-model.trim="code" required pattern="[a-z0-9][a-z0-9-]{0,47}" :disabled="busy || !!selected" /></label>
      <label>服务端地址引用 <input v-model.trim="endpointRef" required maxlength="64" :disabled="busy" /></label>
      <label>API Key
        <input v-model="apiKey" type="password" autocomplete="new-password" :disabled="busy || clearApiKey"
          :placeholder="selected?.configured ? '留空保留现有凭证' : '输入渠道凭证'" />
      </label>
      <label v-if="selected?.configured">
        <input v-model="clearApiKey" type="checkbox" :disabled="busy" /> 清除凭证并下架渠道
      </label>
      <button type="submit" :disabled="busy || discovering">保存渠道</button>
    </form>

    <template v-if="selected">
      <div class="directory-actions">
        <h3>上游模型目录</h3>
        <button v-if="provider.adapterCode !== 'minimax'" type="button"
          :disabled="busy || discovering || !selected.configured" @click="loadDiscovery(true)">获取上游模型</button>
        <button v-if="!directory.state.managed && selected.legacySourceVersion !== null && discovery?.lastSuccessAt && !discovery.lastError"
          type="button" :disabled="busy || discovering || !selected.enabled" @click="importDiscovered">
          迁入旧目录的可选模型
        </button>
      </div>
      <p v-if="provider.adapterCode === 'minimax'">该渠道使用手工模型 ID 和调用测试。</p>
      <p v-if="discoveryError" role="alert">{{ discoveryError }}</p>
      <p v-if="discovery?.lastError" role="alert">{{ discovery.lastError }}</p>
      <p v-if="discovery?.lastSuccessAt">上次成功读取 {{ formatTime(discovery.lastSuccessAt) }}</p>
      <p v-if="missingIds.length">当前目录未返回：{{ missingIds.join("、") }}</p>
      <ul v-if="discovery?.models.length" class="directory-list">
        <li v-for="item in discovery.models" :key="item.id">
          {{ item.label }} <code>{{ item.id }}</code>
          <button type="button" :disabled="busy || discovering" @click="useDiscovered(item)">使用此模型</button>
        </li>
      </ul>
      <h3>模型绑定</h3>
      <form class="directory-form" @submit.prevent="saveBinding">
        <label>对外模型
          <select v-model="modelId" required :disabled="busy">
            <option :value="null">选择模型</option>
            <option v-for="item in models" :key="item.id" :value="item.id">{{ item.displayName }}</option>
          </select>
        </label>
        <label>上游模型 ID <input v-model.trim="upstreamId" required maxlength="128" :disabled="busy" /></label>
        <label><input v-model="bindingEnabled" type="checkbox" :disabled="busy" /> 启用绑定</label>
        <button type="submit" :disabled="busy || !modelId">保存绑定</button>
      </form>
      <ul class="directory-list">
        <li v-for="binding in bindings" :key="binding.modelId">
          <span>{{ modelLabel(binding.modelId) }} · <code>{{ binding.upstreamModelId }}</code></span>
          <span>{{ binding.enabled ? "已启用" : "已停用" }} · {{ verificationLabel(binding, selected) }}</span>
          <button type="button" :disabled="busy" @click="editBinding(binding)">编辑</button>
          <button type="button" :disabled="busy || !selected.configured" @click="test(binding.modelId)">调用测试</button>
        </li>
      </ul>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { requestModelDirectory } from "@/services/admin-api";
import { tasks, verificationLabel, type Binding, type Discovery, type ModelDirectory, type Provider, type SubmitChange } from "./model-directory";

const props = defineProps<{ directory: ModelDirectory; provider: Provider; busy: boolean; submit: SubmitChange }>();
const channels = computed(() => props.directory.channels.filter((channel) => channel.providerId === props.provider.id));
const models = computed(() => props.directory.models.filter((model) => model.providerId === props.provider.id));
const selectedId = ref<number | null>(channels.value[0]?.id ?? null);
const selected = computed(() => channels.value.find((channel) => channel.id === selectedId.value));
const bindings = computed(() => props.directory.bindings.filter((binding) => binding.channelId === selectedId.value));
const affectedDefaults = computed(() => props.directory.defaults
  .filter((value) => models.value.some((model) => model.id === value.modelId && model.preferredChannelId === selectedId.value))
  .map((value) => tasks.find((task) => task.id === value.taskCode)?.label ?? value.taskCode));
const name = ref("");
const code = ref("");
const endpointRef = ref("provider-default");
const apiKey = ref("");
const clearApiKey = ref(false);
const modelId = ref<number | null>(null);
const upstreamId = ref("");
const bindingEnabled = ref(true);
const discovery = ref<Discovery | null>(null);
const discoveryError = ref("");
const discovering = ref(false);
const missingIds = computed(() => {
  if (!discovery.value?.lastSuccessAt || discovery.value.lastError) return [];
  const ids = new Set(discovery.value.models.map((model) => model.id));
  return [...new Set(bindings.value.map((binding) => binding.upstreamModelId).filter((id) => !ids.has(id)))];
});

watch(selectedId, () => {
  name.value = selected.value?.name ?? "";
  code.value = selected.value?.code ?? "";
  endpointRef.value = selected.value?.endpointRef ?? "provider-default";
  apiKey.value = "";
  clearApiKey.value = false;
  modelId.value = null;
  upstreamId.value = "";
  discovery.value = null;
  discoveryError.value = "";
  if (selected.value) void loadDiscovery(false);
}, { immediate: true });

async function save() {
  const editing = selected.value;
  const saved = await props.submit(editing ? `/channels/${editing.id}` : "/channels", editing ? "PUT" : "POST", {
    providerId: props.provider.id, code: code.value, name: name.value, endpointRef: endpointRef.value,
    apiKey: !clearApiKey.value && apiKey.value ? apiKey.value : null, clearApiKey: clearApiKey.value,
  }, "已保存渠道");
  if (!saved) return;
  apiKey.value = "";
  clearApiKey.value = false;
  if (!editing) selectedId.value = channels.value.find((channel) => channel.code === code.value)?.id ?? null;
  else await loadDiscovery(false);
}

function toggle() {
  const channel = selected.value;
  if (!channel) return;
  return props.submit(`/channels/${channel.id}/status`, "PUT", { enabled: !channel.enabled },
    channel.enabled ? "渠道已下架" : "渠道已启用");
}

async function loadDiscovery(refresh: boolean) {
  const channel = selected.value;
  if (!channel) return;
  discovering.value = true;
  discoveryError.value = "";
  try {
    if (refresh) {
      const applied = await props.submit(`/channels/${channel.id}/discovery`, "POST", undefined, "已更新上游目录检查结果");
      if (!applied) return;
    }
    const result = await requestModelDirectory<Discovery | null>(`/channels/${channel.id}/discovery`);
    if (selected.value?.id === channel.id) {
      discovery.value = result?.connectionVersion === selected.value.connectionVersion ? result : null;
    }
  } catch (cause) {
    if (selected.value?.id === channel.id) discoveryError.value = cause instanceof Error ? cause.message : "读取上游目录失败";
  } finally {
    discovering.value = false;
  }
}

async function useDiscovered(item: { id: string; label: string }) {
  if (!models.value.some((model) => model.modelKey === item.id)) {
    if (!await props.submit("/models", "POST", {
      providerId: props.provider.id, modelKey: item.id, displayName: item.label,
    }, "已添加模型，可保存绑定")) return;
  }
  modelId.value = models.value.find((model) => model.modelKey === item.id)?.id ?? null;
  upstreamId.value = item.id;
  bindingEnabled.value = true;
}

function editBinding(binding: Binding) {
  modelId.value = binding.modelId;
  upstreamId.value = binding.upstreamModelId;
  bindingEnabled.value = binding.enabled;
}

function saveBinding() {
  if (!selected.value || modelId.value === null) return;
  return props.submit(`/channels/${selected.value.id}/bindings`, "PUT", {
    modelId: modelId.value, upstreamModelId: upstreamId.value, enabled: bindingEnabled.value,
  }, "已保存模型绑定");
}

function test(id: number) {
  if (!selected.value) return;
  return props.submit(`/channels/${selected.value.id}/bindings/${id}/test`, "POST", undefined, "模型调用验证通过");
}

function importDiscovered() {
  if (!selected.value) return;
  return props.submit(`/channels/${selected.value.id}/import-models`, "POST", {}, "已迁入原目录中的可选模型");
}

function modelLabel(id: number) {
  return models.value.find((model) => model.id === id)?.displayName ?? String(id);
}

function formatTime(value: string) {
  return new Date(value).toLocaleString();
}
</script>
