<template>
  <section class="directory-section directory-settings">
    <form class="directory-section" @submit.prevent="saveDefaults(false)">
      <div class="directory-bar">
        <div>
          <h2>任务默认模型</h2>
          <p class="directory-muted">未指定模型时，使用对应任务的默认模型。保存前可核对实际调用的渠道。</p>
        </div>
        <div class="directory-inline">
          <button v-if="dirty" class="directory-link" type="button" :disabled="busy" @click="reset">撤销更改</button>
          <button class="directory-button" data-variant="primary" type="submit" :disabled="busy || !dirty">
            保存默认项{{ dirty ? '（' + Object.keys(changes).length + '）' : '' }}
          </button>
        </div>
      </div>
      <div v-if="selectable.length" class="directory-inline directory-assignment">
        <label for="default-bulk">统一设置</label>
        <select id="default-bulk" v-model="bulkId" :disabled="busy">
          <option :value="null" disabled>选择可调用模型</option>
          <option v-for="model in selectable" :key="model.id" :value="model.id">
            {{ model.displayName }} · {{ model.modelKey }}
          </option>
        </select>
        <button class="directory-button" type="button" :disabled="busy || bulkId === null" @click="applyAll">应用到全部任务</button>
        <span class="directory-muted">评论 @AI 将沿用聊天模型。</span>
      </div>
      <div v-else class="directory-feedback directory-inline" data-tone="warning">
        {{ provider.enabled ? "暂时没有可调用的模型。" : "厂商已下架，请先在下方启用厂商。" }}
        <button v-if="provider.enabled" type="button" class="directory-link" :disabled="busy" @click="emit('open-model')">管理对外模型</button>
      </div>
      <ul class="task-assignments" aria-label="任务默认模型列表" role="list">
        <li v-for="task in rows" :key="task.id">
          <label :for="'task-' + task.id">{{ task.label }}</label>
          <select :id="'task-' + task.id" v-model="draft[task.id]" :aria-label="task.label + '默认模型'"
            :disabled="busy || (!selectable.length && (!task.inheritsChat || task.current === null))">
            <option :value="null" :disabled="!task.inheritsChat">{{ task.inheritsChat ? "沿用聊天模型" : "未设置" }}</option>
            <option v-for="model in task.options" :value="model.id" :key="model.id" :disabled="!selectable.includes(model)">
              {{ model.displayName }} · {{ model.modelKey }}{{ selectable.includes(model) ? "" : "（不可用）" }}
            </option>
          </select>
          <div class="task-route">
            <span class="directory-status" :data-tone="task.ready ? 'success' : 'warning'">
              {{ task.ready ? "可调用" : task.effective === null ? "未设置" : "不可调用" }}
            </span>
            <span v-if="task.inheritsChat && draft[task.id] === null && task.model">{{ task.model.displayName }}</span>
            <span v-if="task.ready && task.route?.channel">{{ task.route.channel.name }} / {{ task.route.binding?.upstreamModelId }}</span>
            <button v-else-if="task.model" class="directory-link" type="button" :disabled="busy" @click="emit('open-model',task.model.id)">检查模型</button>
          </div>
        </li>
      </ul>
    </form>
    <section class="directory-bar directory-setting">
      <div>
        <h3>服务端默认厂商</h3>
        <p class="directory-muted">{{ isDefault ? "当前默认厂商为 " + provider.displayName + "。" :
          ready ? "全部任务均有可调用的模型。" : "全部任务均有可调用的模型后，可设为默认厂商。" }}</p>
      </div>
      <button v-if="!isDefault" class="directory-button" type="button" :disabled="busy || !ready" @click="saveDefaults(true)">
        {{ dirty ? "保存并设为默认厂商" : "设为默认厂商" }}
      </button>
    </section>
    <section class="directory-bar directory-setting">
      <div>
        <h3>{{ provider.displayName }} 厂商状态</h3>
        <p class="directory-muted">{{ provider.enabled ? "厂商已启用，下架将影响所有渠道和模型。" : "厂商已下架，旗下模型暂不可调用。" }}</p>
      </div>
      <button class="directory-button" :data-variant="provider.enabled ? 'danger' : 'primary'"
        type="button" :disabled="busy" @click="provider.enabled ? (confirming = true) : toggle()">
        {{ provider.enabled ? "下架厂商" : "启用厂商" }}
      </button>
    </section>
        <DirectoryDialog
      v-if="confirming"
      title="下架厂商"
      :busy="busy"
      :error="error"
      @close="confirming = false"
    >
      <form class="directory-form" @submit.prevent="toggle">
        <p>下架后，{{ provider.displayName }} 的所有模型将停止对外提供调用。</p>
        <label v-if="isDefault"
          >接替的服务端默认厂商<select v-model="replacement" :disabled="busy">
            <option value="">暂停服务端默认调用</option>
            <option v-for="candidate in replacements" :key="candidate.id" :value="candidate.id">
              {{ candidate.displayName }}
            </option>
          </select></label
        >
        <footer class="directory-dialog-actions">
          <button
            class="directory-button"
            type="button"
            :disabled="busy"
            @click="confirming = false"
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
import DirectoryDialog from "./DirectoryDialog.vue";
import {
  available, commentReadingTask, defaultsReady, preferredRoute, tasks, type DirectoryContext,
} from "./model-directory";

const props = defineProps<DirectoryContext>();
const emit = defineEmits<{ "open-model": [id?: number] }>();
const draft = ref<Record<string, number | null>>({});
const bulkId = ref<number | null>(null);
const confirming = ref(false);
const replacement = ref("");
const isDefault = computed(() => props.directory.state.defaultProviderId === props.provider.id);
const models = computed(() => props.directory.models.filter((model) => model.providerId === props.provider.id));
const selectable = computed(() => models.value.filter((model) => available(model, props.directory)));
const current = computed(() => Object.fromEntries(tasks.map((task) => [
  task.id, props.directory.defaults.find((item) =>
    item.providerId === props.provider.id && item.taskCode === task.id)?.modelId ?? null,
])));
const rows = computed(() => tasks.map((task) => {
  const inheritsChat = task.id === commentReadingTask;
  const effective = draft.value[task.id] ?? (inheritsChat ? draft.value.chat : null);
  const model = models.value.find((item) => item.id === effective);
  return {
    ...task, inheritsChat, effective, model, current: current.value[task.id],
    ready: !!model && selectable.value.includes(model),
    route: model && preferredRoute(model, props.directory),
    options: models.value.filter((item) => item.id === current.value[task.id] || selectable.value.includes(item)),
  };
}));
const changes = computed(() => Object.fromEntries(
  Object.entries(draft.value).filter(([key,value]) => value !== current.value[key])
));
const dirty = computed(() => !!Object.keys(changes.value).length);
const ready = computed(() => rows.value.every((task) => task.ready));
const replacements = computed(() => props.directory.providers.filter(
  (candidate) => candidate.id !== props.provider.id && defaultsReady(candidate.id, props.directory)
));

watch(() => props.directory.state.revision, reset, { immediate: true });
watch(confirming, () => { replacement.value = ""; });

function reset() {
  draft.value = { ...current.value };
  bulkId.value = null;
}
function applyAll() {
  if (bulkId.value === null) return;
  for (const task of tasks) draft.value[task.id] = task.id === commentReadingTask ? null : bulkId.value;
}
function saveDefaults(makeDefault: boolean) {
  if (!dirty.value && !makeDefault) return;
  return props.submit("/defaults", "PUT", {
    providerId: props.provider.id, models: changes.value,
    defaultProviderId: makeDefault ? props.provider.id : null,
  }, makeDefault ? "已更新服务端默认厂商和任务默认项" : "已保存任务默认项");
}

async function toggle() {
  if (
    await props.submit(
      `/providers/${props.provider.id}/status`,
      "PUT",
      {
        enabled: !props.provider.enabled,
        replacement: replacement.value ? { defaultProviderId: replacement.value } : null,
      },
      props.provider.enabled ? "厂商已下架" : "厂商已启用"
    )
  )
    confirming.value = false;
}
</script>
