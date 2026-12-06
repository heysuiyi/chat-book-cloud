<template>
  <section class="directory-section">
    <div class="directory-bar">
      <h4>模型列表</h4>
      <button
        class="directory-button"
        data-variant="primary"
        type="button"
        :disabled="busy"
        @click="edit()"
      >
        新增模型
      </button>
    </div>
    <div v-if="models.length" class="workspace-sticky-filter">
      <label class="directory-search"
        >搜索模型<input v-model.trim="query" type="search" placeholder="输入名称或模型 ID"
      /></label>
    </div>
    <AdminTableRegion v-if="rows.length" class="directory-scroll" label="对外模型列表">
      <table class="directory-table">
        <thead>
          <tr>
            <th scope="col">对外模型</th>
            <th scope="col">状态</th>
            <th scope="col">首选渠道</th>
            <th scope="col">上下文大小（tokens）</th>
            <th scope="col">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="{ model, channel, blocker } in rows"
            :key="model.id"
            :data-selected="selected?.id === model.id"
          >
            <td>
              <button
                class="directory-link"
                type="button"
                :disabled="busy"
                :aria-pressed="selected?.id === model.id"
                @click="selectedId = model.id"
              >
                {{ model.displayName }}
              </button>
              <code v-if="model.modelKey !== model.displayName">{{ model.modelKey }}</code>
            </td>
            <td>
              <span
                class="directory-badge"
                :data-tone="model.enabled ? (blocker ? 'warning' : 'success') : 'neutral'"
              >
                {{ model.enabled ? "已上架" : "未上架" }}
              </span>
              <span v-if="blocker" class="directory-muted">{{ blocker }}</span>
            </td>
            <td>
              {{ channel?.name ?? "未设置" }}
            </td>
            <td>
              <form class="directory-inline context-window-form" @submit.prevent="saveContextWindow(model)">
                <input
                  v-model.number="contextWindows[model.id]"
                  type="number"
                  min="1"
                  max="2147483647"
                  step="1"
                  :placeholder="directory.automaticContextWindows?.[model.id]?.toString()"
                  :aria-label="model.displayName + '上下文大小（tokens）'"
                  title="留空时使用自动值"
                  :disabled="busy"
                />
                <button class="directory-link" type="submit" :disabled="busy || !contextChanged(model)">
                  保存
                </button>
              </form>
            </td>
            <td>
              <div class="directory-inline directory-row-actions">
                <button class="directory-link" type="button" :disabled="busy" @click="edit(model)">
                  编辑模型
                </button>
                <button
                  v-if="model.enabled"
                  class="directory-link"
                  data-variant="danger"
                  type="button"
                  :disabled="busy"
                  @click="modelToUnpublishId = model.id"
                >
                  下架模型
                </button>
                <button
                  v-else
                  class="directory-link"
                  type="button"
                  :disabled="busy || !!blocker"
                  @click="setModelPublished(model.id, true)"
                >
                  上架模型
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </AdminTableRegion>
    <p v-else class="directory-empty">
      {{
        models.length ? "没有匹配的模型。" : "暂无模型。可以新增模型，也可以从渠道的上游目录添加。"
      }}
    </p>

    <article v-if="selected" class="directory-card">
      <header class="directory-bar directory-card-header">
        <div>
          <h4>{{ selected.displayName }}</h4>
          <p v-if="usedBy.length" class="directory-muted">
            任务默认项 {{ usedBy.map((task) => task.label).join("、") }}
          </p>
        </div>
      </header>
      <div class="directory-card-body">
        <h5>已绑定渠道</h5>
        <AdminTableRegion v-if="routes.length" label="模型绑定渠道列表">
          <table class="directory-table">
            <thead>
              <tr>
                <th scope="col">渠道</th>
                <th scope="col">上游模型 ID</th>
                <th scope="col">状态</th>
                <th scope="col">首选</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="{ channel, binding, ready } in routes" :key="channel.id">
                <td>
                  <button
                    type="button"
                    class="directory-link"
                    :disabled="busy"
                    @click="emit('open-channel', channel.id)"
                  >
                    {{ channel.name }}
                  </button>
                </td>
                <td>
                  <code>{{ binding.upstreamModelId }}</code>
                </td>
                <td>
                  <span class="directory-badge" :data-tone="ready ? 'success' : 'warning'">
                    {{
                      !channel.enabled
                        ? "渠道未启用"
                        : !binding.enabled
                          ? "绑定已停用"
                          : verificationLabel(binding, channel)
                    }}
                  </span>
                </td>
                <td>
                  <span
                    v-if="channel.id === selected.preferredChannelId"
                    class="directory-badge"
                    data-tone="accent"
                    >首选</span
                  >
                  <button
                    v-else-if="ready"
                    type="button"
                    class="directory-link"
                    :disabled="busy"
                    @click="setPreferred(channel.id)"
                  >
                    设为首选
                  </button>
                  <span v-else class="directory-muted">—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </AdminTableRegion>
        <p v-else class="directory-empty">暂无渠道绑定。打开「渠道」，选择一个渠道并绑定此模型。</p>
      </div>
    </article>

    <DirectoryDialog
      v-if="form"
      :title="form.id ? '编辑模型' : '新增模型'"
      :busy="busy"
      :error="error"
      @close="form = null"
    >
      <form class="directory-form" @submit.prevent="save">
        <label
          >显示名称<input v-model.trim="form.name" required autofocus maxlength="160" :disabled="busy"
        /></label>
        <label
          >对外模型 ID<input
            v-model.trim="form.key"
            required
            maxlength="128"
            :pattern="modelIdPattern"
            :disabled="busy || !!form.id"
          />
          <small>客户端调用时使用，创建后固定。</small></label
        >
        <label v-if="form.id"
          >首选渠道<select v-model="form.preferred" :disabled="busy">
            <option :value="null" :disabled="selected?.enabled">未设置</option>
            <option
              v-for="{ channel, ready } in routes"
              :key="channel.id"
              :value="channel.id"
              :disabled="selected?.enabled && !ready"
            >
              {{ channel.name }}{{ ready ? "" : "（不可用）" }}
            </option>
          </select></label
        >
        <footer class="directory-dialog-actions">
          <button class="directory-button" type="button" :disabled="busy" @click="form = null">
            取消
          </button>
          <button class="directory-button" data-variant="primary" type="submit" :disabled="busy">
            保存模型
          </button>
        </footer>
      </form>
    </DirectoryDialog>

    <DirectoryDialog
      v-if="modelToUnpublish"
      title="下架模型"
      :busy="busy"
      :error="error"
      @close="modelToUnpublishId = null"
    >
      <form class="directory-form" @submit.prevent="setModelPublished(modelToUnpublish.id, false)">
        <p>下架后，{{ modelToUnpublish.displayName }} 不再接受新的模型调用。</p>
        <template v-if="affectedDefaults.length">
          <p class="directory-feedback" data-tone="warning">
            影响的任务默认项 {{ affectedDefaults.map((task) => task.label).join("、") }}
          </p>
          <label v-if="replacements.length"
            >替换模型<select v-model="replacementId" :disabled="busy">
              <option :value="null">暂停受影响的默认调用</option>
              <option v-for="model in replacements" :key="model.id" :value="model.id">
                {{ model.displayName }}
              </option>
            </select></label
          >
          <p v-else class="directory-muted">当前没有可替换的模型，受影响的默认调用将暂停。</p>
        </template>
        <footer class="directory-dialog-actions">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="modelToUnpublishId = null"
          >
            取消
          </button>
          <button class="directory-button" data-variant="danger" type="submit" :disabled="busy">
            确认下架
          </button>
        </footer>
      </form>
    </DirectoryDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import {
  available,
  bindingReady,
  modelIdPattern,
  tasks,
  verificationLabel,
  verified,
  type Channel,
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
const selectedId = defineModel<number | null>("selectedId", { required: true });
const emit = defineEmits<{ "open-channel": [id: number] }>();
const query = ref("");
const models = computed(() =>
  props.directory.models.filter((model) => model.providerId === props.provider.id)
);
const filteredModels = computed(() => {
  const search = query.value.toLowerCase();
  return models.value.filter(
    (model) =>
      model.modelKey.toLowerCase().includes(search) ||
      model.displayName.toLowerCase().includes(search)
  );
});
const rows = computed(() =>
  filteredModels.value.map((model) => {
    const channel = props.directory.channels.find((item) => item.id === model.preferredChannelId);
    return { model, channel, blocker: publishBlocker(model, channel) };
  })
);
const selected = computed(
  () =>
    filteredModels.value.find((model) => model.id === selectedId.value) ?? filteredModels.value[0]
);
const routes = computed(() =>
  props.directory.channels.flatMap((channel) => {
    const binding = props.directory.bindings.find(
      (item) => item.channelId === channel.id && item.modelId === selected.value?.id
    );
    return binding ? [{ channel, binding, ready: bindingReady(binding, channel) }] : [];
  })
);
const modelToUnpublishId = ref<number | null>(null);
const modelToUnpublish = computed(() =>
  models.value.find((model) => model.id === modelToUnpublishId.value)
);
const usedBy = computed(() => tasksUsing(selected.value?.id));
const affectedDefaults = computed(() => tasksUsing(modelToUnpublish.value?.id));
const replacements = computed(() =>
  models.value.filter(
    (model) => model.id !== modelToUnpublishId.value && available(model, props.directory)
  )
);
const form = ref<{ id?: number; key: string; name: string; preferred: number | null } | null>(null);
const replacementId = ref<number | null>(null);
const contextWindows = ref<Record<number, number | "">>({});

watch(models, (list, previous) => {
  const previousValues = new Map(previous?.map((model) => [model.id, model.contextWindowTokens]));
  contextWindows.value = Object.fromEntries(list.map((model) => [
    model.id,
    previousValues.get(model.id) === model.contextWindowTokens
      ? (contextWindows.value[model.id] ?? "")
      : (model.contextWindowTokens ?? ""),
  ]));
}, { immediate: true });

watch(modelToUnpublishId, () => {
  replacementId.value = null;
});

function tasksUsing(modelId?: number) {
  return tasks.filter((task) =>
    props.directory.defaults.some((item) => item.taskCode === task.id && item.modelId === modelId)
  );
}

function publishBlocker(model: Model, channel?: Channel) {
  if (!props.provider.enabled) return "厂商已停用";
  if (!channel) return "请先设置首选渠道";
  if (!channel.enabled) return "首选渠道已停用";
  if (!channel.configured) return "首选渠道缺少凭证";
  const binding = props.directory.bindings.find(
    (item) => item.channelId === channel.id && item.modelId === model.id
  );
  if (!binding) return "首选渠道缺少模型绑定";
  if (!binding.enabled) return "首选渠道的绑定已停用";
  if (binding.metadata === null) return "首选渠道的绑定缺少上游模型信息";
  if (!verified(binding, channel)) return "首选渠道的绑定需验证";
  return "";
}

function edit(model?: Model) {
  if (model) selectedId.value = model.id;
  form.value = {
    id: model?.id,
    key: model?.modelKey ?? "",
    name: model?.displayName ?? "",
    preferred: model?.preferredChannelId ?? null,
  };
}

async function save() {
  const draft = form.value;
  if (!draft) return;
  const saved = await props.submit(
    draft.id ? `/models/${draft.id}` : "/models",
    draft.id ? "PUT" : "POST",
    {
      providerId: props.provider.id,
      modelKey: draft.key,
      displayName: draft.name,
      preferredChannelId: draft.preferred,
    },
    "已保存模型"
  );
  if (!saved) return;
  query.value = "";
  selectedId.value =
    draft.id ?? models.value.find((model) => model.modelKey === draft.key)?.id ?? null;
  form.value = null;
}

function contextChanged(model: Model) {
  return (contextWindows.value[model.id] ?? "") !== (model.contextWindowTokens ?? "");
}

function saveContextWindow(model: Model) {
  const value = contextWindows.value[model.id];
  return props.submit(
    `/models/${model.id}/context-window`,
    "PUT",
    { contextWindowTokens: typeof value === "number" ? value : null },
    "已保存上下文大小"
  );
}

function setPreferred(channelId: number) {
  const model = selected.value;
  if (!model) return;
  return props.submit(
    `/models/${model.id}`,
    "PUT",
    { displayName: model.displayName, preferredChannelId: channelId },
    "已更新首选渠道"
  );
}

async function setModelPublished(modelId: number, enabled: boolean) {
  const replacement =
    enabled || replacementId.value === null
      ? null
      : {
          providerId: props.provider.id,
          models: Object.fromEntries(
            affectedDefaults.value.map((task) => [task.id, replacementId.value])
          ),
        };
  if (
    await props.submit(
      `/models/${modelId}/status`,
      "PUT",
      { enabled, replacement },
      enabled ? "模型已上架" : "模型已下架"
    )
  )
    modelToUnpublishId.value = null;
}
</script>

<style scoped>
.context-window-form input { width: 9rem; }
</style>
