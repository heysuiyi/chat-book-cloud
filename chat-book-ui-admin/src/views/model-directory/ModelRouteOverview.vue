<template>
  <section class="route-overview" aria-labelledby="route-heading">
    <header class="route-heading directory-inline">
      <h2 id="route-heading">{{ provider.displayName }} 路由</h2>
      <span class="directory-badge" :data-tone="provider.enabled ? 'success' : 'neutral'">
        {{ provider.enabled ? "厂商已启用" : "厂商已下架" }}
      </span>
    </header>

    <dl class="route-metrics">
      <div>
        <dt>可用模型</dt>
        <dd>
          {{ availableCount }} <small>/ {{ rows.length }}</small>
        </dd>
      </div>
      <div>
        <dt>已设置默认模型的任务</dt>
        <dd>
          {{ tasks.length - unassignedTasks.length }} <small>/ {{ tasks.length }}</small>
        </dd>
      </div>
      <div>
        <dt>渠道</dt>
        <dd>{{ channelSummary.length }}</dd>
      </div>
    </dl>

    <div
      v-if="unassignedTasks.length"
      class="directory-feedback directory-inline route-warning"
      data-tone="warning"
    >
      <p>未设置有效默认模型 · {{ unassignedTasks.map((task) => task.label).join("、") }}</p>
      <button class="directory-link" type="button" :disabled="busy" @click="emit('open-defaults')">
        设置任务默认项
      </button>
    </div>

    <div v-if="rows.length" class="route-matrix">
      <div class="route-columns route-grid" aria-hidden="true">
        <span>对外模型</span>
        <span>默认任务</span>
        <span>渠道与上游模型</span>
      </div>
      <ul class="route-rows" role="list" aria-label="模型路由">
        <li v-for="row in rows" :key="row.model.id" class="route-row route-grid">
          <div class="route-model">
            <button
              class="directory-link"
              type="button"
              :disabled="busy"
              @click="emit('open-model', row.model.id)"
            >
              {{ row.model.displayName }}
            </button>
            <code v-if="row.model.displayName !== row.model.modelKey">{{ row.model.modelKey }}</code>
            <span class="directory-badge" :data-tone="row.tone">{{ row.label }}</span>
          </div>
          <div class="route-group" role="group" aria-label="默认任务">
            <span class="route-mobile-label" aria-hidden="true">默认任务</span>
            <div class="directory-inline">
              <span v-for="task in row.tasks" :key="task.id" class="directory-badge" data-tone="accent">
                {{ task.label }}
              </span>
              <span v-if="!row.tasks.length" class="directory-muted">无默认任务</span>
            </div>
          </div>
          <div class="route-group">
            <span class="route-mobile-label" aria-hidden="true">渠道与上游模型</span>
            <ul class="route-channels" role="list" aria-label="渠道与上游模型">
              <li
                v-for="route in row.routes"
                :key="route.channel.id"
                class="route-channel"
                :data-preferred="route.preferred"
              >
                <div class="route-channel-name directory-inline">
                  <button
                    class="directory-link"
                    type="button"
                    :disabled="busy"
                    @click="emit('open-channel', route.channel.id)"
                  >
                    {{ route.channel.name }}
                  </button>
                  <span class="directory-muted">{{ route.preferred ? "首选" : "其他绑定" }}</span>
                </div>
                <code v-if="route.binding" class="route-upstream">{{
                  route.binding.upstreamModelId
                }}</code>
                <span class="directory-badge" :data-tone="route.tone">{{ route.label }}</span>
              </li>
              <li v-if="!row.hasPreferred" class="route-channel directory-muted">
                {{ row.model.preferredChannelId == null ? "未设置首选渠道" : "首选渠道缺失" }}
              </li>
            </ul>
          </div>
        </li>
      </ul>
    </div>
    <p v-else class="directory-empty">当前厂商暂无模型。可在「模型」中新增。</p>

    <section
      v-if="channelSummary.length"
      class="route-channel-summary"
      aria-labelledby="route-channels-heading"
    >
      <h3 id="route-channels-heading">渠道概况</h3>
      <ul role="list">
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
