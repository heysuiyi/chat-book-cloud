import { createRouter, createWebHistory } from "vue-router";
import { useAuthStore } from "@/stores/auth";
import { resolveAdminReturn } from "./login-return";
import { BrowserApiError } from "@/services/admin-api";
import AdminLayout from "@/layouts/AdminLayout.vue";
import LoginView from "@/views/LoginView.vue";

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: "/",
      redirect: "/dashboard",
    },
    {
      path: "/login",
      component: LoginView,
      meta: { public: true },
    },
    {
      path: "/forbidden",
      component: () => import("@/views/ForbiddenView.vue"),
      meta: { public: true },
    },
    {
      path: "/",
      component: AdminLayout,
      meta: { requiresAuth: true },
      children: [
        { path: "dashboard", component: () => import("@/views/DashboardView.vue") },
        { path: "dashboard/traffic", redirect: { path: "/dashboard", hash: "#dashboard-traffic" } },
        { path: "dashboard/resources", redirect: { path: "/dashboard", hash: "#dashboard-resource-details" } },
        { path: "dashboard/model-channels", redirect: "/agent-models" },
        { path: "users", component: () => import("@/views/UsersView.vue") },
        { path: "audit", component: () => import("@/views/UserAuditView.vue") },
        { path: "users/audit", redirect: "/audit" },
        { path: "articles/review", component: () => import("@/views/ArticleReviewView.vue") },
        { path: "articles/content", component: () => import("@/views/ContentView.vue") },
        { path: "tags", component: () => import("@/views/TagsView.vue") },
        { path: "tags/author", component: () => import("@/views/TagsView.vue") },
        { path: "interactions", component: () => import("@/views/InteractionsView.vue") },
        { path: "system", component: () => import("@/views/SystemView.vue") },
        { path: "agent-models", component: () => import("@/views/model-directory/ModelDirectoryPanel.vue") },
        { path: "model-usage", component: () => import("@/views/ModelUsageView.vue") },
        { path: "theme", component: () => import("@/views/ThemeView.vue") },
      ],
    },
  ],
});

router.beforeEach(async (to) => {
  const authStore = useAuthStore();
  authStore.hydrateToken();

  if (to.meta.public) {
    if (to.path === "/login" && authStore.token) {
      try {
        await authStore.ensureSession();
        return resolveAdminReturn(router, to.query.next);
      } catch {
        return true;
      }
    }

    return true;
  }

  if (!authStore.token) {
    return {
      path: "/login",
      query: {
        next: to.fullPath,
      },
    };
  }

  try {
    await authStore.ensureSession();
    return true;
  } catch (error) {
    if (error instanceof BrowserApiError && error.status === 403) {
      return { path: "/forbidden" };
    }

    return {
      path: "/login",
      query: {
        next: to.fullPath,
        reason: "session-expired",
      },
    };
  }
});

export default router;
