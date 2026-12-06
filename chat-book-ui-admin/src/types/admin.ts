export type NavItem = {
  href: string;
  label: string;
  description: string;
};

export type NavGroup = {
  title: string;
  items: NavItem[];
};

export type ServiceReadiness = {
  service: string;
  responsibility: string;
  currentApi: string;
  backendGap: string;
  priority: "high" | "medium" | "low";
};

export type CommonApiResponse<T> = {
  code?: number;
  data?: T;
  msg?: string;
};

export type PaginatedResult<T> = {
  list: T[];
  total: number;
  pageNo: number;
  pageSize: number;
  totalPages: number;
};

export type CurrentAdminUser = {
  id: number;
  userId: number;
  username: string;
  email: string;
  photo?: string | null;
  profile?: string | null;
  role: "admin" | "user" | string;
};

export type AdminUser = {
  id: number;
  userId: number;
  username: string;
  email: string;
  photo?: string | null;
  role: "admin" | "user" | string;
  profile?: string | null;
  status: 0 | 1 | number;
  createdAt?: string;
  permissions: {
    owner: boolean;
    canChangeRole: boolean;
    canChangeStatus: boolean;
  };
};

export type ReviewAction = "APPROVE" | "REJECT";

export type ArticleReviewResult = {
  articleId: number;
  status: number;
  reviewAction: ReviewAction;
  reviewReason?: string | null;
  reviewerId: number;
  reviewerName: string;
  reviewedAt: string;
  batchId?: string | null;
};

export type ReviewArticle = {
  id: number;
  userId: number;
  title: string;
  cover?: string | null;
  summary: string;
  userName: string;
  authorAvatar?: string | null;
  category: number;
  contentType?: number | null;
  authorTags?: string[];
  systemTags?: string[];
  createdAt: string;
  praiseCount: number;
  commentCount: number;
  viewCount: number;
  collectCount: number;
};

export type ReviewArticleContent = {
  content: string | null;
  contentFormat: string | null;
};

export type AdminOperationLog = {
  id: number;
  operatorId?: number | null;
  operatorName?: string | null;
  action: string;
  targetType: string;
  targetId?: number | null;
  targetKey?: string | null;
  result: string;
  resultCode?: number | null;
  detail?: string | null;
  ip?: string | null;
  createTime: string;
};

export type AdminSystemTag = {
  id: number;
  name: string;
  code: string;
  dimension: string;
  description?: string | null;
  status: string;
  sort: number;
  recommendWeight: number;
  articleCount?: number;
};

export type AdminTagMapping = {
  authorTagId: number;
  authorTagName: string;
  articleCount: number;
  systemTags: AdminSystemTag[];
};

export type AdminSystemTagFormValues = {
  id?: number;
  name: string;
  code: string;
  dimension: string;
  description?: string;
  status: string;
  sort: number;
  recommendWeight: number;
};

// 内容管理
export type ContentArticle = {
  id: number;
  userId: number;
  userName: string;
  title: string;
  cover?: string | null;
  abstractText?: string | null;
  authorAvatar?: string | null;
  category: number;
  contentType: number;
  authorTags?: string[];
  systemTags?: string[];
  status: number;
  moderationId?: number | null;
  moderationReason?: string | null;
  moderatedAt?: string | null;
  moderationReview?: {
    request: string;
    requestedAt: string;
    approved: boolean | null;
    reason: string | null;
    reviewedAt: string | null;
  } | null;
  moderationRevision?: {
    id: number;
    submissionReason: string;
    submittedAt: string;
    approved: boolean | null;
    reason: string | null;
    reviewedAt: string | null;
  } | null;
  praiseCount: number;
  commentCount: number;
  viewCount: number;
  collectCount: number;
  createTime: string;
  updateTime: string;
};

export type ContentPageParams = {
  pageNo?: number;
  pageSize?: number;
  articleId?: number | null;
  status?: number | null;
  moderated?: boolean;
  reviewPending?: boolean;
  revisionPending?: boolean;
  category?: number | null;
  contentType?: number | null;
  userId?: number | null;
  keyword?: string | null;
  orderDirection?: "asc" | "desc";
};

// 互动治理
export type InteractionReview = {
  id: number;
  articleId: number;
  userId: number;
  parentId?: number | null;
  content: string;
  status: number;
  username: string;
  headerImg?: string | null;
  createTime: string;
};

export type InteractionReviewPage = {
  records?: InteractionReview[];
  total?: number;
  current?: number;
  size?: number;
  pages?: number;
};

export type InteractionReviewStats = {
  totalCount: number;
  normalCount: number;
  hiddenCount: number;
  deletedCount: number;
  abnormalCount: number;
};

export type SitePageViewStats = {
  total: number;
  today: number;
  uniqueVisitors?: number;
  todayUniqueVisitors?: number;
  daily: { date: string; views: number; uniqueVisitors?: number }[];
  pages: { page: string; views: number }[];
};

export type AgentRuntimeSnapshot = {
  sampledAt: string;
  uptimeSeconds: number;
  processCpuLoad: number | null;
  heapUsedBytes: number;
  heapMaxBytes: number | null;
  dispatch: { inFlight: number; workerLimit: number; queued: number; queueLimit: number };
};

export type ModelUsageDay = {
  date: string;
  calls: number;
  callsWithUsage: number;
  inputTokens: number;
  outputTokens: number;
};

export type ModelUsageStats = {
  collectedSince: string | null;
  daily: ModelUsageDay[];
};

export type ModelUsageTotals = {
  calls: number;
  callsWithUsage: number;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  cacheWriteTokens: number;
  callsWithCacheRead: number;
  callsWithCacheWrite: number;
  inputHitTokens: number;
  inputMissTokens: number;
};

export type ModelUsageRoute = ModelUsageTotals & { providerId: string; modelKey: string; channelId: number };

export type ModelUsageBreakdown = {
  collectedSince: string | null;
  rows: ModelUsageRoute[];
  buckets: { period: string; rows: ModelUsageRoute[] }[];
};
