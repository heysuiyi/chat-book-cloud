<template>
  <section class="directory-section">
    <div class="directory-bar">
      <strong>{{ channel.name }}</strong>
      <div class="directory-inline">
        <button type="button" class="directory-button" :disabled="busy" @click="emit('manual')">手动填写</button>
        <button type="button" class="directory-button" data-variant="primary"
          :disabled="busy || discovering || !channel.configured" @click="loadDiscovery(true)">
          {{ discovering ? "读取中…" : discovery?.lastSuccessAt ? "刷新上游目录" : "获取上游模型" }}
        </button>
      </div>
    </div>
    <p v-if="discovery?.lastSuccessAt && !catalogFresh(discovery.lastSuccessAt)" class="directory-feedback" data-tone="warning">
      目录验证已过期。请刷新目录，或保存绑定后发起调用测试。
    </p>
    <p class="directory-muted">上下文以 tokens 计，留空保存可恢复自动值。同一上游 ID 的绑定共用此设置。</p>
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
          当前目录未返回已绑定的模型，可用调用测试确认。涉及  {{ missingIds.join("、") }}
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
                    <span v-if="item.bound && !allowBound" class="directory-badge" data-tone="neutral"
                      >已绑定</span
                    >
                    <button
                      v-else
                      class="directory-link"
                      type="button"
                      :disabled="busy || discovering"
                      @click="emit('choose', item)"
                    >
                      选择
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </AdminTableRegion>
          <p v-else class="directory-empty">没有匹配的上游模型。</p>
        </template>

    <p v-else class="directory-empty">
      {{ discovering ? '正在读取上游目录…' : discovery?.lastSuccessAt ? '上游未返回模型，可手动填写模型 ID。' : '获取上游模型后可从列表选择，也可手动填写。' }}
    </p>
    <button v-if="!directory.state.managed && channel.legacySourceVersion != null && channel.enabled &&
      discovery && !discovery.lastError && catalogFresh(discovery.lastSuccessAt)"
      type="button" class="directory-button" :disabled="busy || discovering" @click="importLegacy">
      迁入旧目录的可选模型
    </button>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import { requestModelDirectory } from "@/services/admin-api";
import { catalogFresh, type Channel, type ModelDirectory, type SubmitChange, type Discovery } from "./model-directory";

const props = defineProps<{
  channel: Channel;
  directory: ModelDirectory;
  busy: boolean;
  submit: SubmitChange;
  allowBound: boolean;
}>();
const emit = defineEmits<{ choose: [item: { id: string; label: string }]; manual: []; imported: [] }>();
const query = ref("");
const discovery = ref<Discovery | null>(null);
const discoveryError = ref("");
const discovering = ref(false);
const bindings = computed(() => props.directory.bindings.filter((item) => item.channelId === props.channel.id));
const contextDraft = ref(new Map<string, number | null>());
const contextOverrides = computed(() => new Map(
  (props.directory.upstreamContextWindows ?? [])
    .filter((item) => item.channelId === props.channel.id)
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

function contextValue(id: string) {
  return contextDraft.value.has(id) ? (contextDraft.value.get(id) ?? null) : (contextOverrides.value.get(id) ?? null);
}

function editContextWindow(id: string, event: Event) {
  const input = event.target as HTMLInputElement;
  contextDraft.value.set(id, input.value === "" ? null : input.valueAsNumber);
}

async function saveContextWindow(upstreamModelId: string) {
  const channel = props.channel;
  if (!channel || !contextDraft.value.has(upstreamModelId)) return;
  if (await props.submit(
    `/channels/${channel.id}/upstream-context-window`, "PUT",
    { upstreamModelId, contextWindowTokens: contextValue(upstreamModelId) },
    "已保存上游模型的上下文大小"
  ) && props.channel.id === channel.id) {
    contextDraft.value.delete(upstreamModelId);
  }
}


watch(() => props.channel.connectionVersion, () => {
  discovery.value = null;
  contextDraft.value.clear();
  void loadDiscovery(false);
}, { immediate: true });

async function loadDiscovery(refresh: boolean) {
  const { id, connectionVersion } = props.channel;
  discovering.value = true;
  discoveryError.value = "";
  try {
    const path = `/channels/${id}/discovery`;
    if (refresh && !(await props.submit(path, "POST", undefined, ""))) return;
    const result = await requestModelDirectory<Discovery | null>(path);
    if (props.channel.connectionVersion === connectionVersion) {
      discovery.value = result?.connectionVersion === connectionVersion ? result : null;
    }
  } catch (cause) {
    discoveryError.value = cause instanceof Error ? cause.message : "读取上游目录失败";
  } finally {
    if (props.channel.connectionVersion === connectionVersion) discovering.value = false;
  }
}

async function importLegacy() {
  if (await props.submit(`/channels/${props.channel.id}/import-models`, "POST", {}, "已迁入原目录中的可选模型")) {
    emit("imported");
  }
}
</script>
