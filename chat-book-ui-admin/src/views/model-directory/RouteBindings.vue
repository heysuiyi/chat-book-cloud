<template>
  <section class="directory-section">
    <div class="directory-bar">
      <h3>{{ channel ? "已绑定模型" : "已绑定渠道" }} <small>{{ rows.length }}</small></h3>
      <div class="directory-inline">
        <template v-if="channel">
          <button class="directory-button" type="button" :disabled="busy" @click="form = {}">手动绑定</button>
          <button v-if="provider.adapterCode !== 'minimax'" type="button" class="directory-button" data-variant="primary"
            :disabled="busy || !channel.configured" @click="form = { catalog: true }">上游目录</button>
        </template>
        <button v-else-if="unbound" type="button" class="directory-button" data-variant="primary"
          :disabled="busy" @click="form = {}">绑定渠道</button>
        <button v-else type="button" class="directory-button" :disabled="busy" @click="emit('open-channel')">前往渠道接入</button>
      </div>
    </div>
    <label v-if="rows.length > 5" class="directory-search">
      <span class="sr-only">搜索绑定</span>
      <input type="search" v-model.trim="query" :disabled="busy" :placeholder="channel ? '搜索对外模型或上游 ID' : '搜索渠道或上游 ID'" />
    </label>
    <ul v-if="filtered.length" class="binding-list" role="list" :aria-label="channel ? '渠道绑定模型列表' : '模型绑定渠道列表'">
      <li v-for="row in filtered" :key="row.channel.id + '-' + row.model.id" class="binding-row">
        <div class="binding-target">
          <div class="directory-inline">
            <button type="button" class="directory-link" :disabled="busy"
              @click="channel ? emit('open-model', row.model.id) : emit('open-channel', row.channel.id)">
              {{ channel ? row.model.displayName : row.channel.name }}
            </button>
            <span v-if="row.preferred" class="directory-badge" data-tone="accent">首选</span>
            <span v-if="channel" class="directory-status" :data-tone="row.status.tone">{{ row.status.label }}</span>
          </div>
          <code v-if="channel && row.model.displayName !== row.model.modelKey">{{ row.model.modelKey }}</code>
          <div class="directory-muted">上游 <code>{{ row.binding.upstreamModelId }}</code></div>
        </div>
        <div class="binding-state">
          <span class="directory-badge" :data-tone="row.binding.enabled && row.verified ? 'success' : 'warning'">
            {{ row.binding.enabled ? verificationLabel(row.binding, row.channel) : "绑定已停用" }}
          </span>
          <span v-if="model && !row.channel.enabled" class="directory-muted">渠道未启用</span>
          <button type="button" class="directory-link" :disabled="busy" @click="windowTarget = row">
            上下文 {{ row.context?.toLocaleString() ?? '自动' }}
          </button>
        </div>
        <div class="binding-actions">
          <div class="directory-inline">
            <button class="directory-link" type="button" :disabled="busy" @click="form = { binding: row.binding }">编辑绑定</button>
            <button v-if="row.channel.configured" class="directory-link" type="button" :disabled="busy"
              @click="test(row)">{{ testing === row.binding ? '测试中…' : '调用测试' }}</button>
            <button v-else-if="model" class="directory-link" type="button" :disabled="busy" @click="emit('open-channel', row.channel.id)">配置凭证</button>
          </div>
          <button v-if="model && !row.channel.enabled && row.verified && row.binding.enabled && row.channel.configured"
            class="directory-button" type="button" :disabled="busy"
            @click="submit('/channels/' + row.channel.id + '/status', 'PUT', { enabled: true }, '渠道已启用')">启用渠道</button>
          <button v-else-if="row.ready && provider.enabled && !row.model.enabled" type="button"
            class="directory-button" data-variant="primary" :disabled="busy" @click="publish(row)">
            {{ row.preferred ? "上架模型" : "设为首选并上架" }}
          </button>
          <button v-else-if="row.ready && !row.preferred" class="directory-button" type="button" :disabled="busy || (row.model.enabled && !provider.enabled)"
            @click="setPreferred(row)">设为首选</button>
        </div>
      </li>
    </ul>
    <p v-else-if="rows.length" class="directory-empty">没有匹配的绑定。</p>
    <p v-else class="directory-empty">
      {{ channel ? "绑定将对外模型映射到这条渠道的上游模型。可以新建对外模型，也可以选择已有模型。" :
        unbound ? "选择一个渠道并指定它的上游模型 ID。" : "当前厂商还没有渠道，请先接入渠道。" }}
    </p>
    <div v-if="channel && rows.some((row) => row.preferred && row.status.tone === 'success')" class="directory-inline directory-muted">
      已上架的模型可用于任务默认项。
      <button type="button" class="directory-link" :disabled="busy" @click="emit('open-defaults')">分配任务</button>
    </div>

    <BindingDialog v-if="form" v-bind="props" :binding="form.binding" :start-in-catalog="form.catalog"
      @close="form = null" @saved="bindingSaved" />
    <DirectoryDialog v-if="windowTarget" title="上游模型上下文" :busy="busy" :error="error" @close="windowTarget = null">
      <form class="directory-form" @submit.prevent="saveWindow">
        <p>{{ windowTarget.channel.name }} · {{ windowTarget.binding.upstreamModelId }}</p>
        <label>上下文大小（tokens）
          <input v-model="windowDraft" type="number" min="1" max="2147483647" step="1"
            :placeholder="windowTarget.binding.metadata?.contextWindowTokens?.toString() ?? '自动'" autofocus :disabled="busy" />
          <small>留空恢复自动值。此渠道中使用相同上游 ID 的绑定共享此设置。</small>
        </label>
        <footer class="directory-dialog-actions">
          <button class="directory-button" type="button" :disabled="busy" @click="windowTarget = null">取消</button>
          <button class="directory-button" type="submit" data-variant="primary" :disabled="busy">保存上下文</button>
        </footer>
      </form>
    </DirectoryDialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import BindingDialog from "./BindingDialog.vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import { bindingReady, modelStatus, tasksUsing, verificationLabel, verified,
  type Binding, type Channel, type DirectoryContext, type Model } from "./model-directory";

const props = defineProps<DirectoryContext & { channel?: Channel; model?: Model }>();
const emit = defineEmits<{ "open-model": [id: number]; "open-channel": [id?: number]; "open-defaults": [] }>();
const form = ref<{ binding?: Binding; catalog?: boolean } | null>(null);
const testing = ref<Binding>();
const query = ref("");
const lastEdited = ref("");
const unbound = computed(() => props.directory.channels.some((item) =>
  item.providerId === props.provider.id && !props.directory.bindings.some((binding) =>
    binding.channelId === item.id && binding.modelId === props.model?.id)));
const rows = computed(() => {
  const { directory, provider } = props;
  return directory.bindings.flatMap((binding) => {
    if (props.channel && binding.channelId !== props.channel.id) return [];
    if (props.model && binding.modelId !== props.model.id) return [];
    const channel = directory.channels.find((item) => item.id === binding.channelId);
    const model = directory.models.find((item) => item.id === binding.modelId);
    if (channel?.providerId !== provider.id || model?.providerId !== provider.id) return [];
    const preferred = model.preferredChannelId === channel.id;
    const override = directory.upstreamContextWindows?.find((entry) =>
      entry.channelId === channel.id && entry.upstreamModelId === binding.upstreamModelId)?.contextWindowTokens;
    return [{
      channel, model, binding, preferred, override,
      context: override ?? (preferred ? directory.modelContextWindows?.[model.id] : null) ?? binding.metadata?.contextWindowTokens,
      verified: verified(binding, channel),
      ready: bindingReady(binding, channel),
      status: modelStatus(model, directory),
      priority: lastEdited.value === `${channel.id}-${model.id}` ? 2 : Number(!!props.model && preferred),
    }];
  }).sort((a, b) => b.priority - a.priority);
});
type Row = (typeof rows.value)[number];
const filtered = computed(() => rows.value.filter((row) =>
  [row.model.displayName, row.model.modelKey, row.channel.name, row.binding.upstreamModelId].some(
    (value) => value.toLowerCase().includes(query.value.toLowerCase()))));
const windowTarget = ref<Row | null>(null);
const windowDraft = ref<number | string>("");
watch(windowTarget, (target) => { windowDraft.value = target?.override ?? ""; });

async function saveWindow() {
  const row = windowTarget.value;
  if (!row) return;
  if (await props.submit(`/channels/${row.channel.id}/upstream-context-window`, "PUT",
      { upstreamModelId: row.binding.upstreamModelId, contextWindowTokens: windowDraft.value === "" ? null : Number(windowDraft.value) },
      "已保存上游模型的上下文大小")) windowTarget.value = null;
}

function bindingSaved(channelId: number, modelId: number) {
  query.value = "";
  lastEdited.value = `${channelId}-${modelId}`;
  form.value = null;
}

async function test(row: Row) {
  testing.value = row.binding;
  try {
    await props.submit(`/channels/${row.channel.id}/bindings/${row.model.id}/test`, "POST", undefined,
      `${row.channel.name} · ${row.binding.upstreamModelId} 调用验证通过`);
  } finally {
    testing.value = undefined;
  }
}

async function setPreferred({ model, channel }: Row) {
  if (model.enabled) {
    const usedBy = tasksUsing(props.directory, props.provider.id, [model.id]);
    const confirmed = await confirmAction({
      title: "切换首选渠道",
      description: `${model.displayName} 的新调用将使用「${channel.name}」。`,
      note: usedBy.length ? "涉及任务 " + usedBy.map((task) => task.label).join("、") : undefined,
      badge: "模型路由", confirmText: "确认切换",
    });
    if (!confirmed) return false;
  }
  return props.submit(`/models/${model.id}`, "PUT",
    { displayName: model.displayName, preferredChannelId: channel.id }, "已设为首选渠道");
}

async function publish(row: Row) {
  if (!row.preferred && !(await setPreferred(row))) return;
  await props.submit(`/models/${row.model.id}/status`, "PUT", { enabled: true }, "模型已上架");
}
</script>
