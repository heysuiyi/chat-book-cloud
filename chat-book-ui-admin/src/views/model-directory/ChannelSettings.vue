<template>
  <section class="directory-section">
    <div class="directory-bar">
      <h4>渠道列表</h4>
      <button
        class="directory-button"
        data-variant="primary"
        type="button"
        :disabled="busy"
        @click="openChannelForm()"
      >
        新增渠道
      </button>
    </div>
    <AdminTableRegion v-if="channels.length" class="directory-scroll" label="渠道列表">
      <table class="directory-table">
        <thead>
          <tr>
            <th scope="col">渠道</th>
            <th scope="col">凭证</th>
            <th scope="col">状态</th>
            <th scope="col">绑定模型</th>
            <th scope="col">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="{ channel, bindingCount, blocker } in rows"
            :key="channel.id"
            :class="{ 'directory-selectable-row': !busy }"
            :data-selected="selected?.id === channel.id"
            @click="selectChannel(channel.id)"
          >
            <td>
              <button
                class="directory-link"
                type="button"
                :disabled="busy"
                :aria-pressed="selected?.id === channel.id"
              >
                {{ channel.name }}
              </button>
              <code>{{ channel.code }}</code>
            </td>
            <td>
              <span
                class="directory-badge"
                :data-tone="channel.configured ? 'neutral' : 'warning'"
                >{{ channel.configured ? "已配置" : "未配置" }}</span
              >
            </td>
            <td>
              <span class="directory-badge" :data-tone="channel.enabled ? 'success' : 'neutral'">{{
                channel.enabled ? "已启用" : "已停用"
              }}</span>
              <span v-if="blocker" class="directory-muted">{{ blocker }}</span>
            </td>
            <td>{{ bindingCount }}</td>
            <td @click.stop>
              <div class="directory-inline directory-row-actions">
                <button
                  class="directory-link"
                  type="button"
                  :disabled="busy"
                  @click="openChannelForm(channel)"
                >
                  编辑渠道
                </button>
                <button
                  v-if="channel.enabled"
                  class="directory-link"
                  data-variant="danger"
                  type="button"
                  :disabled="busy"
                  @click="channelToDisableId = channel.id"
                >
                  停用渠道
                </button>
                <button
                  v-else
                  class="directory-link"
                  type="button"
                  :disabled="busy || !!blocker"
                  @click="setChannelEnabled(channel.id, true)"
                >
                  启用渠道
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </AdminTableRegion>
    <p v-else class="directory-empty">暂无渠道。新增渠道并配置凭证后，即可绑定模型。</p>

    <article v-if="selected" class="directory-card">
      <header class="directory-bar directory-card-header">
        <h4>{{ selected.name }} · 渠道详情</h4>
      </header>
      <div class="directory-card-tabs">
        <nav class="directory-tabs" aria-label="渠道管理">
          <button
            type="button"
            :aria-pressed="tab === 'bindings'"
            :disabled="busy"
            @click="tab = 'bindings'"
          >
            模型绑定
          </button>
          <button
            type="button"
            :aria-pressed="tab === 'discovery'"
            :disabled="busy"
            @click="tab = 'discovery'"
          >
            上游目录
          </button>
        </nav>
        <div class="directory-inline directory-card-actions">
          <button
            v-if="tab === 'bindings'"
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="openBinding()"
          >
            绑定模型
          </button>
          <template v-else>
            <button
              v-if="supportsDiscovery"
              class="directory-button"
              type="button"
              :disabled="busy || discovering || !selected.configured"
              @click="loadDiscovery(true)"
            >
              {{ discovering ? "正在读取…" : "获取上游模型" }}
            </button>
            <button
              v-if="
                !directory.state.managed &&
                selected.legacySourceVersion !== null &&
                discovery?.lastSuccessAt &&
                !discovery.lastError
              "
              class="directory-button"
              type="button"
              :disabled="busy || discovering || !selected.enabled"
              @click="
                submit(
                  '/channels/' + selected.id + '/import-models',
                  'POST',
                  {},
                  '已迁入原目录中的可选模型'
                )
              "
            >
              迁入旧目录的可选模型
            </button>
          </template>
        </div>
      </div>

      <div v-if="tab === 'bindings'" class="directory-card-body">
        <AdminTableRegion v-if="bindings.length" label="渠道绑定模型列表">
          <table class="directory-table">
            <thead>
              <tr>
                <th scope="col">模型</th>
                <th scope="col">绑定 / 验证</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="{ binding, model } in boundModels" :key="binding.modelId">
                <td>
                  <button
                    v-if="model"
                    type="button"
                    class="directory-link"
                    :disabled="busy"
                    @click="emit('open-model', model.id)"
                  >
                    {{ model.displayName }}
                  </button>
                  <span v-else>{{ binding.modelId }}</span>
                  <code v-if="binding.upstreamModelId !== model?.displayName">{{
                    binding.upstreamModelId
                  }}</code>
                  <span v-if="model?.preferredChannelId === selected.id" class="directory-muted"
                    >首选渠道</span
                  >
                </td>
                <td>
                  <span>{{ binding.enabled ? "已启用" : "已停用" }}</span>
                  <span
                    class="directory-badge"
                    :data-tone="verified(binding, selected) ? 'success' : 'warning'"
                    >{{ verificationLabel(binding, selected) }}</span
                  >
                </td>
                <td>
                  <div class="directory-inline">
                    <button
                      class="directory-link"
                      type="button"
                      :disabled="busy"
                      @click="openBinding(binding)"
                    >
                      编辑
                    </button>
                    <button
                      class="directory-link"
                      type="button"
                      :disabled="busy || !selected.configured"
                      @click="test(binding.modelId)"
                    >
                      调用测试
                    </button>
                    <button
                      v-if="
                        model &&
                        !model.enabled &&
                        bindingReady(binding, selected) &&
                        provider.enabled
                      "
                      class="directory-link"
                      type="button"
                      :disabled="busy"
                      @click="publish(model, selected.id)"
                    >
                      设为首选并上架
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </AdminTableRegion>
        <p v-else class="directory-empty">
          暂无模型绑定。{{
            supportsDiscovery
              ? "可以从上游目录选模型，也可以手动填写模型 ID。"
              : "请手动填写上游模型 ID，再进行调用测试。"
          }}
        </p>
      </div>

      <div v-else class="directory-card-body">
        <p v-if="discovery?.lastSuccessAt" class="directory-muted">
          上次成功读取 {{ new Date(discovery.lastSuccessAt).toLocaleString() }}
        </p>
        <p
          v-if="discoveryError || discovery?.lastError"
          class="directory-feedback"
          data-tone="danger"
          role="alert"
        >
          {{ discoveryError || discovery?.lastError }}
        </p>
        <p v-if="missingIds.length" class="directory-feedback" data-tone="warning">
          当前目录缺少已绑定的上游模型 {{ missingIds.join("、") }}
        </p>
        <template v-if="upstreamModels.length">
          <div class="workspace-sticky-filter">
            <label class="directory-search"
              >搜索上游模型<input v-model.trim="query" type="search" placeholder="输入名称或模型 ID"
            /></label>
          </div>
          <AdminTableRegion v-if="discoveredRows.length" class="directory-scroll" label="找到的上游模型">
            <table class="directory-table">
              <thead>
                <tr>
                  <th scope="col">上游模型</th>
                  <th scope="col">上下文大小（tokens）</th>
                  <th scope="col">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in discoveredRows" :key="item.id">
                  <td>
                    <strong>{{ item.label }}</strong
                    ><code v-if="item.label !== item.id">{{ item.id }}</code>
                  </td>
                  <td>
                    <form class="directory-inline upstream-context" @submit.prevent="saveContextWindow(item.id)">
                      <input
                        :value="contextValue(item.id) ?? ''"
                        type="number"
                        min="1"
                        max="2147483647"
                        step="1"
                        :placeholder="item.contextWindowTokens?.toString() ?? '自动'"
                        :aria-label="item.label + '上下文大小（tokens）'"
                        title="留空恢复自动值"
                        :disabled="busy || discovering"
                        @input="editContextWindow(item.id, $event)"
                      />
                      <button class="directory-link" type="submit"
                        :disabled="busy || discovering || contextValue(item.id) === (contextOverrides.get(item.id) ?? null)">
                        保存
                      </button>
                    </form>
                  </td>
                  <td>
                    <span v-if="item.bound" class="directory-badge" data-tone="neutral"
                      >已绑定</span
                    >
                    <button
                      v-else
                      class="directory-link"
                      type="button"
                      :disabled="busy || discovering"
                      @click="openDiscovered(item)"
                    >
                      绑定
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </AdminTableRegion>
          <p v-else class="directory-empty">没有匹配的上游模型。</p>
        </template>
        <p v-else-if="!discovering" class="directory-empty">
          {{
            selected.configured
              ? "暂无上游模型。点击「获取上游模型」读取目录。"
              : "配置 API Key 后可读取上游目录。"
          }}
        </p>
      </div>
    </article>

    <DirectoryDialog
      v-if="channelForm"
      :title="channelForm.id ? '编辑渠道' : '新增渠道'"
      :busy="busy"
      :error="error"
      @close="channelForm = null"
    >
      <form class="directory-form" @submit.prevent="saveChannel">
        <label
          >渠道名称<input v-model.trim="channelForm.name" required autofocus maxlength="120" :disabled="busy"
        /></label>
        <div class="directory-field-action">
          <label for="channel-code">渠道编码</label>
          <div class="directory-input-action">
            <input
              id="channel-code"
              v-model.trim="channelForm.code"
              required
              pattern="[a-z0-9][a-z0-9\-]{0,47}"
              aria-describedby="channel-code-hint"
              :disabled="busy || !!channelForm.id"
            />
            <button
              v-if="!channelForm.id"
              class="directory-button"
              type="button"
              :disabled="busy"
              @click="channelForm.code = generateChannelCode()"
            >
              重新生成
            </button>
          </div>
          <small id="channel-code-hint">小写字母、数字和连字符，创建后固定。</small>
        </div>
        <label>
          上游 Base URL
          <select v-model="channelForm.endpointSource" :disabled="busy || channelForm.inUse">
            <option value="default">使用 {{ provider.displayName }} 默认地址</option>
            <option value="custom">使用自定义 URL</option>
            <option v-if="channelForm.endpointAlias" value="alias">
              保留现有地址别名（{{ channelForm.endpointAlias }}）
            </option>
          </select>
        </label>
        <label v-if="channelForm.endpointSource === 'custom'">
          自定义 Base URL
          <input
            v-model.trim="channelForm.baseUrl"
            type="url"
            placeholder="https://gateway.example.com"
            required
            maxlength="2048"
            :disabled="busy || channelForm.inUse"
          />
          <small>填写上游服务的 HTTP 或 HTTPS 基础地址。</small>
        </label>
        <label
          >API Key<input
            v-model="channelForm.apiKey"
            type="password"
            autocomplete="new-password"
            :disabled="busy || channelForm.clearApiKey || channelForm.inUse"
            :placeholder="channelForm.configured ? '留空保留现有凭证' : '输入渠道凭证'"
        /></label>
        <p v-if="channelForm.inUse" class="directory-muted">
          当前有模型使用此渠道。切换首选渠道或停用渠道后，可修改连接设置。
        </p>
        <label v-if="channelForm.configured" class="directory-checkbox"
          ><input v-model="channelForm.clearApiKey" type="checkbox" :disabled="busy" />{{
            channelForm.enabled ? "清除凭证并停用渠道" : "清除凭证"
          }}</label
        >
        <footer class="directory-dialog-actions">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="channelForm = null"
          >
            取消
          </button>
          <button class="directory-button" data-variant="primary" type="submit" :disabled="busy">
            保存渠道
          </button>
        </footer>
      </form>
    </DirectoryDialog>

    <DirectoryDialog
      v-if="bindingForm"
      :title="bindingForm.editing ? '编辑模型绑定' : '绑定模型'"
      :busy="busy"
      :error="bindingError || error"
      @close="bindingForm = null"
    >
      <form class="directory-form" @submit.prevent="saveBinding">
        <label v-if="!bindingForm.editing"
          >绑定方式<select v-model="bindingForm.create" :disabled="busy">
            <option :value="false" :disabled="!unboundModels.length">选择已有模型</option>
            <option :value="true">新建对外模型</option>
          </select></label
        >
        <template v-if="bindingForm.create">
          <label
            >对外模型名称<input
              v-model.trim="bindingForm.displayName"
              maxlength="160"
              required
              :disabled="busy"
          /></label>
          <label
            >对外模型 ID<input
              v-model.trim="bindingForm.modelKey"
              maxlength="128"
              :pattern="modelIdPattern"
              required
              :disabled="busy"
          /></label>
        </template>
        <label v-else
          >对外模型<select
            v-model="bindingForm.modelId"
            required
            :disabled="busy || bindingForm.editing"
          >
            <option :value="null" disabled>请选择</option>
            <option v-for="model in bindingOptions" :key="model.id" :value="model.id">
              {{ model.displayName }}
            </option>
          </select></label
        >
        <label
          >上游模型 ID<input
            v-model.trim="bindingForm.upstreamId"
            maxlength="128"
            :pattern="modelIdPattern"
            required
            :disabled="busy"
        /></label>
        <label class="directory-checkbox"
          ><input v-model="bindingForm.enabled" type="checkbox" :disabled="busy" />启用绑定</label
        >
        <footer class="directory-dialog-actions">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="bindingForm = null"
          >
            取消
          </button>
          <button class="directory-button" data-variant="primary" type="submit" :disabled="busy">
            保存绑定
          </button>
        </footer>
      </form>
    </DirectoryDialog>

    <DirectoryDialog
      v-if="channelToDisable"
      title="停用渠道"
      :busy="busy"
      :error="error"
      @close="channelToDisableId = null"
    >
      <p>停用后，{{ channelToDisable.name }} 不再接受新的模型调用。</p>
      <p v-if="affectedModels.length">
        {{ affectedModels.map((model) => model.displayName).join("、") }}
        将暂不可调用，上架状态保留。
      </p>
      <p v-if="affectedDefaults.length" class="directory-feedback" data-tone="warning">
        影响的任务默认项 {{ affectedDefaults.join("、") }}
      </p>
      <footer class="directory-dialog-actions">
        <button
          class="directory-button"
          type="button"
          :disabled="busy"
          @click="channelToDisableId = null"
        >
          取消
        </button>
        <button
          class="directory-button"
          data-variant="danger"
          type="button"
          :disabled="busy"
          @click="setChannelEnabled(channelToDisable.id, false)"
        >
          确认停用
        </button>
      </footer>
    </DirectoryDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import { requestModelDirectory } from "@/services/admin-api";
import DirectoryDialog from "./DirectoryDialog.vue";
import {
  available,
  bindingReady,
  modelIdPattern,
  tasks,
  verificationLabel,
  verified,
  type Binding,
  type Channel,
  type Discovery,
  type Model,
  type ModelDirectory,
  type Provider,
  type SubmitChange,
} from "./model-directory";

const props = defineProps<{
  directory: ModelDirectory;
  provider: Provider;
  busy: boolean;
  error: string;
  submit: SubmitChange;
}>();
const defaultEndpointRef = "provider-default";
const selectedId = defineModel<number | null>("selectedId", { required: true });
const emit = defineEmits<{ "open-model": [id: number] }>();
const channels = computed(() =>
  props.directory.channels.filter((channel) => channel.providerId === props.provider.id)
);
const rows = computed(() =>
  channels.value.map((channel) => {
    const bindings = channelBindings(channel.id);
    return {
      channel,
      bindingCount: bindings.length,
      blocker: channel.enabled ? "" : enableBlocker(channel, bindings),
    };
  })
);
const models = computed(() =>
  props.directory.models.filter((model) => model.providerId === props.provider.id)
);
const selected = computed(
  () => channels.value.find((channel) => channel.id === selectedId.value) ?? channels.value[0]
);
const bindings = computed(() => channelBindings(selected.value?.id));
const boundModels = computed(() =>
  bindings.value.map((binding) => ({
    binding,
    model: models.value.find((model) => model.id === binding.modelId),
  }))
);
const unboundModels = computed(() =>
  models.value.filter((model) => !bindings.value.some((binding) => binding.modelId === model.id))
);
const channelToDisableId = ref<number | null>(null);
const channelToDisable = computed(() =>
  channels.value.find((channel) => channel.id === channelToDisableId.value)
);
const affectedModels = computed(() =>
  models.value.filter(
    (model) =>
      model.preferredChannelId === channelToDisableId.value && available(model, props.directory)
  )
);
const affectedDefaults = computed(() =>
  tasks
    .filter((task) =>
      props.directory.defaults.some(
        (item) =>
          item.taskCode === task.id &&
          affectedModels.value.some((model) => model.id === item.modelId)
      )
    )
    .map((task) => task.label)
);
const supportsDiscovery = computed(() => props.provider.adapterCode !== "minimax");
const tab = ref("bindings");
const query = ref("");
const discovery = ref<Discovery | null>(null);
const discoveryError = ref("");
const discovering = ref(false);
const channelForm = ref<{
  id?: number;
  name: string;
  code: string;
  endpointSource: "default" | "custom" | "alias";
  endpointAlias: string;
  baseUrl: string;
  apiKey: string;
  clearApiKey: boolean;
  configured: boolean;
  enabled: boolean;
  inUse: boolean;
} | null>(null);
const bindingForm = ref<{
  editing: boolean;
  create: boolean;
  modelId: number | null;
  displayName: string;
  modelKey: string;
  upstreamId: string;
  enabled: boolean;
} | null>(null);
const bindingError = ref("");
const bindingOptions = computed(() =>
  bindingForm.value?.editing ? models.value : unboundModels.value
);
const contextDraft = ref(new Map<string, number | null>());
const contextOverrides = computed(() => new Map(
  (props.directory.upstreamContextWindows ?? [])
    .filter((item) => item.channelId === selected.value?.id)
    .map((item) => [item.upstreamModelId, item.contextWindowTokens])
));
const upstreamModels = computed(() => {
  const items = new Map<string, { id: string; label: string; contextWindowTokens?: number | null }>(
    (discovery.value?.models ?? []).map((item) => [item.id, item])
  );
  for (const binding of bindings.value) {
    const id = binding.upstreamModelId;
    if (!items.has(id)) items.set(id, { id, label: id, contextWindowTokens: binding.metadata?.contextWindowTokens });
  }
  return [...items.values()];
});
const discoveredRows = computed(() => {
  const matches = query.value.toLowerCase();
  const boundIds = new Set(bindings.value.map((binding) => binding.upstreamModelId));
  return upstreamModels.value
    .filter(
      ({ id, label }) => id.toLowerCase().includes(matches) || label.toLowerCase().includes(matches)
    )
    .map((item) => ({ ...item, bound: boundIds.has(item.id) }));
});
const missingIds = computed(() => {
  if (!discovery.value?.lastSuccessAt || discovery.value.lastError) return [];
  const ids = new Set(discovery.value.models.map((model) => model.id));
  return [
    ...new Set(
      bindings.value.map((binding) => binding.upstreamModelId).filter((id) => !ids.has(id))
    ),
  ];
});

watch(
  () => selected.value?.id,
  () => {
    tab.value = "bindings";
    query.value = "";
  }
);
watch([tab, () => selected.value?.id, () => selected.value?.connectionVersion], () => {
  discovery.value = null;
  discoveryError.value = "";
  contextDraft.value.clear();
  if (tab.value === "discovery" && supportsDiscovery.value) void loadDiscovery(false);
});

function contextValue(id: string) {
  return contextDraft.value.has(id) ? (contextDraft.value.get(id) ?? null) : (contextOverrides.value.get(id) ?? null);
}

function editContextWindow(id: string, event: Event) {
  const input = event.target as HTMLInputElement;
  contextDraft.value.set(id, input.value === "" ? null : input.valueAsNumber);
}

async function saveContextWindow(upstreamModelId: string) {
  const channel = selected.value;
  if (!channel || !contextDraft.value.has(upstreamModelId)) return;
  if (await props.submit(
    `/channels/${channel.id}/upstream-context-window`, "PUT",
    { upstreamModelId, contextWindowTokens: contextValue(upstreamModelId) },
    "已保存上游模型的上下文大小"
  ) && selected.value?.id === channel.id) {
    contextDraft.value.delete(upstreamModelId);
  }
}

function channelBindings(id?: number) {
  return props.directory.bindings.filter((binding) => binding.channelId === id);
}

function selectChannel(id: number) {
  if (!props.busy) selectedId.value = id;
}

function enableBlocker(channel: Channel, bindings: Binding[]) {
  if (!channel.configured) return "请先配置 API Key";
  if (!bindings.some((binding) => binding.enabled && verified(binding, channel))) {
    return "请先验证一个已启用的模型绑定";
  }
  return "";
}

function generateChannelCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(6));
  const suffix = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return `${props.provider.adapterCode}-${suffix}`;
}

function openChannelForm(channel?: Channel) {
  const endpointAlias =
    channel?.endpointRef && channel.endpointRef !== defaultEndpointRef ? channel.endpointRef : "";
  const baseUrl = channel?.baseUrl ?? "";
  channelForm.value = {
    id: channel?.id,
    name: channel?.name ?? "",
    code: channel?.code ?? generateChannelCode(),
    endpointSource: baseUrl ? "custom" : endpointAlias ? "alias" : "default",
    endpointAlias,
    baseUrl,
    apiKey: "",
    clearApiKey: false,
    configured: channel?.configured ?? false,
    enabled: channel?.enabled ?? false,
    inUse:
      !!channel &&
      models.value.some(
        (model) => model.preferredChannelId === channel.id && available(model, props.directory)
      ),
  };
}

async function saveChannel() {
  const form = channelForm.value;
  if (!form) return;
  const saved = await props.submit(
    form.id ? `/channels/${form.id}` : "/channels",
    form.id ? "PUT" : "POST",
    {
      providerId: props.provider.id,
      code: form.code,
      name: form.name,
      endpointRef: form.endpointSource === "alias" ? form.endpointAlias : defaultEndpointRef,
      baseUrl: form.endpointSource === "custom" ? form.baseUrl : null,
      apiKey: form.clearApiKey ? null : form.apiKey || null,
      clearApiKey: form.clearApiKey,
    },
    "已保存渠道"
  );
  if (!saved) return;
  selectedId.value =
    form.id ?? channels.value.find((channel) => channel.code === form.code)?.id ?? null;
  channelForm.value = null;
}

async function setChannelEnabled(channelId: number, enabled: boolean) {
  if (
    await props.submit(
      `/channels/${channelId}/status`,
      "PUT",
      { enabled },
      enabled ? "渠道已启用" : "渠道已停用"
    )
  )
    channelToDisableId.value = null;
}

let discoveryRequest = 0;
async function loadDiscovery(refresh: boolean) {
  const channel = selected.value;
  if (!channel) return;
  const request = ++discoveryRequest;
  discovering.value = true;
  discoveryError.value = "";
  try {
    if (
      refresh &&
      !(await props.submit(
        `/channels/${channel.id}/discovery`,
        "POST",
        undefined,
        "已更新上游目录检查结果"
      ))
    )
      return;
    const result = await requestModelDirectory<Discovery | null>(
      `/channels/${channel.id}/discovery`
    );
    if (
      request === discoveryRequest &&
      selected.value?.id === channel.id &&
      result?.connectionVersion === selected.value.connectionVersion
    ) {
      discovery.value = result;
    }
  } catch (cause) {
    if (request === discoveryRequest && selected.value?.id === channel.id) {
      discoveryError.value = cause instanceof Error ? cause.message : "读取上游目录失败";
    }
  } finally {
    if (request === discoveryRequest) discovering.value = false;
  }
}

function openBinding(binding?: Binding) {
  bindingError.value = "";
  bindingForm.value = {
    editing: !!binding,
    create: !binding && !unboundModels.value.length,
    modelId: binding?.modelId ?? null,
    displayName: "",
    modelKey: "",
    upstreamId: binding?.upstreamModelId ?? "",
    enabled: binding?.enabled ?? true,
  };
}

function openDiscovered(item: { id: string; label: string }) {
  const existing = unboundModels.value.find((model) => model.modelKey === item.id);
  bindingError.value = "";
  bindingForm.value = {
    editing: false,
    create: !existing,
    modelId: existing?.id ?? null,
    displayName: item.label,
    modelKey: item.id,
    upstreamId: item.id,
    enabled: true,
  };
}

async function saveBinding() {
  const form = bindingForm.value;
  const channel = selected.value;
  if (!form || !channel) return;
  bindingError.value = "";
  let modelId = form.modelId;
  if (form.create) {
    let model = models.value.find((item) => item.modelKey === form.modelKey);
    const existingId = model?.id;
    if (bindings.value.some((binding) => binding.modelId === existingId)) {
      bindingError.value = "该模型已绑定当前渠道，请编辑现有绑定或填写其他模型 ID。";
      return;
    }
    if (model && form.modelId !== model.id) {
      bindingError.value = "此模型 ID 已存在，请使用「选择已有模型」。";
      return;
    }
    if (!model) {
      const saved = await props.submit(
        "/models",
        "POST",
        {
          providerId: props.provider.id,
          modelKey: form.modelKey,
          displayName: form.displayName,
        },
        "已创建对外模型"
      );
      if (!saved) return;
      model = models.value.find((item) => item.modelKey === form.modelKey);
      form.modelId = model?.id ?? null;
    }
    modelId = model?.id ?? null;
  }
  if (modelId === null) return;
  if (
    await props.submit(
      `/channels/${channel.id}/bindings`,
      "PUT",
      {
        modelId,
        upstreamModelId: form.upstreamId,
        enabled: form.enabled,
      },
      "已保存模型绑定"
    )
  ) {
    bindingForm.value = null;
    tab.value = "bindings";
  }
}

function test(modelId: number) {
  return props.submit(
    `/channels/${selected.value?.id}/bindings/${modelId}/test`,
    "POST",
    undefined,
    "模型调用验证通过"
  );
}

async function publish(model: Model, channelId: number) {
  if (
    model.preferredChannelId !== channelId &&
    !(await props.submit(
      `/models/${model.id}`,
      "PUT",
      { displayName: model.displayName, preferredChannelId: channelId },
      "已设为首选渠道"
    ))
  )
    return;
  await props.submit(`/models/${model.id}/status`, "PUT", { enabled: true }, "模型已上架");
}
</script>

<style scoped>
.upstream-context input { width: 9rem; }
</style>
