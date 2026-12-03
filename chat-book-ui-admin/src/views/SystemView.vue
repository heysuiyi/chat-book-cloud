<template>
  <section class="page-shell">
    <div class="workspace-intro">
      <h1>系统接入</h1>
    </div>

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
import ModelConfigPanel from "@/views/ModelConfigPanel.vue";
import { dashboardServices } from "@/data/admin-config";
</script>
