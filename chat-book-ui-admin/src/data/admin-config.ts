import type { NavGroup, ServiceReadiness } from "@/types/admin";

export const adminNavigation: NavGroup[] = [
  {
    title: "内容管理",
    items: [
      { href: "/articles/review", label: "投稿审核", description: "预览、通过或驳回待审投稿" },
      { href: "/articles/content", label: "文章管理", description: "查询文章、处理发布与下架状态及申诉" },
      { href: "/interactions", label: "评论管理", description: "查询、屏蔽、恢复和删除评论" },
      { href: "/tags", label: "标签管理", description: "维护平台标签和作者标签映射" },
    ],
  },
  {
    title: "账号与审计",
    items: [
      { href: "/users", label: "账号管理", description: "查询账号、调整角色、禁用或恢复账号" },
      { href: "/audit", label: "后台审计日志", description: "查询账号、内容、标签与模型配置操作" },
    ],
  },
  {
    title: "AI 模型",
    items: [
      { href: "/agent-models", label: "模型配置", description: "配置厂商、渠道、路由和任务默认模型" },
      { href: "/model-usage", label: "模型用量", description: "按模型和渠道查看 Token 与缓存用量" },
    ],
  },
  {
    title: "系统",
    items: [
      { href: "/theme", label: "界面主题", description: "切换管理端外观" },
      { href: "/system", label: "服务与接口", description: "查阅服务职责、已接入的接口和待完善项" },
    ],
  },
];

export const auditActionLabels: Record<string, string> = {
  USER_ROLE_CHANGE: "角色调整",
  USER_DISABLE: "禁用账号",
  USER_ENABLE: "恢复账号",
  ARTICLE_APPROVE: "通过文章审核",
  ARTICLE_REJECT: "驳回文章审核",
  ARTICLE_BATCH_REVIEW: "批量审核文章",
  ARTICLE_UNPUBLISH: "下架文章",
  ARTICLE_RESTORE: "恢复文章",
  ARTICLE_BATCH_UNPUBLISH: "批量下架文章",
  ARTICLE_APPEAL_DECIDE: "处理文章申诉",
  ARTICLE_REVISION_DECIDE: "审核文章修订",
  COMMENT_HIDE: "屏蔽评论",
  COMMENT_RESTORE: "恢复评论",
  COMMENT_DELETE: "删除评论",
  TAG_CREATE: "创建平台标签",
  TAG_UPDATE: "修改平台标签",
  TAG_DELETE: "删除平台标签",
  ARTICLE_TAG_UPDATE: "修改文章标签",
  TAG_MAP_UPDATE: "编辑作者标签归类",
  TAG_MAP_BATCH_ADD: "批量归类作者标签",
  TAG_MAP_SYNC: "重新同步文章标签",
  MODEL_DIRECTORY_IMPORT: "导入模型目录",
  MODEL_DIRECTORY_ACTIVATE: "激活模型目录",
  MODEL_CHANNEL_IMPORT: "导入渠道模型",
  MODEL_PROVIDER_STATUS: "调整模型厂商状态",
  MODEL_CHANNEL_CREATE: "创建模型渠道",
  MODEL_CHANNEL_UPDATE: "修改模型渠道",
  MODEL_CHANNEL_STATUS: "调整模型渠道状态",
  MODEL_CHANNEL_DISCOVER: "更新渠道模型发现",
  MODEL_BINDING_UPDATE: "修改模型渠道绑定",
  MODEL_BINDING_TEST: "测试模型渠道绑定",
  MODEL_CREATE: "创建模型",
  MODEL_UPDATE: "修改模型",
  MODEL_STATUS: "调整模型状态",
  MODEL_CONTEXT_WINDOW: "修改渠道上下文配置",
  MODEL_DEFAULTS_UPDATE: "修改默认模型路由",
};

export const auditTargetLabels: Record<string, string> = {
  USER: "账号",
  ARTICLE: "文章",
  COMMENT: "评论",
  TAG: "平台标签",
  AUTHOR_TAG: "作者标签",
  MODEL: "模型",
  MODEL_CHANNEL: "模型渠道",
  MODEL_PROVIDER: "模型厂商",
  MODEL_CONFIG: "模型配置",
};

export const auditResultLabels: Record<string, string> = {
  SUCCESS: "成功",
  DENIED: "拒绝",
  FAILED: "失败",
  UNKNOWN: "结果待确认",
};

export const articleStatusMap: Record<number, string> = {
  [-1]: "已删除",
  0: "草稿",
  1: "待审核",
  2: "已发布",
  3: "作者已撤回",
};

type ArticleVisibilityFilter = { label: string; status?: number; moderated: boolean };

export const articleVisibilityFilters = {
  public: { label: "公开中", status: 2, moderated: false },
  moderated: { label: "治理下架", moderated: true },
  withdrawn: { label: articleStatusMap[3], status: 3, moderated: false },
} satisfies Record<string, ArticleVisibilityFilter>;

export function articleVisibilityQuery({ status, moderated }: ArticleVisibilityFilter) {
  return {
    status: status == null ? undefined : String(status),
    moderated: String(moderated),
  };
}

export const articleCategoryMap: Record<number, string> = {
  0: "后端",
  1: "前端",
  2: "MySQL",
  3: "算法",
  4: "其他",
  5: "日常事物",
  6: "思维与决策",
  7: "科技与设计",
  8: "业务分析与建模",
  9: "学习方法",
};

export const contentTypeMap: Record<number, string> = {
  0: "学习 / 教程",
  1: "实战 / 项目",
};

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
    currentApi: "/article/adminArticlePage, /article/admin/review/*, /article/admin/page, /article/author-tag/*, /article/system-tag/*, /article/tag-map/*",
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
  const items = adminNavigation.flatMap((group) => group.items);
  return items.find((item) => item.href === pathname) ??
    items.find((item) => pathname.startsWith(item.href + "/"));
}

export function getRoleLabel(role: string) {
  return role === "admin" ? "管理员" : "普通用户";
}

export function getRoleTone(role: string) {
  return role === "admin" ? "safe" : "neutral";
}
