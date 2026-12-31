import {
  clearAdminSession,
  getBrowserApiBaseUrl,
  normalizeLoginVO,
  readAccessToken,
  readRefreshToken,
  saveAdminSession,
  sessionRevision,
} from "@/services/auth";
import type { LoginVO } from "@/services/auth";
import type {
  AdminOperationLog,
  AdminSystemTag,
  AdminSystemTagFormValues,
  AdminTagMapping,
  AdminUser,
  AgentRuntimeSnapshot,
  ArticleReviewResult,
  CommonApiResponse,
  ContentArticle,
  ContentPageParams,
  CurrentAdminUser,
  InteractionReview,
  InteractionReviewPage,
  InteractionReviewStats,
  ModelUsageStats,
  ModelUsageBreakdown,
  SitePageViewStats,
  PaginatedResult,
  ReviewAction,
  ReviewArticle,
  ReviewArticleContent,
} from "@/types/admin";

type BackendUserPage<T> = {
  records?: T[];
  total?: number;
  current?: number;
  size?: number;
  pages?: number;
};

type BackendPageResult<T> = {
  list?: T[];
  total?: number;
};

type BackendReviewArticle = {
  id: number;
  userId: number;
  title: string;
  cover?: string | null;
  abstractText?: string | null;
  userName: string;
  authorAvatar?: string | null;
  category: number;
  contentType?: number | null;
  authorTags?: string[] | null;
  systemTags?: string[] | null;
  praiseCount?: number | null;
  commentCount?: number | null;
  viewCount?: number | null;
  collectCount?: number | null;
  createTime?: string | null;
};

type BackendAdminUser = {
  id: number;
  userId: number;
  username: string;
  email: string;
  photo?: string | null;
  role?: string | null;
  profile?: string | null;
  status?: number | string | null;
  createdAt?: string | null;
  permissions?: Partial<AdminUser["permissions"]>;
};

type BackendAdminOperationLog = {
  id: number;
  operatorId?: number | null;
  operatorName?: string | null;
  action: string;
  targetType: string;
  targetId?: number | null;
  targetKey?: string | null;
  result?: string | null;
  resultCode?: number | null;
  detail?: string | null;
  ip?: string | null;
  createTime?: string | null;
};

type BackendInteractionReviewStats = {
  totalCount?: number | string | null;
  normalCount?: number | string | null;
  hiddenCount?: number | string | null;
  deletedCount?: number | string | null;
  abnormalCount?: number | string | null;
};

function toNumber(value: number | string | null | undefined) {
  if (typeof value === "number") {
    return Number.isFinite(value) ? value : 0;
  }

  if (typeof value === "string" && value.trim()) {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }

  return 0;
}

async function parseResponseBody<T>(response: Response) {
  const text = await response.text();

  if (!text) {
    return null as T | null;
  }

  try {
    return JSON.parse(text) as T;
  } catch {
    return text as T;
  }
}

export class BrowserApiError extends Error {
  status: number;
  code?: number;

  constructor(message: string, status: number, code?: number) {
    super(message);
    this.name = "BrowserApiError";
    this.status = status;
    this.code = code;
  }
}

let refreshing: { session: number; result: Promise<boolean> } | undefined;

async function renew(session: number, refreshToken: string) {
  try {
    const result = await requestBrowser<LoginVO>(
      "/user/account/refresh",
      { method: "POST", body: JSON.stringify({ refreshToken }) },
      { auth: false, redirectOnUnauthorized: false }
    );
    const login = normalizeLoginVO(result);
    if (!login || sessionRevision() !== session || readRefreshToken() !== refreshToken) return false;
    saveAdminSession(login, true);
    return true;
  } catch {
    return false;
  } finally {
    if (refreshing?.session === session) refreshing = undefined;
  }
}

function tryRefreshToken(session: number) {
  const token = readRefreshToken();
  if (!token) return false;
  if (refreshing?.session !== session) refreshing = { session, result: renew(session, token) };
  return refreshing.result;
}

async function requestBrowser<T>(
  path: string,
  init?: RequestInit,
  options?: {
    auth?: boolean;
    redirectOnUnauthorized?: boolean;
    redirectOnForbidden?: boolean;
    refreshOnUnauthorized?: boolean;
    _retryCount?: number;
  }
): Promise<T> {
  const authEnabled = options?.auth ?? true;
  const redirectOnUnauthorized = options?.redirectOnUnauthorized ?? true;
  const refreshOnUnauthorized = options?.refreshOnUnauthorized ?? authEnabled;
  const session = sessionRevision();
  const token = readAccessToken();
  const headers = new Headers(init?.headers);

  if (!headers.has("Content-Type") && init?.body) {
    headers.set("Content-Type", "application/json");
  }

  if (authEnabled && token) {
    headers.set("Authorization", `Bearer ${token}`);
    headers.set("token", token);
  }

  const response = await fetch(`${getBrowserApiBaseUrl()}${path}`, {
    ...init,
    headers,
  });

  const body = await parseResponseBody<CommonApiResponse<T> | { msg?: string }>(response);
  if (authEnabled && sessionRevision() !== session) {
    throw new BrowserApiError("登录会话已切换，请重新操作。", 401);
  }
  const result =
    body && typeof body === "object" && "code" in body
      ? (body as CommonApiResponse<T>)
      : ({ data: body as T, code: response.ok ? 200 : response.status } satisfies CommonApiResponse<T>);

  if (!response.ok || (typeof result.code === "number" && result.code !== 200 && result.code !== 0)) {
    const error = new BrowserApiError(
      result.msg || `请求失败 (${response.status})`,
      response.ok ? result.code ?? response.status : response.status,
      result.code
    );

    if (error.status === 401 && authEnabled) {
      init?.signal?.throwIfAborted();
      if (refreshOnUnauthorized && (options?._retryCount ?? 0) === 0) {
        const currentToken = readAccessToken();
        const refreshed = (currentToken && currentToken !== token) || await tryRefreshToken(session);
        init?.signal?.throwIfAborted();
        if (refreshed && sessionRevision() === session) {
          return requestBrowser(path, init, { ...options, _retryCount: 1 });
        }
      }

      // 已失效的旧请求不能清除后来建立的会话。
      if (sessionRevision() !== session || readAccessToken() !== token) throw error;
      clearAdminSession();
      if (redirectOnUnauthorized && typeof window !== "undefined" && window.location.pathname !== "/login") {
        const { pathname, search, hash } = window.location;
        const query = new URLSearchParams({ next: pathname + search + hash, reason: "session-expired" });
        window.location.replace(`/login?${query}`);
      }
      throw error;
    }

    if (error.status === 403 && (options?.redirectOnForbidden ?? redirectOnUnauthorized)) {
      if (typeof window !== "undefined" && window.location.pathname !== "/forbidden") {
        window.location.href = "/forbidden";
      }
      throw error;
    }

    throw error;
  }

  return result.data as T;
}

function mapAdminUser(user: BackendAdminUser): AdminUser {
  return {
    ...user,
    role: user.role || "user",
    status: toNumber(user.status) === 1 ? 1 : 0,
    createdAt: user.createdAt || undefined,
    permissions: {
      owner: user.permissions?.owner === true,
      canChangeRole: user.permissions?.canChangeRole === true,
      canChangeStatus: user.permissions?.canChangeStatus === true,
    },
  };
}

function mapUserPage(page: BackendUserPage<BackendAdminUser>): PaginatedResult<AdminUser> {
  const pageNo = toNumber(page.current) || 1;
  const pageSize = toNumber(page.size) || 20;
  const total = toNumber(page.total);
  const totalPages = toNumber(page.pages) || Math.max(1, Math.ceil(total / pageSize));

  return {
    list: (page.records ?? []).map(mapAdminUser),
    total,
    pageNo,
    pageSize,
    totalPages,
  };
}

function mapAdminOperationLog(page: BackendUserPage<BackendAdminOperationLog>): PaginatedResult<AdminOperationLog> {
  const pageNo = toNumber(page.current) || 1;
  const pageSize = toNumber(page.size) || 20;
  const total = toNumber(page.total);
  const totalPages = toNumber(page.pages) || Math.max(1, Math.ceil(total / pageSize));

  return {
    list: (page.records ?? []).map((item) => ({
      id: item.id,
      operatorId: item.operatorId ?? null,
      operatorName: item.operatorName ?? null,
      action: item.action,
      targetType: item.targetType,
      targetId: item.targetId ?? null,
      targetKey: item.targetKey ?? null,
      result: item.result || "SUCCESS",
      resultCode: item.resultCode ?? null,
      detail: item.detail ?? null,
      ip: item.ip ?? null,
      createTime: item.createTime || "时间未返回",
    })),
    total,
    pageNo,
    pageSize,
    totalPages,
  };
}

function mapPageResult<T>(
  page: BackendPageResult<T>,
  pageNo: number,
  pageSize: number
): PaginatedResult<T> {
  const total = toNumber(page.total);

  return {
    list: page.list ?? [],
    total,
    pageNo,
    pageSize,
    totalPages: Math.max(1, Math.ceil(total / pageSize) || 1),
  };
}

function mapReviewArticle(article: BackendReviewArticle): ReviewArticle {
  return {
    id: article.id,
    userId: article.userId,
    title: article.title,
    cover: article.cover,
    summary: article.abstractText ?? "",
    userName: article.userName,
    authorAvatar: article.authorAvatar,
    category: article.category,
    contentType: article.contentType ?? null,
    authorTags: article.authorTags ?? [],
    systemTags: article.systemTags ?? [],
    createdAt: article.createTime || "时间未返回",
    praiseCount: toNumber(article.praiseCount),
    commentCount: toNumber(article.commentCount),
    viewCount: toNumber(article.viewCount),
    collectCount: toNumber(article.collectCount),
  };
}

function mapInteractionReviewStats(stats: BackendInteractionReviewStats): InteractionReviewStats {
  return {
    totalCount: toNumber(stats.totalCount),
    normalCount: toNumber(stats.normalCount),
    hiddenCount: toNumber(stats.hiddenCount),
    deletedCount: toNumber(stats.deletedCount),
    abnormalCount: toNumber(stats.abnormalCount),
  };
}

export function requestModelDirectory<T>(path = "", method = "GET", payload?: object) {
  return requestBrowser<T>(`/agent/admin/model-config/directory${path}`, {
    method,
    body: payload === undefined ? undefined : JSON.stringify(payload),
  });
}

export function getAgentRuntime(signal: AbortSignal) {
  return requestBrowser<AgentRuntimeSnapshot>("/agent/admin/operations/runtime", { signal });
}

export function getModelUsage(days: 7 | 30, signal: AbortSignal) {
  return requestBrowser<ModelUsageStats>(`/agent/admin/operations/model-usage?days=${days}`, { signal });
}

export function getModelUsageBreakdown(days: 1 | 7 | 30, signal: AbortSignal) {
  return requestBrowser<ModelUsageBreakdown>(
    `/agent/admin/operations/model-usage/breakdown?days=${days}&hourly=${days === 1}`,
    { signal }
  );
}

export function loginAdmin(username: string, password: string) {
  return requestBrowser<LoginVO>(
    "/user/account/login/password",
    {
      method: "POST",
      body: JSON.stringify({
        username,
        password,
      }),
    },
    { auth: false, redirectOnUnauthorized: false }
  ).then((result) => {
    const loginVO = normalizeLoginVO(result);
    if (!loginVO) {
      throw new BrowserApiError("登录接口未返回 refresh token，无法启用 JWT 刷新机制。", 200);
    }
    return loginVO;
  });
}

export function getCurrentAdminUser(options?: {
  redirectOnUnauthorized?: boolean;
  refreshOnUnauthorized?: boolean;
}) {
  return requestBrowser<CurrentAdminUser>("/user/bySelf", { method: "GET" }, options);
}

export function getSitePageViewStats(days: 7 | 30, signal: AbortSignal) {
  return requestBrowser<SitePageViewStats>(`/interaction/admin/page-view/stats?days=${days}`, { signal });
}

export async function getInteractionReviewStats(signal?: AbortSignal): Promise<InteractionReviewStats> {
  const result = await requestBrowser<BackendInteractionReviewStats>("/interaction/admin/review/stats", { method: "GET", signal });
  return mapInteractionReviewStats(result);
}

export async function getUsersPage(params?: {
  page?: number;
  size?: number;
  keyword?: string | null;
  role?: "USER" | "ADMIN" | null;
  status?: number | null;
}, signal?: AbortSignal): Promise<PaginatedResult<AdminUser>> {
  const page = params?.page ?? 1;
  const size = params?.size ?? 20;
  const searchParams = new URLSearchParams();
  searchParams.set("page", String(page));
  searchParams.set("size", String(size));
  if (params?.keyword) searchParams.set("keyword", params.keyword);
  if (params?.role) searchParams.set("role", params.role);
  if (params?.status != null) searchParams.set("status", String(params.status));

  const result = await requestBrowser<BackendUserPage<BackendAdminUser>>(
    `/user/admin/user?${searchParams.toString()}`,
    { method: "GET", signal }
  );

  return mapUserPage(result);
}

export async function getAdminOperationLogsPage(params?: {
  page?: number;
  size?: number;
  action?: string | null;
  targetType?: string | null;
  targetId?: number | null;
  targetKey?: string | null;
  operatorId?: number | null;
  operatorName?: string | null;
  result?: string | null;
  startTime?: string | null;
  endTime?: string | null;
}, signal?: AbortSignal): Promise<PaginatedResult<AdminOperationLog>> {
  const page = params?.page ?? 1;
  const size = params?.size ?? 20;
  const searchParams = new URLSearchParams();
  searchParams.set("page", String(page));
  searchParams.set("size", String(size));
  if (params?.action) searchParams.set("action", params.action);
  if (params?.targetType) searchParams.set("targetType", params.targetType);
  if (params?.targetId != null) searchParams.set("targetId", String(params.targetId));
  if (params?.targetKey) searchParams.set("targetKey", params.targetKey);
  if (params?.operatorId != null) searchParams.set("operatorId", String(params.operatorId));
  if (params?.operatorName) searchParams.set("operatorName", params.operatorName);
  if (params?.result) searchParams.set("result", params.result);
  if (params?.startTime) searchParams.set("startTime", params.startTime);
  if (params?.endTime) searchParams.set("endTime", params.endTime);

  const result = await requestBrowser<BackendUserPage<BackendAdminOperationLog>>(
    `/user/admin/operation-log/page?${searchParams.toString()}`,
    { method: "GET", signal }
  );

  return mapAdminOperationLog(result);
}

export async function getReviewArticlesPage(params?: {
  page?: number;
  size?: number;
}): Promise<PaginatedResult<ReviewArticle>> {
  const page = params?.page ?? 1;
  const size = params?.size ?? 8;
  const result = await requestBrowser<BackendPageResult<BackendReviewArticle>>(
    "/article/adminArticlePage",
    {
      method: "POST",
      body: JSON.stringify({ pageNo: page, pageSize: size }),
    }
  );

  const mappedPage = mapPageResult(result, page, size);

  return {
    ...mappedPage,
    list: mappedPage.list.map(mapReviewArticle),
  };
}

export async function getSystemTagsPage(params?: {
  page?: number;
  size?: number;
  keyword?: string | null;
  dimension?: string | null;
  status?: string | null;
}): Promise<PaginatedResult<AdminSystemTag>> {
  const page = params?.page ?? 1;
  const size = params?.size ?? 12;
  const result = await requestBrowser<BackendPageResult<AdminSystemTag>>(
    "/article/system-tag/page",
    {
      method: "POST",
      body: JSON.stringify({
        pageNo: page,
        pageSize: size,
        keyword: params?.keyword ?? undefined,
        dimension: params?.dimension ?? undefined,
        status: params?.status ?? undefined,
      }),
    }
  );

  return mapPageResult(result, page, size);
}

export function getSystemTagList() {
  return requestBrowser<AdminSystemTag[]>("/article/system-tag/list", { method: "GET" });
}

export async function getTagMappingsPage(page: number, size: number, keyword: string, mapped?: boolean) {
  const result = await requestBrowser<BackendPageResult<AdminTagMapping>>("/article/tag-map/page", {
    method: "POST",
    body: JSON.stringify({ pageNo: page, pageSize: size, keyword, mapped }),
  });
  return mapPageResult(result, page, size);
}

export function updateTagMapping(authorTagId: number, systemTagIds: number[]) {
  return requestBrowser<void>("/article/tag-map/update", {
    method: "POST",
    body: JSON.stringify({ authorTagId, systemTagIds, syncArticles: true }),
  });
}

export function batchAddTagMappings(authorTagIds: number[], systemTagIds: number[]) {
  return requestBrowser<void>("/article/tag-map/batch-add", {
    method: "POST",
    body: JSON.stringify({ authorTagIds, systemTagIds }),
  });
}

export function syncTagMappings(authorTagIds: number[]) {
  return requestBrowser<{ removedRelations: number; rebuiltRelations: number } | null>("/article/tag-map/batch-apply", {
    method: "POST",
    body: JSON.stringify({ authorTagIds }),
  });
}

export function createSystemTag(values: AdminSystemTagFormValues) {
  return requestBrowser<AdminSystemTag>(
    "/article/system-tag/create",
    {
      method: "POST",
      body: JSON.stringify(values),
    },
    { redirectOnUnauthorized: true }
  );
}

export function updateSystemTag(values: AdminSystemTagFormValues) {
  return requestBrowser<void>(
    "/article/system-tag/update",
    {
      method: "POST",
      body: JSON.stringify(values),
    },
    { redirectOnUnauthorized: true }
  );
}

export function deleteSystemTag(systemTagId: number) {
  return requestBrowser<void>(
    `/article/system-tag/delete?systemTagId=${systemTagId}`,
    { method: "DELETE" },
    { redirectOnUnauthorized: true }
  );
}

export function getReviewArticleContent(articleId: number, signal: AbortSignal) {
  return requestBrowser<ReviewArticleContent>(`/article/admin/review/${articleId}/content`, {
    signal,
    cache: "no-store",
  });
}

export function approveReviewArticle(articleId: number) {
  return requestBrowser<ArticleReviewResult>(
    "/article/admin/review/approve",
    {
      method: "POST",
      body: JSON.stringify({ articleId }),
    },
    { redirectOnUnauthorized: true }
  );
}

export function rejectReviewArticle(articleId: number, reason: string) {
  return requestBrowser<ArticleReviewResult>(
    "/article/admin/review/reject",
    {
      method: "POST",
      body: JSON.stringify({ articleId, reason }),
    },
    { redirectOnUnauthorized: true }
  );
}

export function batchReviewArticles(articleIds: number[], action: ReviewAction, reason?: string) {
  return requestBrowser<ArticleReviewResult[]>(
    "/article/admin/review/batch",
    {
      method: "POST",
      body: JSON.stringify({ articleIds, action, reason }),
    },
    { redirectOnUnauthorized: true }
  );
}

export async function getPendingReviewArticle(articleId: number, signal: AbortSignal): Promise<ReviewArticle | null> {
  const { list } = await getContentArticlesPage({ articleId, status: 1, pageSize: 1 }, signal);
  const article = list.find((item) => item.id === articleId && item.status === 1);
  return article ? mapReviewArticle(article) : null;
}

export async function getContentArticlesPage(
  params?: ContentPageParams,
  signal?: AbortSignal,
): Promise<PaginatedResult<ContentArticle>> {
  const pageNo = params?.pageNo ?? 1;
  const pageSize = params?.pageSize ?? 10;
  const searchParams = new URLSearchParams();
  searchParams.set("pageNo", String(pageNo));
  searchParams.set("pageSize", String(pageSize));
  if (params?.articleId != null) searchParams.set("articleId", String(params.articleId));
  if (params?.status != null) searchParams.set("status", String(params.status));
  if (params?.moderated != null) searchParams.set("moderated", String(params.moderated));
  if (params?.reviewPending) searchParams.set("reviewPending", "true");
  if (params?.revisionPending) searchParams.set("revisionPending", "true");
  if (params?.category != null) searchParams.set("category", String(params.category));
  if (params?.contentType != null) searchParams.set("contentType", String(params.contentType));
  if (params?.userId != null) searchParams.set("userId", String(params.userId));
  if (params?.keyword) searchParams.set("keyword", params.keyword);
  if (params?.orderDirection) searchParams.set("orderDirection", params.orderDirection);

  const result = await requestBrowser<{ list: ContentArticle[]; total: number }>(
    `/article/admin/page?${searchParams.toString()}`,
    { method: "GET", signal }
  );

  return mapPageResult(result, pageNo, pageSize);
}

export async function unpublishArticle(articleId: number, reason: string) {
  return requestBrowser<void>(`/article/admin/${articleId}/unpublish`, {
    method: "PUT",
    body: JSON.stringify({ reason }),
  }, { redirectOnUnauthorized: true });
}

export async function restoreArticle(articleId: number, moderationId: number) {
  return requestBrowser<void>(`/article/admin/${articleId}/restore`, {
    method: "PUT",
    body: JSON.stringify({ moderationId }),
  }, { redirectOnUnauthorized: true });
}

export function getModerationReviewContent(articleId: number, moderationId: number, signal: AbortSignal) {
  return requestBrowser<ReviewArticleContent>(`/article/admin/${articleId}/moderation-reviews/${moderationId}/content`, {
    method: "GET",
    signal,
  }, { redirectOnUnauthorized: true });
}

export function decideModerationReview(articleId: number, moderationId: number, approved: boolean, reason: string) {
  return requestBrowser<void>(`/article/admin/${articleId}/moderation-reviews/${moderationId}`, {
    method: "PUT",
    body: JSON.stringify({ approved, reason }),
  }, { redirectOnUnauthorized: true });
}

export function getModerationRevision(articleId: number, moderationId: number, revisionId: number, signal: AbortSignal) {
  return requestBrowser<ReviewArticleContent & { title: string; summary: string }>(
    `/article/admin/${articleId}/moderation-revisions/${moderationId}/${revisionId}`,
    { method: "GET", signal }, { redirectOnUnauthorized: true }
  );
}

export function decideModerationRevision(articleId: number, moderationId: number, revisionId: number,
  approved: boolean, reason: string) {
  return requestBrowser<void>(`/article/admin/${articleId}/moderation-revisions/${moderationId}/${revisionId}`, {
    method: "PUT",
    body: JSON.stringify({ approved, reason }),
  }, { redirectOnUnauthorized: true });
}

export async function batchUnpublish(articleIds: number[], reason: string) {
  return requestBrowser<void>("/article/admin/batch/unpublish", {
    method: "PUT",
    body: JSON.stringify({ articleIds, reason }),
  }, { redirectOnUnauthorized: true });
}

export async function getInteractionReviewsPage(params?: {
  page?: number;
  size?: number;
  articleId?: number | null;
  userId?: number | null;
  keyword?: string | null;
  status?: number | null;
  startTime?: string | null;
  endTime?: string | null;
}, signal?: AbortSignal): Promise<PaginatedResult<InteractionReview>> {
  const page = params?.page ?? 1;
  const size = params?.size ?? 10;
  const searchParams = new URLSearchParams();
  searchParams.set("page", String(page));
  searchParams.set("size", String(size));
  if (params?.articleId != null) searchParams.set("articleId", String(params.articleId));
  if (params?.userId != null) searchParams.set("userId", String(params.userId));
  if (params?.keyword) searchParams.set("keyword", params.keyword);
  if (params?.status != null) searchParams.set("status", String(params.status));
  if (params?.startTime) searchParams.set("startTime", params.startTime);
  if (params?.endTime) searchParams.set("endTime", params.endTime);

  const result = await requestBrowser<InteractionReviewPage>(
    `/interaction/admin/review/page?${searchParams.toString()}`,
    { method: "GET", signal }
  );

  const pageNo = toNumber(result.current) || 1;
  const pageSize = toNumber(result.size) || size;
  const total = toNumber(result.total);
  const totalPages = toNumber(result.pages) || Math.max(1, Math.ceil(total / pageSize));

  return {
    list: result.records ?? [],
    total,
    pageNo,
    pageSize,
    totalPages,
  };
}

export async function deleteReview(reviewId: number, expectedStatus: number) {
  const query = new URLSearchParams({ expectedStatus: String(expectedStatus) });
  return requestBrowser<void>(`/interaction/admin/review/${reviewId}?${query}`, { method: "DELETE" }, { redirectOnUnauthorized: true });
}

export async function hideReview(reviewId: number) {
  return requestBrowser<void>(`/interaction/admin/review/${reviewId}/hide`, { method: "PUT" }, { redirectOnUnauthorized: true });
}

export async function restoreReview(reviewId: number) {
  return requestBrowser<void>(`/interaction/admin/review/${reviewId}/restore`, { method: "PUT" }, { redirectOnUnauthorized: true });
}

export async function updateUserRole(userId: number, role: string) {
  return requestBrowser<void>(`/user/admin/${userId}/role`, {
    method: "PUT",
    body: JSON.stringify({ role }),
  }, { redirectOnForbidden: false });
}

export async function disableUser(userId: number) {
  return requestBrowser<void>(`/user/admin/${userId}/disable`, { method: "PUT" }, { redirectOnForbidden: false });
}

export async function enableUser(userId: number) {
  return requestBrowser<void>(`/user/admin/${userId}/enable`, { method: "PUT" }, { redirectOnForbidden: false });
}
