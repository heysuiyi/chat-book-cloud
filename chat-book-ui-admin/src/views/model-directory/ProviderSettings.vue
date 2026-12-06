<template>
  <section class="directory-section">
    <form class="directory-section" @submit.prevent="saveDefaults">
      <div class="directory-bar">
        <h4>任务默认项</h4>
        <button
          class="directory-button"
          data-variant="primary"
          type="submit"
          :disabled="busy || !Object.keys(changes).length"
        >
          保存默认项
        </button>
      </div>
      <p v-if="!selectable.length" class="directory-hint">
        当前无可调用模型。请先在「模型」中完成上架。
      </p>
      <AdminTableRegion label="任务默认模型列表">
        <table class="directory-table">
          <thead>
            <tr>
              <th scope="col">任务</th>
              <th scope="col">默认模型</th>
              <th scope="col">当前状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="task in rows" :key="task.id">
              <th scope="row">{{ task.label }}</th>
              <td>
                <select
                  v-model="draft[task.id]"
                  :aria-label="task.label + '默认模型'"
                  :disabled="busy || !selectable.length"
                >
                  <option :value="null" :disabled="!task.inheritsChat">
                    {{ task.inheritsChat ? "沿用聊天模型" : "未设置" }}
                  </option>
                  <option
                    v-for="model in task.options"
                    :value="model.id"
                    :key="model.id"
                    :disabled="!available(model, directory)"
                  >
                    {{ model.displayName }}{{ available(model, directory) ? "" : "（不可用）" }}
                  </option>
                </select>
              </td>
              <td>
                <span class="directory-badge" :data-tone="task.ready ? 'success' : 'warning'">
                  {{ task.ready ? "可调用" : task.effective === undefined ? "未设置" : "不可调用" }}
                </span>
              </td>
            </tr>
          </tbody>
        </table>
      </AdminTableRegion>
    </form>

    <section class="directory-card directory-card-header directory-bar">
      <div>
        <h4>服务端默认厂商</h4>
        <p class="directory-muted">
          {{
            isDefault
              ? "当前厂商已作为服务端默认。"
              : ready
                ? "任务默认模型均可调用。"
                : "配置可调用的任务默认模型后，即可设为服务端默认。"
          }}
        </p>
      </div>
      <button
        v-if="!isDefault"
        class="directory-button"
        type="button"
        :disabled="busy || !ready"
        @click="makeDefault"
      >
        设为服务端默认
      </button>
    </section>
    <section class="directory-card directory-card-header directory-bar">
      <div>
        <h4>厂商状态</h4>
        <p class="directory-muted">
          {{
            provider.enabled
              ? "厂商已启用，可以使用已上架的模型。"
              : "厂商已下架，旗下模型暂不可调用。"
          }}
        </p>
      </div>
      <button
        class="directory-button"
        :data-variant="provider.enabled ? 'danger' : undefined"
        type="button"
        :disabled="busy"
        @click="provider.enabled ? (confirming = true) : toggle()"
      >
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
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import DirectoryDialog from "./DirectoryDialog.vue";
import {
  available,
  commentReadingTask,
  defaultsReady,
  taskDefaultId,
  tasks,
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
const draft = ref<Record<string, number | null>>({});
const confirming = ref(false);
const replacement = ref("");
const isDefault = computed(() => props.directory.state.defaultProviderId === props.provider.id);
const models = computed(() =>
  props.directory.models.filter((model) => model.providerId === props.provider.id)
);
const selectable = computed(() =>
  models.value.filter((model) => available(model, props.directory))
);
const rows = computed(() =>
  tasks.map((task) => {
    const current = taskModel(props.provider.id, task.id);
    const effective = taskDefaultId(props.directory, props.provider.id, task.id);
    return {
      ...task,
      current,
      effective,
      inheritsChat: task.id === commentReadingTask,
      ready: selectable.value.some((model) => model.id === effective),
      options: models.value.filter(
        (model) => model.id === current || available(model, props.directory)
      ),
    };
  })
);
const changes = computed(() =>
  Object.fromEntries(
    rows.value.flatMap(({ id, current }) => {
      const pending = draft.value[id];
      const valid = (id === commentReadingTask && pending === null)
        || selectable.value.some((model) => model.id === pending);
      return pending !== current && valid ? [[id, pending]] : [];
    })
  )
);
const ready = computed(() => rows.value.every((task) => task.ready));
const replacements = computed(() =>
  props.directory.providers.filter(
    (candidate) =>
      candidate.id !== props.provider.id && defaultsReady(candidate.id, props.directory)
  )
);

watch(
  () => props.directory.state.revision,
  () => {
    draft.value = Object.fromEntries(rows.value.map(({ id, current }) => [id, current]));
  },
  { immediate: true }
);
watch(confirming, () => {
  replacement.value = "";
});

function taskModel(providerId: string, taskId: string) {
  return (
    props.directory.defaults.find(
      (item) => item.providerId === providerId && item.taskCode === taskId
    )?.modelId ?? null
  );
}

function saveDefaults() {
  return props.submit(
    "/defaults",
    "PUT",
    {
      providerId: props.provider.id,
      models: changes.value,
      defaultProviderId: null,
    },
    "已保存任务默认项"
  );
}

function makeDefault() {
  return props.submit(
    "/defaults",
    "PUT",
    {
      providerId: props.provider.id,
      models: {},
      defaultProviderId: props.provider.id,
    },
    "已更新服务端默认厂商"
  );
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
