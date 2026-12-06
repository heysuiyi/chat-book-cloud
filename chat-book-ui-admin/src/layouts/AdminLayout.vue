<template>
  <div class="admin-workspace">
    <a class="workspace-skip" href="#workspace-main" @click.prevent="mainContent?.focus()">跳到主要内容</a>
    <AdminSidebar />

    <div class="workspace-frame">
      <header class="workspace-header">
        <div class="workspace-location">
          <RouterLink v-if="currentNav" to="/dashboard">工作台</RouterLink>
          <span v-if="currentNav" aria-hidden="true">/</span>
          <h1 id="workspace-page-title" aria-current="page">{{ currentNav?.label ?? "工作台" }}</h1>
        </div>
        <div class="workspace-account">
          <div id="workspace-actions"></div>
          <span class="workspace-avatar" aria-hidden="true">{{ username.slice(0, 1).toUpperCase() }}</span>
          <span class="workspace-username">{{ username }}</span>
          <button class="header-action-button" type="button" @click="handleLogout">退出</button>
        </div>
      </header>

      <div id="workspace-fixed-content" class="workspace-fixed-content"></div>

      <main
        id="workspace-main"
        ref="mainContent"
        class="workspace-main"
        aria-labelledby="workspace-page-title"
        tabindex="0"
      >
        <RouterView />
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink, RouterView, useRoute, useRouter } from "vue-router";
import { findCurrentNav } from "@/data/admin-config";
import { useAuthStore } from "@/stores/auth";
import AdminSidebar from "./AdminSidebar.vue";

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const mainContent = ref<HTMLElement | null>(null);
const currentNav = computed(() => findCurrentNav(route.path));
const username = computed(() => authStore.user?.username || "管理员");

watch(
  [mainContent, () => route.path, () => route.hash],
  ([main, , hash]) => {
    if (!main) return;
    const section = hash && main.ownerDocument.getElementById(hash.slice(1));
    if (section && main.contains(section)) {
      section.scrollIntoView({ block: "start" });
    } else {
      main.scrollTop = 0;
    }
  },
  { flush: "post" },
);

async function handleLogout() {
  await authStore.logout();
  await router.replace("/login");
}
</script>
