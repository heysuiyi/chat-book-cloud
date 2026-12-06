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
              <option value="">全部动作</option>
              <option v-for="(label, action) in auditActionLabels" :key="action" :value="action">{{ label }}</option>
            </select>
          </label>
          <label class="field">
            <span>账号 ID</span>
            <input v-model.trim="filter.targetId" inputmode="numeric" />
          </label>
          <label class="field">
            <span>操作人 ID</span>
            <input v-model.trim="filter.operatorId" inputmode="numeric" />
          </label>
          <label class="field">
            <span>开始时间</span>
            <input v-model="filter.startTime" type="datetime-local" step="any" />
          </label>
          <label class="field">
            <span>结束时间</span>
            <input v-model="filter.endTime" type="datetime-local" step="any" />
          </label>
        </div>
        <div class="inline-actions">
          <button class="panel-action-button primary" type="submit">搜索</button>
          <button class="panel-action-button" type="button" @click="resetFilters">重置</button>
        </div>
      </form>
      <p v-if="filterError" class="form-message error" role="alert">{{ filterError }}</p>
    </WorkspaceFilters>

    <template v-if="logPage">
      <section class="panel">
        <div class="panel-header">
          <div>
            <h2>操作记录 <span class="meta-line">· {{ logPage.total }} 条</span></h2>
          </div>
        </div>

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
                <th scope="col">账号</th>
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
                  <span class="mono">UID {{ log.targetId ?? "--" }}</span>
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
    <RequestStatePanel v-else-if="!routeFilterError" state="loading" title="正在读取审计日志…" />
  </section>
</template>

<script setup lang="ts">
import { onScopeDispose, ref, watch } from "vue";
import { useRoute, useRouter, type LocationQuery } from "vue-router";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { auditActionLabels } from "@/data/admin-config";
import { BrowserApiError, getAdminOperationLogsPage } from "@/services/admin-api";
import type { AdminOperationLog, PaginatedResult } from "@/types/admin";

const route = useRoute();
const router = useRouter();

const logPage = ref<PaginatedResult<AdminOperationLog> | null>(null);
const errorMessage = ref("");
const filterError = ref("");
const routeFilterError = ref(false);
const filter = ref(filtersFromQuery(route.query));
type AuditFilters = ReturnType<typeof filtersFromQuery>;

function parsePositiveInt(value: unknown) {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return undefined;
  const parsed = Number(value);
  return parsed > 0 && parsed <= 2_147_483_647 ? parsed : undefined;
}

function filtersFromQuery(query: LocationQuery) {
  const text = (value: unknown) => typeof value === "string" ? value : "";
  return {
    action: text(query.action),
    targetId: text(query.targetId),
    operatorId: text(query.operatorId),
    startTime: text(query.startTime),
    endTime: text(query.endTime),
  };
}

function validDateTime(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(value)) return false;
  const date = new Date(value + "Z");
  return !Number.isNaN(date.getTime()) && date.toISOString().startsWith(value);
}

function toApiDateTime(value: string, endOfMinute = false) {
  if (!value) return "";
  const time = value.replace("T", " ");
  return value.length === 16 ? time + (endOfMinute ? ":59" : ":00") : time;
}

function validateFilters({ action, targetId, operatorId, startTime, endTime }: AuditFilters) {
  if (action && !Object.prototype.hasOwnProperty.call(auditActionLabels, action)) return "请选择可查询的账号操作。";
  if (targetId && !parsePositiveInt(targetId)) return "请输入有效的账号 ID。";
  if (operatorId && !parsePositiveInt(operatorId)) return "请输入有效的操作人 ID。";
  if ((startTime && !validDateTime(startTime)) || (endTime && !validDateTime(endTime))) {
    return "请输入有效的开始时间和结束时间。";
  }
  if (startTime && endTime && toApiDateTime(startTime) > toApiDateTime(endTime, true)) {
    return "结束时间应晚于或等于开始时间。";
  }
  return "";
}

function pageLocation(page: number) {
  return {
    path: "/users/audit",
    query: { ...route.query, page: page > 1 ? String(page) : undefined },
  };
}

let activeRead: AbortController | undefined;
onScopeDispose(() => activeRead?.abort());

function validateQuery(query: LocationQuery, filters: AuditFilters) {
  if (query.targetType && query.targetType !== "USER") {
    return "此页面查询账号操作记录。请重新选择筛选条件。";
  }
  if (Object.keys(filters).some((key) => Array.isArray(query[key]))) {
    return "筛选地址包含重复条件，请重新搜索。";
  }
  return validateFilters(filters);
}

async function loadLogs() {
  activeRead?.abort();
  const controller = new AbortController();
  activeRead = controller;
  const { signal } = controller;
  const query = route.query;
  const filters = filtersFromQuery(query);
  const requestedPage = parsePositiveInt(query.page) ?? 1;
  logPage.value = null;
  errorMessage.value = "";
  filterError.value = validateQuery(query, filters);
  routeFilterError.value = Boolean(filterError.value);
  if (routeFilterError.value) return;

  try {
    const result = await getAdminOperationLogsPage({
      page: requestedPage,
      size: 20,
      action: filters.action,
      targetType: "USER",
      targetId: parsePositiveInt(filters.targetId),
      operatorId: parsePositiveInt(filters.operatorId),
      startTime: toApiDateTime(filters.startTime),
      endTime: toApiDateTime(filters.endTime, true),
    }, signal);

    if (signal.aborted) return;
    if (requestedPage > result.totalPages) {
      await router.replace(pageLocation(result.totalPages));
      return;
    }
    logPage.value = result;
  } catch (error) {
    if (signal.aborted) return;
    errorMessage.value =
      error instanceof BrowserApiError
        ? error.message
        : "审计日志读取失败，请确认网关地址和管理员接口是否可访问。";
  }
}

function applyFilters() {
  filterError.value = validateFilters(filter.value);
  if (filterError.value) return;
  const { action, targetId, operatorId, startTime, endTime } = filter.value;
  const location = {
    path: "/users/audit",
    query: {
      action: action || undefined,
      targetId: targetId || undefined,
      operatorId: operatorId || undefined,
      startTime: startTime || undefined,
      endTime: endTime || undefined,
    },
  };
  if (router.resolve(location).fullPath === route.fullPath) void loadLogs();
  else void router.push(location);
}

function resetFilters() {
  filter.value = filtersFromQuery({});
  applyFilters();
}

function handlePageChange(nextPage: number) {
  void router.push(pageLocation(nextPage));
}

watch(
  () => route.query,
  () => {
    if (route.path !== "/users/audit") return;
    filter.value = filtersFromQuery(route.query);
    if (route.query.targetType && route.query.targetType !== "USER") filter.value.targetId = "";
    void loadLogs();
  },
  { immediate: true }
);
</script>
