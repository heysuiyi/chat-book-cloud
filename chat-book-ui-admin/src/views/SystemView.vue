<template>
  <section class="page-shell">
    <div class="workspace-intro">
      <h1>系统接入</h1>
    </div>

    <section class="panel">
      <div class="panel-header">
        <h2>平台数据</h2>
        <button class="panel-action-button" :disabled="loading" type="button" @click="loadStatistics">刷新数据</button>
      </div>
      <p v-if="loading" class="meta-line" role="status">正在读取平台数据…</p>
      <p v-else-if="errorMessage" class="form-message error" role="alert">{{ errorMessage }}</p>
      <dl v-if="snapshot" class="metric-grid">
        <div v-for="metric in snapshot.metrics" :key="metric.label" class="stack-item">
          <dt class="metric-label">{{ metric.label }}</dt>
          <dd class="text-2xl font-semibold">{{ metric.value }}</dd>
        </div>
      </dl>
    </section>

    <ModelConfigPanel />

    <section class="panel">
      <div class="panel-header">
        <h2>服务与接口</h2>
      </div>
      <div class="stack-list">
        <details v-for="service in dashboardServices" :key="service.service" class="stack-item">
          <summary class="cursor-pointer">{{ service.service }}</summary>
          <p>{{ service.responsibility }}</p>
          <p class="mono wrap-anywhere">{{ service.currentApi }}</p>
          <p>{{ service.backendGap }}</p>
        </details>
      </div>
    </section>
  </section>
</template>

<script setup lang="ts">
import { onMounted, ref } from "vue";
import ModelConfigPanel from "@/views/ModelConfigPanel.vue";
import { dashboardServices } from "@/data/admin-config";
import { BrowserApiError, getDashboardSnapshot } from "@/services/admin-api";
import type { DashboardSnapshot } from "@/types/admin";

const snapshot = ref<DashboardSnapshot>();
const loading = ref(false);
const errorMessage = ref("");

async function loadStatistics() {
  loading.value = true;
  errorMessage.value = "";
  try {
    snapshot.value = await getDashboardSnapshot();
  } catch (error) {
    errorMessage.value = error instanceof BrowserApiError ? error.message : "平台数据读取失败，请稍后重试。";
  } finally {
    loading.value = false;
  }
}

onMounted(loadStatistics);
</script>
