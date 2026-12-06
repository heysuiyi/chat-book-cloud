# 前端维护指南

## 应用入口与布局

| 应用 | 样式入口与主题 | 工作台布局 |
| --- | --- | --- |
| 用户端 | [全局样式](../chat-book-ui-blog/src/styles/index.css)、[基础样式](../chat-book-ui-blog/src/styles/base.css)、[变量](../chat-book-ui-blog/src/styles/variables.css)、[站点主题](../chat-book-ui-blog/src/styles/themes/site) | [BlogLayout](../chat-book-ui-blog/src/layouts/BlogLayout.vue)、[WorkspaceNavigation](../chat-book-ui-blog/src/layouts/WorkspaceNavigation.vue) |
| 管理后台 | [全局样式](../chat-book-ui-admin/src/styles/index.css)、[主题变量和预设](../chat-book-ui-admin/src/theme/styles/index.css)、[工作台样式](../chat-book-ui-admin/src/styles/workspace.css) | [AdminLayout](../chat-book-ui-admin/src/layouts/AdminLayout.vue)、[AdminSidebar](../chat-book-ui-admin/src/layouts/AdminSidebar.vue)、[导航配置](../chat-book-ui-admin/src/data/admin-config.ts) |

应用框架放在 `src/layouts`。布局管理页头、导航和路由内容的边界，页面管理各自的业务内容。管理端导航分组和路径在导航配置维护，侧栏负责移动菜单的开关和焦点。

每个路由界面保留一个主要内容区域。工作台的主要内容由布局提供，独立登录页自行提供。工作台首个键盘焦点是「跳到主要内容」，激活后直接聚焦内容区域，保留当前路由的筛选参数和锚点。后台窄屏菜单打开时，可以用 Escape 收起并返回菜单按钮。

## 样式与组件

页面优先使用各端主题已有的语义变量，例如主色、文字、背景、边框和圆角。用户端文章正文另有[阅读主题](../chat-book-ui-blog/src/styles/content-theme.css)。修改全局样式时，同时检查站点主题和文章主题下的可读性。

后台工作区用侧栏底色、内容底色、面板底色和间距交代层级。表头、交替行、悬停和选中状态由[工作区色阶](../chat-book-ui-admin/src/styles/workspace-surfaces.css)及[主题变量](../chat-book-ui-admin/src/theme/styles/tokens/component-aliases.css)维护。输入框边缘和键盘焦点轮廓用于提示可操作区域，强制配色模式保留表格行线。

[评论巡查](../chat-book-ui-admin/src/views/InteractionsView.vue)将评论正文与作者、时间和来源放在一起，状态和处理动作相邻。[模型路由总览](../chat-book-ui-admin/src/views/model-directory/ModelRouteOverview.vue)每行对照一个对外模型、默认任务和上游渠道。窄屏按同一顺序堆叠，并显示各组标签。总览沿用模型目录的可用性判定。

用户端的[基础组件](../chat-book-ui-blog/src/components/ui)提供按钮、输入、弹层等原语。管理端的[共享组件](../chat-book-ui-admin/src/components/shared)提供分页、确认框和请求状态。复用时统一语义和交互，保留页面自身的文案、业务状态和事件处理。只有单一页面引用的业务组件与页面放在一起。

[用户端分页](../chat-book-ui-blog/src/components/ui/UiPagination.vue)和[后台分页](../chat-book-ui-admin/src/components/shared/PaginationControls.vue)都接收用于导航区域命名的 `label`，用「列表名称 + 分页」区分同页的分页区域。两端都用状态区域向屏幕阅读器播报页码与总条数，上一页和下一页在对应边界禁用。用户端支持直接选择页码，管理后台使用后端返回的页数与总量。

确认操作通过各端的公共入口发起。管理后台调用 [confirmAction](../chat-book-ui-admin/src/composables/useConfirmDialog.ts)，由 [ConfirmDialogHost](../chat-book-ui-admin/src/components/shared/ConfirmDialogHost.vue) 按请求顺序显示。用户端由 [UiFeedback](../chat-book-ui-blog/src/components/ui/UiFeedback.vue) 和 [UiOverlay](../chat-book-ui-blog/src/components/ui/UiOverlay.vue) 显示确认内容。两端都使用原生模态对话框防止焦点进入背景，确认时初始焦点落在取消按钮。后台对话框的说明和备注会一起提供给屏幕阅读器。

用户端连续确认共用一个弹窗，切换请求时重新聚焦取消按钮，队列结束后由浏览器恢复触发焦点。允许点击遮罩关闭的弹窗要求按下和释放都在弹窗外，避免选中文字或拖动时误关闭。

后台的用户角色、文章驳回、系统标签和标签映射表单共用 [AdminFormDialog](../chat-book-ui-admin/src/components/shared/AdminFormDialog.vue)。页面用 `v-if` 控制打开状态，响应 `close` 事件，并把提交状态传给 `busy`，防止操作进行中被 Escape 或遮罩关闭。允许遮罩关闭的表单显式传入 `close-on-backdrop`。需要立即编辑的表单可给主输入加 `autofocus`。

用户端文章、收藏、通知、个人主页和创作列表通过 [UiRequestState](../chat-book-ui-blog/src/components/ui/UiRequestState.vue) 展示请求状态。页面传入文案，加载中使用 `state="loading"`，失败使用 `state="error"` 并处理 `retry`，成功但无结果使用默认状态。其他操作可通过 `actions` 插槽提供，比如找不到分类时返回全部文章。错误消息单独向屏幕阅读器播报，重试按钮关联该消息。

后台内容、用户、审计日志和评论列表的首屏状态使用 [RequestStatePanel](../chat-book-ui-admin/src/components/shared/RequestStatePanel.vue)。加载和失败沿用上述 `state` 与 `retry` 约定，另外可传入 `description` 补充错误原因或筛选建议。已有可用列表时，页面继续保留列表并展示行内提示。

后台工作台的「模型渠道」卡片进入[渠道数据页](../chat-book-ui-admin/src/views/ModelChannelDataView.vue)。概览与详情共用[渠道状态统计](../chat-book-ui-admin/src/views/model-directory/model-channel-stats.ts)，从模型目录读取配置和验证状态。就绪渠道至少有一个通过现有配置规则的启用模型绑定。按厂商筛选时，图表分母和明细一起更新。

## 验证与历史清理

- 用户端在 `chat-book-ui-blog` 运行 `npm run build` 和 `npm exec -- vitest run`。
- 管理后台在 `chat-book-ui-admin` 运行 `npm run build`，该命令包含 TypeScript 类型检查。
- 检查布局时，从页面起点按 Tab，再按 Enter，确认焦点到达正文。后台窄屏再检查菜单展开、Escape 关闭和切换路由后的收起状态。
- 第一轮移除了已无引用的后台示例数据、用户端旧路径迁移脚本和 Vite 模板图标。删除类似文件前，核对导出名称、路由、构建入口、部署配置和动态引用。
