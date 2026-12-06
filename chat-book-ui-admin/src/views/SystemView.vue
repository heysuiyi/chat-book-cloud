<template>
  <section class="page-shell">
    <section class="panel">
      <div class="panel-header">
        <h2>已接入服务</h2>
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
import { dashboardServices } from "@/data/admin-config";
</script>
