<template>
  <section class="page-shell">
    <div class="workspace-intro">
      <h1>界面主题</h1>
      <p>选择管理端外观，设置会保存在当前浏览器。</p>
    </div>

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
      <button
        v-for="theme in themeStore.themes"
        :key="theme.value"
        class="panel text-left"
        :aria-pressed="themeStore.currentTheme === theme.value"
        type="button"
        @click="themeStore.setTheme(theme.value)"
      >
        <span class="theme-preview" :data-theme="theme.value" aria-hidden="true">
          <span class="theme-preview-sidebar"></span>
          <span class="theme-preview-content"><span></span><span></span></span>
        </span>
        <span>
          <strong class="block">{{ theme.label }}</strong>
          <span class="meta-line">{{ theme.subtitle }}</span>
        </span>
      </button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { useThemeStore } from "@/stores/theme";

const themeStore = useThemeStore();
</script>
