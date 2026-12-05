<template>
  <section class="directory-section">
    <div class="directory-actions">
      <label>
        模型
        <select v-model="selectedId" :disabled="busy">
          <option :value="null">新增模型</option>
          <option v-for="model in models" :key="model.id" :value="model.id">{{ model.displayName }}</option>
        </select>
      </label>
      <button v-if="selected" type="button" :disabled="busy" @click="toggle">
        {{ selected.enabled ? "下架模型" : "上架模型" }}
      </button>
    </div>
    <p v-if="selected">
      {{ available(selected, directory) ? "可调用" : selected.enabled ? "已启用，首选渠道或验证不可用" : "未上架" }}
      <span v-if="usedBy.length"> · 默认项：{{ usedBy.map((task) => task.label).join("、") }}</span>
    </p>
    <form class="directory-form" @submit.prevent="save">
      <label>显示名称 <input v-model.trim="name" required maxlength="160" :disabled="busy" /></label>
      <label>对外模型 ID <input v-model.trim="modelKey" required maxlength="128" :disabled="busy || !!selected" /></label>
      <label v-if="selected">首选渠道
        <select v-model="preferredChannelId" :disabled="busy">
          <option :value="null">未设置</option>
          <option v-for="channel in eligibleChannels" :key="channel.id" :value="channel.id">{{ channel.name }}</option>
        </select>
      </label>
      <button type="submit" :disabled="busy">保存模型</button>
    </form>
    <label v-if="selected?.enabled && usedBy.length && replacementModels.length">
      下架后的任务默认模型
      <select v-model="replacementId" :disabled="busy">
        <option :value="null">暂停受影响的默认调用</option>
        <option v-for="model in replacementModels" :key="model.id" :value="model.id">{{ model.displayName }}</option>
      </select>
    </label>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { available, tasks, type ModelDirectory, type Provider, type SubmitChange } from "./model-directory";

const props = defineProps<{ directory: ModelDirectory; provider: Provider; busy: boolean; submit: SubmitChange }>();
const models = computed(() => props.directory.models.filter((model) => model.providerId === props.provider.id));
const selectedId = ref<number | null>(models.value[0]?.id ?? null);
const selected = computed(() => models.value.find((model) => model.id === selectedId.value));
const eligibleChannels = computed(() => props.directory.channels.filter((channel) => props.directory.bindings
  .some((binding) => binding.modelId === selectedId.value && binding.channelId === channel.id)));
const usedBy = computed(() => tasks.filter((task) => props.directory.defaults
  .some((item) => item.modelId === selectedId.value && item.taskCode === task.id)));
const replacementModels = computed(() => models.value.filter((model) => model.id !== selectedId.value && available(model, props.directory)));
const name = ref("");
const modelKey = ref("");
const preferredChannelId = ref<number | null>(null);
const replacementId = ref<number | null>(null);

watch(selectedId, () => {
  name.value = selected.value?.displayName ?? "";
  modelKey.value = selected.value?.modelKey ?? "";
  preferredChannelId.value = selected.value?.preferredChannelId ?? null;
  replacementId.value = null;
}, { immediate: true });

async function save() {
  const editing = selected.value;
  const saved = await props.submit(editing ? `/models/${editing.id}` : "/models", editing ? "PUT" : "POST", {
    providerId: props.provider.id, modelKey: modelKey.value, displayName: name.value, preferredChannelId: preferredChannelId.value,
  }, "已保存模型");
  if (saved && !editing) selectedId.value = models.value.find((model) => model.modelKey === modelKey.value)?.id ?? null;
}

function toggle() {
  const model = selected.value;
  if (!model) return;
  const replacement = replacementId.value === null ? null : {
    providerId: props.provider.id,
    models: Object.fromEntries(usedBy.value.map((task) => [task.id, replacementId.value])),
  };
  return props.submit(`/models/${model.id}/status`, "PUT", { enabled: !model.enabled, replacement },
    model.enabled ? "模型已下架" : "模型已上架");
}
</script>
