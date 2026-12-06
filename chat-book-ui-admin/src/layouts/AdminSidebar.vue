<template>
  <aside class="workspace-sidebar" @keydown.esc="closeMenuAndRestoreFocus">
    <RouterLink class="workspace-brand" to="/dashboard">
      <span class="workspace-mark" aria-hidden="true">C</span>
      <span><strong>Chat Book</strong><small>管理工作台</small></span>
    </RouterLink>

    <button
      ref="menuToggle"
      class="panel-action-button workspace-menu-toggle"
      type="button"
      aria-controls="workspace-navigation"
      :aria-expanded="menuOpen"
      @click="menuOpen = !menuOpen"
    >
      {{ menuOpen ? "关闭菜单" : "菜单" }}
    </button>

    <nav id="workspace-navigation" class="workspace-navigation" :class="{ 'is-open': menuOpen }" aria-label="管理导航">
      <RouterLink class="workspace-link workspace-home" to="/dashboard">工作台</RouterLink>
      <div v-for="group in adminNavigation" :key="group.title" class="workspace-nav-group">
        <p>{{ group.title }}</p>
        <RouterLink v-for="item in group.items" :key="item.href" class="workspace-link" :class="{ 'is-current': currentNav?.href === item.href }" :to="item.href">
          {{ item.label }}
        </RouterLink>
      </div>
    </nav>
  </aside>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, useRoute } from "vue-router";
import { adminNavigation, findCurrentNav } from "@/data/admin-config";

const route = useRoute();
const currentNav = computed(() => findCurrentNav(route.path));
const menuOpen = ref(false);
const menuToggle = ref<HTMLButtonElement | null>(null);

watch(() => route.path, () => {
  menuOpen.value = false;
});

function closeMenuAndRestoreFocus() {
  if (!menuOpen.value) return;
  menuOpen.value = false;
  menuToggle.value?.focus();
}
</script>
