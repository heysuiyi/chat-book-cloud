<template>
  <div class="admin-workspace">
    <a class="workspace-skip" href="#workspace-main">跳到主要内容</a>
    <aside class="workspace-sidebar">
      <RouterLink class="workspace-brand" to="/dashboard">
        <span class="workspace-mark" aria-hidden="true">C</span>
        <span><strong>Chat Book</strong><small>管理工作台</small></span>
      </RouterLink>

      <button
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
          <RouterLink v-for="item in group.items" :key="item.href" class="workspace-link" :to="item.href">
            {{ item.label }}
          </RouterLink>
        </div>
      </nav>
    </aside>

    <div class="workspace-frame">
      <header class="workspace-header">
        <p class="workspace-location">
          <RouterLink v-if="currentNav" to="/dashboard">工作台</RouterLink>
          <span v-if="currentNav" aria-hidden="true">/</span>
          <span aria-current="page">{{ currentNav?.label ?? "工作台" }}</span>
        </p>
        <div class="workspace-account">
          <span class="workspace-avatar" aria-hidden="true">{{ username.slice(0, 1).toUpperCase() }}</span>
          <span class="workspace-username">{{ username }}</span>
          <button class="header-action-button" type="button" @click="handleLogout">退出</button>
        </div>
      </header>

      <main id="workspace-main" class="workspace-main" tabindex="-1">
        <RouterView />
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, RouterView, useRoute, useRouter } from "vue-router";
import { adminNavigation, findCurrentNav } from "@/data/admin-config";
import { useAuthStore } from "@/stores/auth";

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const menuOpen = ref(false);
const currentNav = computed(() => findCurrentNav(route.path));
const username = computed(() => authStore.user?.username || "管理员");

watch(() => route.path, () => { menuOpen.value = false; });

async function handleLogout() {
  await authStore.logout();
  await router.replace("/login");
}
</script>
