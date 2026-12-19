<template>
  <div class="directory-split">
    <DirectoryList label="模型" placeholder="搜索模型名称或 ID" :items="items" :busy="busy"
      :selected-id="selected?.id" @select="selectedId = $event" @create="edit()" />
    <section v-if="selected && status" :key="selected.id" class="directory-detail">
      <header class="directory-bar directory-detail-header">
        <div>
          <div class="directory-inline">
            <h2>{{ selected.displayName }}</h2>
            <span class="directory-badge" :data-tone="status.tone">{{ status.label }}</span>
          </div>
          <div class="directory-meta">
            <code>{{ selected.modelKey }}</code>
            <span v-if="directory.modelContextWindows?.[selected.id]">上下文 {{ directory.modelContextWindows[selected.id].toLocaleString() }} tokens</span>
          </div>
        </div>
        <div class="directory-inline">
          <button class="directory-button" type="button" :disabled="busy" @click="edit(selected)">编辑模型</button>
          <button v-if="selected.enabled" class="directory-button" data-variant="danger" type="button" :disabled="busy" @click="confirming = true">下架模型</button>
        </div>
      </header>
      <div class="directory-bar directory-assignment">
        <div>
          <span class="directory-muted">默认任务</span>
          <p>{{ usedBy || '暂无任务使用此模型作为默认项' }}</p>
        </div>
        <button class="directory-link" type="button" :disabled="busy" @click="emit('open-defaults')">分配任务</button>
      </div>
      <p v-if="issue" class="directory-feedback" data-tone="warning">{{ issue }}</p>
      <RouteBindings v-bind="props" :model="selected"
        @open-channel="emit('open-channel', $event)" @open-defaults="emit('open-defaults')" />
      <DisableRouteDialog v-if="confirming" v-bind="props" :target="selected" @close="confirming = false" />
    </section>
    <div v-else class="directory-welcome">
      <h2>添加 {{ provider.displayName }} 的对外模型</h2>
      <p>可以从渠道绑定上游模型，也可以先登记对外模型，再选择渠道。</p>
      <div class="directory-inline">
        <button type="button" class="directory-button" data-variant="primary" :disabled="busy" @click="emit('open-channel')">前往渠道接入</button>
        <button type="button" class="directory-button" :disabled="busy" @click="edit()">新增模型</button>
      </div>
    </div>

    <DirectoryDialog
      v-if="form"
      :title="form.id ? '编辑模型' : '新增模型'"
      :busy="busy"
      :error="error"
      @close="form = null"
    >
      <form class="directory-form" @submit.prevent="save">
        <p v-if="!form.id" class="directory-muted">先登记创作端显示的模型，再为它绑定 {{ provider.displayName }} 的渠道。</p>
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
              :disabled="selected?.enabled && !ready && channel.id !== selected.preferredChannelId"
            >
              {{ channel.name }}{{ ready ? "" : "（不可用）" }}
            </option>
          </select></label
        >
        <p v-if="selected?.enabled && form.id && form.preferred !== selected.preferredChannelId" class="directory-feedback" data-tone="warning">
          保存后，新的调用将使用所选渠道。{{ usedBy.length ? '受影响的任务包括' + usedBy + '。' : '' }}
        </p>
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


  </div>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import DirectoryList from "./DirectoryList.vue";
import DisableRouteDialog from "./DisableRouteDialog.vue";
import RouteBindings from "./RouteBindings.vue";
import { bindingReady, modelIdPattern, modelStatus, preferredRoute, routeIssue, tasksUsing, type Model, type DirectoryContext } from "./model-directory";

const props = defineProps<DirectoryContext>();
const selectedId = defineModel<number | null>("selectedId", { required: true });
const emit = defineEmits<{ "open-channel": [id?: number]; "open-defaults": [] }>();
const models = computed(() => props.directory.models.filter((item) => item.providerId === props.provider.id));
const items = computed(() => models.value.map((model) => ({
  id: model.id,
  title: model.displayName,
  subtitle: model.modelKey,
  ...modelStatus(model, props.directory),
})));
const selected = computed(() => models.value.find((item) => item.id === selectedId.value) ?? models.value[0]);
const status = computed(() => selected.value && modelStatus(selected.value, props.directory));
const routes = computed(() =>
  props.directory.channels.flatMap((channel) => {
    const binding = props.directory.bindings.find(
      (item) => item.channelId === channel.id && item.modelId === selected.value?.id
    );
    return binding && channel.providerId === props.provider.id ? [{ channel, ready: bindingReady(binding, channel) }] : [];
  })
);
const issue = computed(() => {
  const model = selected.value;
  if (!model) return "";
  if (!props.provider.enabled) return "厂商已下架，请先在厂商设置中启用。";
  if (!routes.value.length) return "先绑定一条渠道，并验证它使用的上游模型。";
  const {channel, binding} = preferredRoute(model, props.directory);
  if (!channel) return "请从下方选择可用的首选渠道。模型仅通过首选渠道调用。";
  const problem = routeIssue(channel, binding);
  return problem ? `首选渠道「${channel.name}」${problem}，可修复该绑定或切换到其他可用渠道。` : "";
});
const usedBy = computed(() => selected.value
  ? tasksUsing(props.directory, props.provider.id, [selected.value.id]).map((task) => task.label).join("、") : "");
const confirming = ref(false);
const form = ref<{ id?: number; key: string; name: string; preferred: number | null } | null>(null);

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
  selectedId.value =
    draft.id ?? models.value.find((model) => model.modelKey === draft.key)?.id ?? null;
  form.value = null;
}
</script>
