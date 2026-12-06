<template>
  <section class="page-shell">
    <WorkspaceFilters aria-label="账号查询">
      <div class="panel-header">
        <div>
          <h2>筛选账号</h2>
        </div>
        <div class="inline-actions">
          <RouterLink class="panel-action-button" to="/users/audit">账号操作日志</RouterLink>
        </div>
      </div>
      <form class="workspace-filter-form" role="search" aria-label="筛选账号" @submit.prevent="applyFilters">
        <div class="toolbar-grid">
          <label class="field">
            <span>关键词</span>
            <input v-model="filter.keyword" placeholder="搜索用户名或邮箱" />
          </label>
          <label class="field">
            <span>角色</span>
            <select v-model="filter.role">
              <option :value="null">全部角色</option>
              <option value="USER">普通用户</option>
              <option value="ADMIN">管理员</option>
            </select>
          </label>
          <label class="field">
            <span>账号状态</span>
            <select v-model="filter.status">
              <option :value="null">全部状态</option>
              <option :value="0">正常</option>
              <option :value="1">已禁用</option>
            </select>
          </label>
        </div>
        <div class="inline-actions">
          <button class="panel-action-button primary" type="submit">搜索</button>
          <button class="panel-action-button" type="button" @click="resetFilters">重置</button>
        </div>
      </form>
    </WorkspaceFilters>

    <p v-if="message" class="form-message success" role="status">{{ message }}</p>
    <p v-if="actionError && !roleDialog" class="form-message error" role="alert">{{ actionError }}</p>

    <template v-if="userPage">
      <section class="panel">
        <div class="panel-header">
          <div>
            <h2>账号 <span class="meta-line">· {{ userPage.total }} 个</span></h2>
          </div>
        </div>

        <RequestStatePanel
          v-if="userPage.list.length === 0"
          title="当前没有符合条件的用户"
          description="尝试调整筛选条件后重新搜索。"
        />

        <template v-else>
          <AdminTableRegion label="用户列表">
            <table class="data-table">
              <thead>
                <tr>
                  <th scope="col">用户</th>
                  <th scope="col">邮箱</th>
                  <th scope="col">角色</th>
                  <th scope="col">状态</th>
                  <th scope="col">简介</th>
                  <th scope="col">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="user in userPage.list" :key="user.userId">
                  <td>
                    <div class="user-cell">
                      <strong>{{ user.username }}</strong>
                      <span class="mono">UID {{ user.userId }}</span>
                    </div>
                  </td>
                  <td>{{ user.email }}</td>
                  <td>
                    <span :class="`pill pill-${getRoleTone(user.role)}`">
                      {{ user.permissions.owner ? "站点所有者" : getRoleLabel(user.role) }}
                    </span>
                  </td>
                  <td>
                    <span :class="`pill ${user.status === 1 ? 'pill-danger' : 'pill-safe'}`">
                      {{ user.status === 1 ? "已禁用" : "正常" }}
                    </span>
                  </td>
                  <td>{{ user.profile || "暂无简介" }}</td>
                  <td>
                    <div class="inline-actions">
                      <button
                        v-if="user.permissions.canChangeStatus && user.status !== 1"
                        class="table-action-button danger"
                        :disabled="submitting"
                        type="button"
                        @click="handleDisable(user)"
                      >禁用</button>
                      <button
                        v-if="user.permissions.canChangeStatus && user.status === 1"
                        class="table-action-button primary"
                        :disabled="submitting"
                        type="button"
                        @click="handleEnable(user)"
                      >恢复</button>
                      <button
                        v-if="user.permissions.canChangeRole"
                        class="table-action-button"
                        :disabled="submitting"
                        type="button"
                        @click="openRoleDialog(user)"
                      >{{ user.role === "admin" ? "降为用户" : "升为管理员" }}</button>
                      <RouterLink
                        class="table-action-button"
                        :to="{ path: '/users/audit', query: { targetType: 'USER', targetId: user.userId } }"
                      >操作记录</RouterLink>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </AdminTableRegion>

          <PaginationControls
            label="用户列表分页"
            :page="userPage.pageNo"
            :total="userPage.total"
            :total-pages="userPage.totalPages"
            @change="handlePageChange"
          />
        </template>
      </section>
    </template>

    <RequestStatePanel
      v-else-if="loadError"
      title="用户管理页暂时不可用"
      :description="loadError"
      state="error"
      @retry="loadUsers"
    />
    <RequestStatePanel v-else state="loading" title="正在读取账号…" />

    <AdminFormDialog v-if="roleDialog" title="调整用户角色" :busy="submitting" @close="closeRoleDialog">
      <template #header-actions>
        <span class="pill pill-neutral">UID {{ roleDialog.user.userId }}</span>
      </template>
      <div class="dialog-form">
        <p>
          将 <strong>{{ roleDialog.user.username }}</strong> 的角色从
          <strong>{{ getRoleLabel(roleDialog.user.role) }}</strong> 变更为
          <strong>{{ roleDialog.targetRole === "ADMIN" ? "管理员" : "普通用户" }}</strong>。
        </p>
        <p v-if="actionError" class="form-message error" role="alert">{{ actionError }}</p>
        <div class="dialog-actions">
          <button class="panel-action-button" :disabled="submitting" type="button" @click="closeRoleDialog">取消</button>
          <button
            class="panel-action-button primary"
            :disabled="submitting"
            type="button"
            @click="handleRoleSubmit"
          >
            {{ submitting ? "提交中..." : "确认调整" }}
          </button>
        </div>
      </div>
    </AdminFormDialog>
  </section>
</template>

<script setup lang="ts">
import { onScopeDispose, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter, type LocationQuery } from "vue-router";
import AdminFormDialog from "@/components/shared/AdminFormDialog.vue";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import { confirmAction } from "@/composables/useConfirmDialog";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { getRoleLabel, getRoleTone } from "@/data/admin-config";
import { BrowserApiError, disableUser, enableUser, getUsersPage, updateUserRole } from "@/services/admin-api";
import type { AdminUser, PaginatedResult } from "@/types/admin";

type UserRoleFilter = "USER" | "ADMIN" | null;
type UserStatusFilter = 0 | 1 | null;

type RoleDialogState = {
  user: AdminUser;
  targetRole: "USER" | "ADMIN";
} | null;

const route = useRoute();
const router = useRouter();

const userPage = ref<PaginatedResult<AdminUser> | null>(null);
const submitting = ref(false);
const message = ref("");
const loadError = ref("");
const actionError = ref("");
const roleDialog = ref<RoleDialogState>(null);
const filter = ref(filtersFromQuery(route.query));

function parsePage(value: unknown) {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return 1;
  const parsed = Number(value);
  return parsed > 0 && parsed <= 2_147_483_647 ? parsed : 1;
}

function parseRole(value: unknown): UserRoleFilter {
  return value === "USER" || value === "ADMIN" ? value : null;
}

function parseStatus(value: unknown): UserStatusFilter {
  if (value === "0") return 0;
  return value === "1" ? 1 : null;
}

function filtersFromQuery(query: LocationQuery) {
  return {
    keyword: typeof query.keyword === "string" ? query.keyword.trim() : "",
    role: parseRole(query.role),
    status: parseStatus(query.status),
  };
}

function pageLocation(page: number) {
  return {
    path: "/users",
    query: { ...route.query, page: page > 1 ? String(page) : undefined },
  };
}

let activeRead: AbortController | undefined;
let disposed = false;
onScopeDispose(() => {
  disposed = true;
  activeRead?.abort();
});

async function loadUsers() {
  activeRead?.abort();
  const controller = new AbortController();
  activeRead = controller;
  const { signal } = controller;
  const requestedPage = parsePage(route.query.page);
  const filters = filtersFromQuery(route.query);
  userPage.value = null;
  loadError.value = "";

  try {
    const result = await getUsersPage({ ...filters, page: requestedPage }, signal);

    if (signal.aborted) return;
    if (requestedPage > result.totalPages) {
      await router.replace(pageLocation(result.totalPages));
      return;
    }
    userPage.value = result;
  } catch (error) {
    if (signal.aborted) return;
    loadError.value =
      error instanceof BrowserApiError
        ? error.message
        : "用户列表读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  const { keyword, role, status } = filter.value;
  const location = {
    path: "/users",
    query: {
      keyword: keyword.trim() || undefined,
      role: role ?? undefined,
      status: status == null ? undefined : String(status),
    },
  };
  if (router.resolve(location).fullPath === route.fullPath) void loadUsers();
  else void router.push(location);
}

function resetFilters() {
  filter.value = filtersFromQuery({});
  applyFilters();
}

function handlePageChange(nextPage: number) {
  void router.push(pageLocation(nextPage));
}

async function runUserAction(action: () => Promise<void>, successMessage: string) {
  if (submitting.value || disposed || route.path !== "/users") return;
  submitting.value = true;
  message.value = "";
  actionError.value = "";
  try {
    await action();
    if (disposed || route.path !== "/users") return;
    roleDialog.value = null;
    message.value = successMessage;
    await loadUsers();
  } catch (error) {
    if (!disposed) actionError.value = error instanceof BrowserApiError ? error.message : "操作失败，请稍后重试。";
  } finally {
    submitting.value = false;
  }
}

async function handleDisable(user: AdminUser) {
  const confirmed = await confirmAction({
    title: `禁用用户 ${user.username}`,
    description: `账号 UID ${user.userId} 将无法登录。`,
    note: "请确认该账号已经完成人工核查，避免误伤正常用户。",
    confirmText: "确认禁用",
    badge: "Account Governance",
    tone: "danger",
  });

  if (!confirmed) return;
  await runUserAction(() => disableUser(user.userId), `用户 ${user.username}（UID ${user.userId}）禁用成功。`);
}

async function handleEnable(user: AdminUser) {
  const confirmed = await confirmAction({
    title: `恢复用户 ${user.username}`,
    description: `账号 UID ${user.userId} 会重新获得正常登录与访问权限。`,
    confirmText: "确认恢复",
    badge: "Account Governance",
  });

  if (!confirmed) return;
  await runUserAction(() => enableUser(user.userId), `用户 ${user.username}（UID ${user.userId}）恢复成功。`);
}

function openRoleDialog(user: AdminUser) {
  actionError.value = "";
  roleDialog.value = {
    user,
    targetRole: user.role === "admin" ? "USER" : "ADMIN",
  };
}

function closeRoleDialog() {
  roleDialog.value = null;
  actionError.value = "";
}

async function handleRoleSubmit() {
  if (!roleDialog.value) return;

  const { user, targetRole } = roleDialog.value;

  await runUserAction(
    () => updateUserRole(user.userId, targetRole),
    `用户 ${user.username} 的角色已变更为 ${targetRole === "ADMIN" ? "管理员" : "普通用户"}。`,
  );
}

watch(
  () => route.query,
  () => {
    if (route.path !== "/users") return;
    closeRoleDialog();
    filter.value = filtersFromQuery(route.query);
    void loadUsers();
  },
  { immediate: true }
);
</script>
