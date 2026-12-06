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
            <span>对象类型</span>
            <select v-model="filter.targetType">
              <option value="">全部对象</option>
              <option v-for="(label, type) in auditTargetLabels" :key="type" :value="type">{{ label }}</option>
            </select>
          </label>
          <label class="field">
            <span>对象标识</span>
            <input v-model.trim="filter.target" maxlength="128" placeholder="编号或配置标识" />
          </label>
          <label class="field">
            <span>操作人</span>
            <input v-model.trim="filter.operator" maxlength="64" placeholder="账号 ID 或用户名" />
          </label>
          <label class="field">
            <span>结果</span>
            <select v-model="filter.result">
              <option value="">全部结果</option>
              <option v-for="(label, value) in auditResultLabels" :key="value" :value="value">{{ label }}</option>
            </select>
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
          :title="hasAppliedFilters ? '当前没有符合条件的审计记录' : '暂无后台审计记录'"
          :description="hasAppliedFilters
            ? '可清除筛选，查看已有的账号操作记录。'
            : '账号权限、文章审核、评论治理、标签和模型配置的后台操作会在这里留痕。'"
        >
          <button v-if="hasAppliedFilters" class="panel-action-button" type="button" @click="resetFilters">
            清除筛选
          </button>
        </RequestStatePanel>

        <AdminTableRegion v-else label="操作记录列表">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">时间</th>
                <th scope="col">操作人</th>
                <th scope="col">动作</th>
                <th scope="col">对象</th>
                <th scope="col">结果</th>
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
                  <div class="user-cell">
                    <strong>{{ auditTargetLabels[log.targetType] || log.targetType }}</strong>
                    <span class="mono">{{ [log.targetId, log.targetKey].filter((value) => value != null).join(" · ") || "—" }}</span>
                  </div>
                </td>
                <td>
                  <span class="pill" :class="log.result === 'SUCCESS' ? 'pill-safe' : 'pill-neutral'">
                    {{ auditResultLabels[log.result] || log.result }}
                  </span>
                  <small v-if="log.resultCode != null && log.result !== 'SUCCESS'" class="meta-line"> {{ log.resultCode }}</small>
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
import { computed, onScopeDispose, ref, watch } from "vue";
import { useRoute, useRouter, type LocationQuery } from "vue-router";
import AdminTableRegion from "@/components/shared/AdminTableRegion.vue";
import PaginationControls from "@/components/shared/PaginationControls.vue";
import WorkspaceFilters from "@/components/shared/WorkspaceFilters.vue";
import RequestStatePanel from "@/components/shared/RequestStatePanel.vue";
import { auditActionLabels, auditResultLabels, auditTargetLabels } from "@/data/admin-config";
import { BrowserApiError, getAdminOperationLogsPage } from "@/services/admin-api";
import type { AdminOperationLog, PaginatedResult } from "@/types/admin";

const route = useRoute();
const router = useRouter();

const logPage = ref<PaginatedResult<AdminOperationLog> | null>(null);
const errorMessage = ref("");
const filterError = ref("");
const routeFilterError = ref(false);
const filter = ref(filtersFromQuery(route.query));
const hasAppliedFilters = computed(() => Object.values(filtersFromQuery(route.query)).some(Boolean));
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
    targetType: text(query.targetType),
    target: text(query.targetId) || text(query.targetKey),
    operator: text(query.operatorId) || text(query.operatorName),
    result: text(query.result),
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

function validateFilters({ action, targetType, target, operator, result, startTime, endTime }: AuditFilters) {
  if (action && !Object.keys(auditActionLabels).includes(action)) return "请选择可查询的操作。";
  if (targetType && !Object.keys(auditTargetLabels).includes(targetType)) return "请选择可查询的对象类型。";
  if (result && !Object.keys(auditResultLabels).includes(result)) return "请选择可查询的结果。";
  if (target.length > 128 || operator.length > 64) return "对象标识或操作人名称过长。";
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
    path: "/audit",
    query: { ...route.query, page: page > 1 ? String(page) : undefined },
  };
}

let activeRead: AbortController | undefined;
onScopeDispose(() => activeRead?.abort());

function validateQuery(query: LocationQuery, filters: AuditFilters) {
  const keys = ["action", "targetType", "targetId", "targetKey", "operatorId", "operatorName", "result", "startTime", "endTime"];
  if (keys.some((key) => Array.isArray(query[key]))) {
    return "筛选地址包含重复条件，请重新搜索。";
  }
  if ((query.targetId && !parsePositiveInt(query.targetId)) || (query.operatorId && !parsePositiveInt(query.operatorId))) {
    return "请输入有效的账号或对象编号。";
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
      targetType: filters.targetType,
      targetId: parsePositiveInt(query.targetId),
      targetKey: typeof query.targetKey === "string" ? query.targetKey : undefined,
      operatorId: parsePositiveInt(query.operatorId),
      operatorName: typeof query.operatorName === "string" ? query.operatorName : undefined,
      result: filters.result,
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
  const { action, targetType, target, operator, result, startTime, endTime } = filter.value;
  const targetId = parsePositiveInt(target);
  const operatorId = parsePositiveInt(operator);
  const location = {
    path: "/audit",
    query: {
      action: action || undefined,
      targetType: targetType || undefined,
      targetId,
      targetKey: targetId ? undefined : target || undefined,
      operatorId,
      operatorName: operatorId ? undefined : operator || undefined,
      result: result || undefined,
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
    if (route.path !== "/audit") return;
    filter.value = filtersFromQuery(route.query);
    void loadLogs();
  },
  { immediate: true }
);
</script>
