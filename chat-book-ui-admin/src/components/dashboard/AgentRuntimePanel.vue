<template>
  <section class="panel operations-panel" aria-labelledby="agent-runtime-heading" :aria-busy="loading">
    <div class="dashboard-panel-heading">
      <div>
        <h2 id="agent-runtime-heading">Agent 实例</h2>
        <p class="meta-line">响应本次请求的实例</p>
      </div>
      <span v-if="snapshot" class="meta-line">采样于 {{ time.format(new Date(snapshot.sampledAt)) }}</span>
    </div>

    <p v-if="failed" class="form-message error" role="alert">暂时无法读取 Agent 实例资源。</p>
    <p v-else-if="!snapshot" class="meta-line" role="status">正在读取实例资源…</p>
    <template v-else>
      <dl class="operations-metrics">
        <div v-for="metric in metrics" :key="metric.label">
          <dt>{{ metric.label }}</dt>
          <dd>
            {{ metric.value }}<small v-if="metric.limit != null"> / {{ metric.limit }}</small>
            <span v-if="metric.share != null" class="dashboard-bar-track" aria-hidden="true">
              <span :style="{ width: Math.min(100, metric.share * 100) + '%' }"></span>
            </span>
          </dd>
        </div>
      </dl>
      <p class="meta-line">已运行 {{ formatUptime(snapshot.uptimeSeconds) }}</p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { getAgentRuntime } from "@/services/admin-api";
import type { AgentRuntimeSnapshot } from "@/types/admin";

const props = defineProps<{ refreshKey: number }>();
const snapshot = ref<AgentRuntimeSnapshot>();
const loading = ref(false);
const failed = ref(false);
const time = new Intl.DateTimeFormat("zh-CN", { timeZone: "Asia/Shanghai", hour: "2-digit", minute: "2-digit", second: "2-digit" });
const percent = new Intl.NumberFormat("zh-CN", { style: "percent", maximumFractionDigits: 1 });
const memory = new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 1 });
const formatMemory = (bytes: number) => `${memory.format(bytes / 1048576)} MiB`;

const metrics = computed(() => {
  const value = snapshot.value;
  if (!value) return [];
  const { dispatch, heapUsedBytes, heapMaxBytes, processCpuLoad } = value;
  return [
    { label: "模型并发", value: dispatch.inFlight, limit: dispatch.workerLimit, share: dispatch.inFlight / dispatch.workerLimit },
    { label: "排队请求", value: dispatch.queued, limit: dispatch.queueLimit, share: dispatch.queueLimit ? dispatch.queued / dispatch.queueLimit : null },
    { label: "进程 CPU", value: processCpuLoad == null ? "—" : percent.format(processCpuLoad), share: processCpuLoad },
    { label: "JVM 堆内存", value: formatMemory(heapUsedBytes), limit: heapMaxBytes == null ? null : formatMemory(heapMaxBytes), share: heapMaxBytes ? heapUsedBytes / heapMaxBytes : null },
  ];
});

function formatUptime(seconds: number) {
  const days = Math.floor(seconds / 86400);
  const hours = Math.floor(seconds % 86400 / 3600);
  const minutes = Math.floor(seconds % 3600 / 60);
  if (days) return `${days} 天 ${hours} 小时`;
  if (hours) return `${hours} 小时 ${minutes} 分钟`;
  return minutes ? `${minutes} 分钟` : `${seconds} 秒`;
}

watch(() => props.refreshKey, async (_, __, onCleanup) => {
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  loading.value = true;
  failed.value = false;
  try {
    const result = await getAgentRuntime(controller.signal);
    if (!controller.signal.aborted) snapshot.value = result;
  } catch {
    if (!controller.signal.aborted) failed.value = true;
  } finally {
    if (!controller.signal.aborted) loading.value = false;
  }
}, { immediate: true });
</script>
