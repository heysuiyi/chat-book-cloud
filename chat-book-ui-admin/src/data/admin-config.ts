import type { HighlightCard, NavGroup, ServiceReadiness } from "@/types/admin";

export const adminNavigation: NavGroup[] = [
  {
    title: "内容与社区",
    items: [
      { href: "/articles/review", label: "审核文章", description: "处理待审投稿" },
      { href: "/articles/content", label: "查找文章", description: "处理文章状态" },
      { href: "/interactions", label: "巡查评论", description: "查看和处置评论" },
      { href: "/tags", label: "维护标签", description: "维护系统标签" },
    ],
  },
  {
    title: "账号与记录",
    items: [
      { href: "/users", label: "查找账号", description: "查看和调整账号" },
      { href: "/users/audit", label: "操作记录", description: "追溯管理员操作" },
    ],
  },
  {
    title: "设置",
    items: [
      { href: "/theme", label: "界面主题", description: "切换管理端外观" },
      { href: "/system", label: "系统接入", description: "查看服务接入情况" },
    ],
  },
];

export const auditActionLabels: Record<string, string> = {
  USER_ROLE_CHANGE: "角色调整",
  USER_DISABLE: "禁用账号",
  USER_ENABLE: "恢复账号",
};

export const articleStatusMap: Record<number, string> = {
  [-1]: "已删除",
  0: "草稿",
  1: "待审核",
  2: "已发布",
};

export const articleCategoryMap: Record<number, string> = {
  0: "后端",
  1: "前端",
  2: "MySQL",
  3: "算法",
  4: "其他",
};

export const contentTypeMap: Record<number, string> = {
  0: "学习 / 教程",
  1: "实战 / 项目",
};

export const tagTypeMap: Record<number, string> = {
  3: "主题标签",
  1: "技术栈",
  2: "学习路径",
};

export const actionTypeMap: Record<string, string> = {
  PRAISE: "点赞",
  COLLECT: "收藏",
  COMMENT: "评论",
  BROWSE: "浏览",
};

export const dashboardHighlights: HighlightCard[] = [
  {
    title: "用户治理主链路已经闭环",
    description: "首页统计、用户筛选、角色调整、禁用恢复和管理员操作审计都已接入真实接口。",
    status: "stable",
  },
  {
    title: "文章审核已从流程闭环推进到信息闭环",
    description: "待审列表、审核动作、内容类型和标签信息已接通，正文详情与审核历史仍可继续增强。",
    status: "partial",
  },
  {
    title: "互动后台当前聚焦评论治理",
    description: "评论分页、状态操作与治理统计已经可用，通知中心、异常行为监控和统一告警仍属下一阶段。",
    status: "partial",
  },
];

export const dashboardServices: ServiceReadiness[] = [
  {
    service: "chat-book-cloud-user",
    responsibility: "用户统计、后台筛选、账号治理和管理员操作审计",
    currentApi: "/user/admin/count, /user/admin/user, /user/admin/operation-log/page, /user/admin/{id}/*",
    backendGap: "主链路已接通；后续增强点是批量治理、风控规则与更细粒度审计检索。",
    priority: "medium",
  },
  {
    service: "chat-book-cloud-article",
    responsibility: "待审核文章、内容治理、标签体系和文章统计",
    currentApi: "/article/adminArticlePage, /article/queryPendingReviewCount, /article/admin/review/*, /article/admin/page, /article/author-tag/*, /article/system-tag/*, /article/tag-map/*",
    backendGap: "正文详情、审核记录查询和映射批量治理仍待继续增强。",
    priority: "high",
  },
  {
    service: "chat-book-cloud-interaction",
    responsibility: "评论治理、异常评论统计和状态处置",
    currentApi: "/interaction/admin/review/page, /interaction/admin/review/stats, /interaction/admin/review/{id}/*",
    backendGap: "通知中心、异常行为监控和统一告警中心仍未建设。",
    priority: "medium",
  },
];

export function findCurrentNav(pathname: string) {
  return adminNavigation.flatMap((group) => group.items).find((item) => item.href === pathname);
}

export function getRoleLabel(role: string) {
  return role === "admin" ? "管理员" : "普通用户";
}

export function getRoleTone(role: string) {
  return role === "admin" ? "safe" : "neutral";
}
