<template>
  <DirectoryDialog :class="{ 'directory-catalog-dialog': catalog }"
    :title="catalog ? '上游目录' : binding ? '编辑模型绑定' : model ? '绑定渠道' : '绑定模型'"
    :busy="busy" :error="problem || error" @close="emit('close')">
    <UpstreamCatalog v-if="catalog && selectedChannel" :channel="selectedChannel" :directory="directory"
      :busy="busy" :submit="submit" :allow-bound="!!model || !!binding"
      @imported="emit('close')" @choose="choose" @manual="catalog = false" />
    <form v-else class="directory-form" @submit.prevent="save">
      <p v-if="channel" class="directory-muted">{{ provider.displayName }} / {{ channel.name }}</p>
      <label v-else>接入渠道
        <select v-model="channelId" :disabled="busy || !!binding" required>
          <option v-for="item in channels" :key="item.id" :value="item.id">
            {{ item.name }}{{ item.configured ? "" : "（缺少凭证）" }}
          </option>
        </select>
      </label>
      <div class="directory-field-action">
        <label for="upstream-id">上游模型 ID</label>
        <div class="directory-input-action">
          <input id="upstream-id" v-model.trim="upstreamId" required maxlength="128" :pattern="modelIdPattern"
            autofocus :disabled="busy" placeholder="厂商接口接受的模型 ID" />
          <button v-if="provider.adapterCode !== 'minimax' && selectedChannel?.configured"
            type="button" class="directory-button" :disabled="busy" @click="catalog = true">从目录选择</button>
        </div>
      </div>
      <div v-if="model || binding" class="directory-assignment">
        <span class="directory-muted">对外模型</span>
        <p>{{ selectedModel?.displayName }} · {{ selectedModel?.modelKey }}</p>
      </div>
      <template v-else>
        <label>对外模型
          <select v-model="modelId" :disabled="busy">
            <option :value="null">新建对外模型</option>
            <option v-for="item in models" :key="item.id" :value="item.id">{{ item.displayName }} · {{ item.modelKey }}</option>
          </select>
        </label>
        <div v-if="modelId === null" class="directory-section directory-assignment">
          <label>对外模型 ID
            <input v-model.trim="key" maxlength="128" :pattern="modelIdPattern" :disabled="busy"
              :placeholder="upstreamId || '默认沿用上游模型 ID'" />
            <small>创作端调用时使用，创建后固定。留空沿用上游 ID。</small>
          </label>
          <label>显示名称
            <input v-model.trim="displayName" maxlength="160" :disabled="busy" :placeholder="key || upstreamId || '默认沿用对外模型 ID'" />
          </label>
        </div>
      </template>
      <label class="directory-checkbox">
        <input v-model="enabled" type="checkbox" :disabled="busy" />启用绑定
      </label>
      <p v-if="created" class="directory-feedback" data-tone="warning">对外模型已创建，绑定尚未保存。可以继续重试。</p>
      <p v-if="affectsLive" class="directory-feedback" data-tone="warning">
        这是已上架模型的首选绑定。{{ enabled ? "更换上游 ID 后需重新验证，可能中断调用。" : "停用后将中断该模型的调用。" }}
        {{ usedBy.length ? "涉及任务 " + usedBy.map((task) => task.label).join("、") : "" }}
      </p>
      <footer class="directory-dialog-actions">
        <button type="button" class="directory-button" :disabled="busy" @click="emit('close')">取消</button>
        <button type="submit" class="directory-button" :data-variant="affectsLive ? 'danger' : 'primary'" :disabled="busy">
          {{ affectsLive ? '确认修改绑定' : modelId === null ? '创建模型并绑定' : '保存绑定' }}
        </button>
      </footer>
    </form>
  </DirectoryDialog>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import UpstreamCatalog from "./UpstreamCatalog.vue";
import { modelIdPattern, tasksUsing, type DirectoryContext, type Channel, type Model, type Binding } from "./model-directory";

const props = defineProps<DirectoryContext & {
  channel?: Channel;
  model?: Model;
  binding?: Binding;
  startInCatalog?: boolean;
}>();
const emit = defineEmits<{ close: []; saved: [channelId: number, modelId: number] }>();
const channels = computed(() => props.directory.channels.filter((item) =>
  item.providerId === props.provider.id && (props.binding || !isBound(item.id, props.model?.id))));
const channelId = ref(props.channel?.id ?? props.binding?.channelId ?? channels.value[0]?.id);
const selectedChannel = computed(() => channels.value.find((item) => item.id === channelId.value));
const providerModels = computed(() => props.directory.models.filter((item) => item.providerId === props.provider.id));
const models = computed(() => providerModels.value.filter((item) => !isBound(channelId.value, item.id)));
const modelId = ref(props.model?.id ?? props.binding?.modelId ?? null);
const selectedModel = computed(() => providerModels.value.find((item) => item.id === modelId.value));
const catalog = ref(props.startInCatalog);
const key = ref("");
const displayName = ref("");
const upstreamId = ref(props.binding?.upstreamModelId ?? props.model?.modelKey ?? "");
const enabled = ref(props.binding?.enabled ?? true);
const problem = ref("");
const created = ref(false);
const affectsLive = computed(() => props.binding && selectedModel.value?.enabled &&
  selectedModel.value.preferredChannelId === channelId.value && props.binding.enabled &&
  (!enabled.value || props.binding.upstreamModelId !== upstreamId.value));
const usedBy = computed(() => tasksUsing(props.directory, props.provider.id, modelId.value === null ? [] : [modelId.value]));

function isBound(channel: number | undefined, model: number | undefined) {
  return props.directory.bindings.some((item) => item.channelId === channel && item.modelId === model);
}

function choose(item: {id: string; label: string}) {
  problem.value = "";
  upstreamId.value = item.id;
  if (!props.binding && !props.model && modelId.value === null) {
    modelId.value = models.value.find((model) => model.modelKey === item.id)?.id ?? null;
    key.value = item.id;
    displayName.value = item.label;
  }
  catalog.value = false;
}

async function save() {
  const channel = selectedChannel.value;
  if (!channel || props.busy) return;
  problem.value = "";
  if (modelId.value === null) {
    const modelKey = key.value || upstreamId.value;
    const existing = providerModels.value.find((item) => item.modelKey === modelKey);
    if (existing) {
      problem.value = isBound(channel.id, existing.id)
        ? "该模型已绑定当前渠道。请编辑已有绑定，或更换对外模型 ID。"
        : "该 ID 已存在。请从对外模型列表中选择已有模型，或更换 ID。";
      return;
    }
    if (!(await props.submit("/models", "POST", {
      providerId: props.provider.id, modelKey, displayName: displayName.value || modelKey,
    }, "已创建对外模型"))) return;
    const saved = providerModels.value.find((item) => item.modelKey === modelKey);
    if (!saved) {
      problem.value = "暂未找到新建模型，请关闭弹窗刷新目录后继续绑定。";
      return;
    }
    modelId.value = saved.id;
    created.value = true;
  }
  if (!props.binding && isBound(channel.id, modelId.value)) {
    problem.value = "该模型已绑定当前渠道，请关闭弹窗后编辑已有绑定。";
    return;
  }
  if (await props.submit(`/channels/${channel.id}/bindings`, "PUT", {
    modelId: modelId.value, upstreamModelId: upstreamId.value, enabled: enabled.value,
  }, "已保存模型绑定")) emit("saved", channel.id, modelId.value);
}
</script>
