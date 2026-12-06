<template>
  <section class="page-shell">
    <WorkspaceFilters aria-label="操作记录查询">
      <div class="panel-header">
        <div>
          <h2>筛选记录</h2>
        </div>
      </div>
      <form class="workspace-filter-form" role="search" aria-label="筛选操作记录" @submit.prevent="applyFilters">
        <div class="toolbar-grid">
          <label class="field">
            <span>动作</span>
            <select v-model="filter.action">
              <option :value="null">全部动作</option>
              <option value="USER_ROLE_CHANGE">角色调整</option>
              <option value="USER_DISABLE">禁用账号</option>
              <option value="USER_ENABLE">恢复账号</option>
            </select>
          </label>
          <label class="field">
            <span>对象类型</span>
            <select v-model="filter.targetType">
              <option :value="null">全部对象</option>
              <option value="USER">用户</option>
              <option value="ARTICLE">文章</option>
              <option value="REVIEW">评论</option>
              <option value="TAG">标签</option>
            </select>
          </label>
          <label class="field">
            <span>对象 ID</span>
            <input v-model="filter.targetIdInput" placeholder="输入对象 ID" type="number" />
          </label>
          <label class="field">
            <span>操作人 ID</span>
            <input v-model="filter.operatorIdInput" placeholder="输入操作人 ID" type="number" />
          </label>
          <label class="field">
            <span>开始时间</span>
            <input v-model="filter.startTime" type="datetime-local" />
          </label>
          <label class="field">
            <span>结束时间</span>
            <input v-model="filter.endTime" type="datetime-local" />
          </label>
        </div>
        <div class="inline-actions">
          <button class="panel-action-button primary" type="submit">搜索</button>
          <button class="panel-action-button" type="button" @click="resetFilters">重置</button>
        </div>
      </form>
    </WorkspaceFilters>

    <template v-if="logPage">
      <section class="panel">
        <div class="panel-header">
          <div>
            <h2>操作记录 <span class="meta-line">· {{ logPage.total }} 条</span></h2>
          </div>
        </div>

        <p v-if="errorMessage" class="form-message error">{{ errorMessage }}</p>

        <RequestStatePanel
          v-if="logPage.list.length === 0"
          title="当前没有符合条件的审计记录"
          description="尝试调整筛选条件后重新搜索。"
        />

        <AdminTableRegion v-else label="操作记录列表">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">时间</th>
                <th scope="col">操作人</th>
                <th scope="col">动作</th>
                <th scope="col">对象</th>
                <th scope="col">详情</th>
                <th scope="col">IP</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="log in logPage.list" :key="log.id">
                <td class="mono">{{ log.createTime }}</td>
                <td>
                  <div class="user-cell">
                    <strong>{{ log.operatorName || "未知操作人" }}</strong>
                    <span class="mono">UID {{ log.operatorId ?? "--" }}</span>
                  </div>
                </td>
                <td>
                  <span class="pill pill-neutral">{{ auditActionLabels[log.action] || log.action }}</span>
                </td>
                <td>
                  <div class="title-cell">
                    <strong>{{ targetTypeMap[log.targetType] || log.targetType }}</strong>
                    <span class="mono">ID {{ log.targetId ?? "--" }}</span>
                  </div>
                </td>
                <td class="mono">{{ log.detail || "-" }}</td>
                <td class="mono">{{ log.ip || "-" }}</td>
              </tr>
            </tbody>
          </table>
        </AdminTableRegion>

        <PaginationControls
          label="操作日志分页"
          :page="logPage.pageNo"
          :total="logPage.total"
          :total-pages="logPage.totalPages"
          @change="handlePageChange"
        />
      </section>
    </template>

    <RequestStatePanel
      v-else-if="errorMessage"
      title="审计日志页暂时不可用"
      :description="errorMessage"
      state="error"
      @retry="loadLogs"
    />
    <RequestStatePanel v-else state="loading" title="正在读取审计日志…" />
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { auditActionLabels } from "@/data/admin-config";
import { BrowserApiError, getAdminOperationLogsPage } from "@/services/admin-api";
import type { AdminOperationLog, PaginatedResult } from "@/types/admin";

const targetTypeMap: Record<string, string> = {
  USER: "用户",
  ARTICLE: "文章",
  REVIEW: "评论",
  TAG: "标签",
};

type AuditActionFilter = "USER_ROLE_CHANGE" | "USER_DISABLE" | "USER_ENABLE" | null;
type AuditTargetTypeFilter = "USER" | "ARTICLE" | "REVIEW" | "TAG" | null;

const route = useRoute();
const router = useRouter();

const logPage = ref<PaginatedResult<AdminOperationLog> | null>(null);
const errorMessage = ref("");
const filter = ref({
  action: null as AuditActionFilter,
  targetType: null as AuditTargetTypeFilter,
  targetIdInput: "",
  operatorIdInput: "",
  startTime: "",
  endTime: "",
});

function parsePositiveInt(value: unknown, fallback: number) {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
}

function parseAction(value: unknown): AuditActionFilter {
  return value === "USER_ROLE_CHANGE" || value === "USER_DISABLE" || value === "USER_ENABLE" ? value : null;
}

function parseTargetType(value: unknown): AuditTargetTypeFilter {
  return value === "USER" || value === "ARTICLE" || value === "REVIEW" || value === "TAG" ? value : null;
}

function normalizeDateTime(value: unknown) {
  return typeof value === "string" ? value : "";
}

function toApiDateTime(value: string) {
  if (!value) return undefined;
  return value.length === 16 ? `${value.replace("T", " ")}:00` : value.replace("T", " ");
}

function syncFilterFromRoute() {
  filter.value = {
    action: parseAction(route.query.action),
    targetType: parseTargetType(route.query.targetType),
    targetIdInput: typeof route.query.targetId === "string" ? route.query.targetId : "",
    operatorIdInput: typeof route.query.operatorId === "string" ? route.query.operatorId : "",
    startTime: normalizeDateTime(route.query.startTime),
    endTime: normalizeDateTime(route.query.endTime),
  };
}

const page = computed(() => parsePositiveInt(route.query.page, 1));

function buildQuery(nextPage = page.value) {
  return {
    ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    ...(filter.value.action ? { action: filter.value.action } : {}),
    ...(filter.value.targetType ? { targetType: filter.value.targetType } : {}),
    ...(filter.value.targetIdInput ? { targetId: filter.value.targetIdInput } : {}),
    ...(filter.value.operatorIdInput ? { operatorId: filter.value.operatorIdInput } : {}),
    ...(filter.value.startTime ? { startTime: filter.value.startTime } : {}),
    ...(filter.value.endTime ? { endTime: filter.value.endTime } : {}),
  };
}

let requestId = 0;
onBeforeUnmount(() => { requestId++; });

async function loadLogs() {
  const request = ++requestId;
  const requestedPage = page.value;
  try {
    errorMessage.value = "";
    const result = await getAdminOperationLogsPage({
      page: requestedPage,
      size: 20,
      action: filter.value.action,
      targetType: filter.value.targetType,
      targetId: filter.value.targetIdInput ? Number(filter.value.targetIdInput) : undefined,
      operatorId: filter.value.operatorIdInput ? Number(filter.value.operatorIdInput) : undefined,
      startTime: toApiDateTime(filter.value.startTime),
      endTime: toApiDateTime(filter.value.endTime),
    });

    if (request !== requestId) return;
    logPage.value = result;
    if (result.list.length === 0 && result.total > 0 && requestedPage > 1) {
      void router.replace({
        path: "/users/audit",
        query: { ...route.query, page: requestedPage === 2 ? undefined : String(requestedPage - 1) },
      });
    }
  } catch (error) {
    if (request !== requestId) return;
    errorMessage.value =
      error instanceof BrowserApiError
        ? error.message
        : "审计日志读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  const location = { path: "/users/audit", query: buildQuery(1) };
  if (router.resolve(location).fullPath === route.fullPath) void loadLogs();
  else void router.push(location);
}

function resetFilters() {
  filter.value = {
    action: null,
    targetType: null,
    targetIdInput: "",
    operatorIdInput: "",
    startTime: "",
    endTime: "",
  };
  router.push({ path: "/users/audit", query: {} });
}

function handlePageChange(nextPage: number) {
  router.push({ path: "/users/audit", query: buildQuery(nextPage) });
}

watch(
  () => route.fullPath,
  () => {
    syncFilterFromRoute();
    void loadLogs();
  },
  { immediate: true }
);
</script>
