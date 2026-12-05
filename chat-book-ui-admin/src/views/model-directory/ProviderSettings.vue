<template>
  <section class="directory-section">
    <div class="directory-actions">
      <strong>{{ provider.displayName }} · {{ provider.enabled ? "已启用" : "已下架" }}</strong>
      <span>{{ channelCount }} 条渠道 · {{ selectable.length }} 个可用模型</span>
    </div>
    <form class="directory-form" @submit.prevent="saveDefaults">
      <label v-for="task in tasks" :key="task.id">
        {{ task.label }}
        <select v-model="defaults[task.id]" :disabled="busy">
          <option :value="null" disabled>未设置</option>
          <option v-for="model in defaultOptions(task.id)" :key="model.id" :value="model.id"
            :disabled="!available(model, directory)">{{ model.displayName }}{{ available(model, directory) ? "" : "（不可用）" }}</option>
        </select>
      </label>
      <label>
        <input v-model="makeDefault" type="checkbox" :disabled="busy || directory.state.defaultProviderId === provider.id" />
        设为服务端默认厂商
      </label>
      <div class="directory-actions">
        <button type="submit" :disabled="busy">保存默认项</button>
        <button type="button" :disabled="busy" @click="toggle">
          {{ provider.enabled ? "下架厂商" : "启用厂商" }}
        </button>
      </div>
    </form>
    <label v-if="provider.enabled && directory.state.defaultProviderId === provider.id">
      下架后的默认厂商
      <select v-model="replacement" :disabled="busy">
        <option value="">暂停默认调用</option>
        <option v-for="candidate in otherProviders" :key="candidate.id" :value="candidate.id">{{ candidate.displayName }}</option>
      </select>
    </label>
  </section>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watchEffect } from "vue";
import { available, tasks, type ModelDirectory, type Provider, type SubmitChange } from "./model-directory";

const props = defineProps<{ directory: ModelDirectory; provider: Provider; busy: boolean; submit: SubmitChange }>();
const defaults = reactive<Record<string, number | null>>({});
const makeDefault = ref(false);
const replacement = ref("");
const channelCount = computed(() => props.directory.channels.filter((channel) => channel.providerId === props.provider.id).length);
const providerModels = computed(() => props.directory.models.filter((model) => model.providerId === props.provider.id));
const selectable = computed(() => providerModels.value.filter((model) => available(model, props.directory)));
const otherProviders = computed(() => props.directory.providers.filter((provider) => provider.enabled && provider.id !== props.provider.id));

watchEffect(() => {
  for (const task of tasks) {
    defaults[task.id] = props.directory.defaults.find((value) =>
      value.providerId === props.provider.id && value.taskCode === task.id)?.modelId ?? null;
  }
  makeDefault.value = props.directory.state.defaultProviderId === props.provider.id;
  replacement.value = "";
});

function defaultOptions(task: string) {
  return providerModels.value.filter((model) => model.id === defaults[task] || available(model, props.directory));
}

function saveDefaults() {
  const models = Object.fromEntries(Object.entries(defaults).filter(([, id]) => selectable.value.some((model) => model.id === id)));
  return props.submit("/defaults", "PUT", {
    providerId: props.provider.id, models, defaultProviderId: makeDefault.value ? props.provider.id : null,
  }, "已保存默认模型");
}

function toggle() {
  return props.submit(`/providers/${props.provider.id}/status`, "PUT", {
    enabled: !props.provider.enabled,
    replacement: replacement.value ? { defaultProviderId: replacement.value } : null,
  }, props.provider.enabled ? "厂商已下架" : "厂商已启用");
}
</script>
