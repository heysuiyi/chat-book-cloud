<template>
  <section class="directory-section route-overview" aria-labelledby="route-heading">
    <header class="directory-bar route-heading">
      <h4 id="route-heading">{{ provider.displayName }} 路由</h4>
      <div class="directory-inline" aria-label="路由统计">
        <span class="directory-badge" :data-tone="provider.enabled ? 'success' : 'neutral'">
          {{ provider.enabled ? "厂商已启用" : "厂商已下架" }}
        </span>
        <span class="directory-muted">{{ availableCount }} / {{ rows.length }} 个模型配置可用</span>
      </div>
    </header>

    <div v-if="unassignedTasks.length" class="directory-feedback directory-bar" data-tone="warning">
      <p>未设置有效默认模型 · {{ unassignedTasks.map((task) => task.label).join("、") }}</p>
      <button class="directory-link" type="button" :disabled="busy" @click="emit('open-defaults')">
        设置任务默认项
      </button>
    </div>

    <div class="route-layout" :class="{ 'has-channel-summary': channelSummary.length }">
      <div v-if="rows.length" class="directory-section">
        <div class="route-columns route-grid" aria-hidden="true">
          <span>默认任务</span>
          <span>对外模型</span>
          <span>渠道与上游模型</span>
        </div>
        <ul class="route-rows" aria-label="任务、模型与渠道关系">
          <li v-for="row in rows" :key="row.model.id" class="route-row route-grid">
            <div class="route-tasks" :class="{ 'has-tasks': row.tasks.length }">
              <span class="route-mobile-label" aria-hidden="true">默认任务</span>
              <span
                v-for="task in row.tasks"
                :key="task.id"
                class="directory-badge"
                data-tone="accent"
              >
                {{ task.label }}
              </span>
              <span v-if="!row.tasks.length" class="directory-muted">无默认任务</span>
            </div>
            <div class="route-node route-model" :data-available="row.available">
              <button
                class="directory-link"
                type="button"
                :disabled="busy"
                @click="emit('open-model', row.model.id)"
              >
                {{ row.model.displayName }}
              </button>
              <code v-if="row.model.displayName !== row.model.modelKey">{{
                row.model.modelKey
              }}</code>
              <span class="directory-badge" :data-tone="row.tone">{{ row.label }}</span>
            </div>
            <ul class="route-channels" aria-label="渠道">
              <li
                v-for="route in row.routes"
                :key="route.channel.id"
                class="route-node route-channel"
                :data-preferred="route.preferred"
              >
                <div class="route-channel-name">
                  <button
                    class="directory-link"
                    type="button"
                    :disabled="busy"
                    @click="emit('open-channel', route.channel.id)"
                  >
                    {{ route.channel.name }}
                  </button>
                  <span class="directory-muted">{{
                    route.preferred ? "首选渠道" : "其他绑定"
                  }}</span>
                </div>
                <code v-if="route.binding">{{ route.binding.upstreamModelId }}</code>
                <span class="directory-badge" :data-tone="route.tone">{{ route.label }}</span>
              </li>
              <li v-if="!row.hasPreferred" class="route-node route-placeholder directory-muted">
                {{ row.model.preferredChannelId == null ? "未设置首选渠道" : "首选渠道缺失" }}
              </li>
            </ul>
          </li>
        </ul>
      </div>
      <p v-else class="directory-empty">当前厂商暂无模型。可在「模型」中新增。</p>

      <section
        v-if="channelSummary.length"
        class="route-channel-summary"
        aria-label="当前厂商的渠道概况"
      >
        <h5>渠道概况</h5>
        <ul>
          <li v-for="{ channel, modelCount } in channelSummary" :key="channel.id">
            <button
              class="directory-link"
              type="button"
              :disabled="busy"
              @click="emit('open-channel', channel.id)"
            >
              {{ channel.name }}
            </button>
            <span class="directory-muted">{{ modelCount }} 个模型绑定</span>
            <span
              class="directory-badge"
              :data-tone="!channel.enabled ? 'neutral' : channel.configured ? 'success' : 'warning'"
            >
              {{ !channel.enabled ? "已停用" : channel.configured ? "已配置凭证" : "缺少凭证" }}
            </span>
          </li>
        </ul>
      </section>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import {
  available,
  bindingReady,
  tasks,
  verificationLabel,
  type Binding,
  type Channel,
  type ModelDirectory,
  type Provider,
} from "./model-directory";

const props = defineProps<{ directory: ModelDirectory; provider: Provider; busy: boolean }>();
const emit = defineEmits<{
  "open-model": [id: number];
  "open-channel": [id: number];
  "open-defaults": [];
}>();

const models = computed(() =>
  props.directory.models.filter((model) => model.providerId === props.provider.id)
);
const channels = computed(() =>
  props.directory.channels.filter((channel) => channel.providerId === props.provider.id)
);
const channelSummary = computed(() => {
  const bindingCounts = new Map<number, number>();
  for (const { channelId } of props.directory.bindings) {
    bindingCounts.set(channelId, (bindingCounts.get(channelId) ?? 0) + 1);
  }
  return channels.value.map((channel) => ({
    channel,
    modelCount: bindingCounts.get(channel.id) ?? 0,
  }));
});
const taskSelections = computed(() => {
  const defaults = props.directory.defaults.filter((item) => item.providerId === props.provider.id);
  return tasks.map((task) => ({
    ...task,
    modelId: defaults.find((item) => item.taskCode === task.id)?.modelId,
  }));
});
const unassignedTasks = computed(() =>
  taskSelections.value.filter((task) => !models.value.some((model) => model.id === task.modelId))
);

const rows = computed(() => {
  return models.value.map((model) => {
    const bindings = props.directory.bindings.filter((binding) => binding.modelId === model.id);
    const routes = channels.value
      .flatMap((channel) => {
        const binding = bindings.find((item) => item.channelId === channel.id);
        const preferred = channel.id === model.preferredChannelId;
        if (!binding && !preferred) return [];
        return [{ channel, binding, preferred, ...channelStatus(channel, binding) }];
      })
      .sort((left, right) => Number(right.preferred) - Number(left.preferred));
    const ready = available(model, props.directory);
    return {
      model,
      routes,
      tasks: taskSelections.value.filter((task) => task.modelId === model.id),
      hasPreferred: routes.some((route) => route.preferred),
      available: ready,
      label: !model.enabled ? "未上架" : ready ? "配置可用" : "路由不可用",
      tone: !model.enabled ? "neutral" : ready ? "success" : "warning",
    };
  });
});
const availableCount = computed(() => rows.value.filter((row) => row.available).length);

function channelStatus(channel: Channel, binding?: Binding) {
  if (!channel.enabled) return { label: "渠道已停用", tone: "neutral" };
  if (!channel.configured) return { label: "缺少凭证", tone: "warning" };
  if (!binding) return { label: "缺少模型绑定", tone: "warning" };
  if (!binding.enabled) return { label: "绑定已停用", tone: "neutral" };
  if (binding.metadata === null) return { label: "缺少上游模型信息", tone: "warning" };
  return {
    label: verificationLabel(binding, channel),
    tone: bindingReady(binding, channel) ? "success" : "warning",
  };
}
</script>
