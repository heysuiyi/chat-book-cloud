import { defineStore } from "pinia";
import { readAccessToken, revokeAndClearSession, saveAdminSession, sessionRevision } from "@/services/auth";
import { BrowserApiError, getCurrentAdminUser, loginAdmin } from "@/services/admin-api";
import type { CurrentAdminUser } from "@/types/admin";

export const useAuthStore = defineStore("auth", {
  state: () => ({
    token: "",
    session: -1,
    user: null as CurrentAdminUser | null,
    initialized: false,
    loading: false,
  }),
  getters: {
    isAuthenticated: (state) => Boolean(state.token),
    isAdmin: (state) => state.user?.role === "admin",
  },
  actions: {
    hydrateToken() {
      const session = sessionRevision();
      if (this.session !== session) {
        this.user = null;
        this.loading = false;
        this.session = session;
      }
      this.token = readAccessToken() ?? "";
      this.initialized = !this.token || !!this.user;
    },
    async ensureSession(force = false) {
      this.hydrateToken();
      if (!this.token || (!force && this.user)) return this.user;

      const session = this.session;
      this.loading = true;
      try {
        const user = await getCurrentAdminUser({ redirectOnUnauthorized: false });
        if (sessionRevision() !== session) throw new BrowserApiError("登录会话已切换。", 401);
        if (user.role !== "admin") {
          throw new BrowserApiError("当前账号不是管理员，无法访问后台。", 403, 403);
        }
        this.user = user;
        return user;
      } catch (error) {
        if (sessionRevision() === session) await this.logout();
        throw error;
      } finally {
        this.hydrateToken();
        if (this.session === session) this.loading = false;
      }
    },
    async login(username: string, password: string) {
      const session = sessionRevision();
      const credentials = await loginAdmin(username, password);
      if (sessionRevision() !== session) throw new BrowserApiError("登录会话已切换。", 401);
      saveAdminSession(credentials);
      return this.ensureSession();
    },
    logout() {
      const pending = revokeAndClearSession();
      this.hydrateToken();
      return pending;
    },
  },
});
