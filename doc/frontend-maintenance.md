# 前端维护指南

## 应用入口与布局

| 应用 | 样式入口与主题 | 工作台布局 |
| --- | --- | --- |
| 用户端 | [全局样式](../chat-book-ui-blog/src/styles/index.css)、[基础样式](../chat-book-ui-blog/src/styles/base.css)、[变量](../chat-book-ui-blog/src/styles/variables.css)、[站点主题](../chat-book-ui-blog/src/styles/themes/site) | [BlogLayout](../chat-book-ui-blog/src/layouts/BlogLayout.vue)、[WorkspaceNavigation](../chat-book-ui-blog/src/layouts/WorkspaceNavigation.vue) |
| 管理后台 | [全局样式](../chat-book-ui-admin/src/styles/index.css)、[主题变量和预设](../chat-book-ui-admin/src/theme/styles/index.css)、[工作台样式](../chat-book-ui-admin/src/styles/workspace.css) | [AdminLayout](../chat-book-ui-admin/src/layouts/AdminLayout.vue)、[AdminSidebar](../chat-book-ui-admin/src/layouts/AdminSidebar.vue)、[导航配置](../chat-book-ui-admin/src/data/admin-config.ts) |

应用框架放在 `src/layouts`。布局管理页头、导航和路由内容的边界，页面管理各自的业务内容。管理端按内容管理、账号与审计、AI 模型和系统分组。侧栏与页头共用导航配置中的菜单名称和路径，侧栏负责移动菜单的开关和焦点。

每个路由界面保留一个主要内容区域。工作台的主要内容由布局提供，独立登录页和公开主页自行提供。工作台首个键盘焦点是「跳到主要内容」，激活后直接聚焦内容区域，保留当前路由的筛选参数和锚点。后台窄屏菜单打开时，可以用 Escape 收起并返回菜单按钮。

用户从底部账户菜单进入 `/profile`，文章管理和数据统计分别使用 `?tab=articles` 和 `?tab=statistics`。编辑资料、主题关注和推荐反馈在当前页弹窗中处理。分享链接指向独立的 `/people/:userId`，聊天里的用户资料仍在聊天窗口内显示。

两个主页共用数据栏和创作日历。个人页读取 `/api/article/creator/dashboard`，公开页读取 `/api/user/profile/{id}` 和 `/api/article/creator/activity?userId={id}`。日历以北京时间为准，按创建日期统计近 365 天内当前已发布的文章。联调时确认开发环境的 `VITE_APP_BASE_URL` 指向已更新的文章服务和用户服务所在的网关。

## 样式与组件

页面优先使用各端主题已有的语义变量，例如主色、文字、背景、边框和圆角。用户端文章正文另有[阅读主题](../chat-book-ui-blog/src/styles/content-theme.css)。修改全局样式时，同时检查站点主题和文章主题下的可读性。

| 用途 | 用户端 | 管理后台 |
| --- | --- | --- |
| 主操作色 | `--color-primary` | `--cb-primary` |
| 页面底色 | `--bg-color-base` | `--cb-bg-main` |
| 卡片和面板底色 | `--bg-color-white` | `--cb-panel-surface` |
| 正文色 | `--text-color-primary` | `--cb-text-primary` |
| 常规描边 | `--border-color-base` | `--cb-border-subtle` |
| 基础圆角 | `--border-radius-base` | `--cb-radius-base` |

后台工作区用侧栏底色、内容底色、面板底色和间距交代层级。表头、交替行、悬停和选中状态由[工作区色阶](../chat-book-ui-admin/src/styles/workspace-surfaces.css)及[主题变量](../chat-book-ui-admin/src/theme/styles/tokens/component-aliases.css)维护。输入框边缘和键盘焦点轮廓用于提示可操作区域，强制配色模式保留表格行线。

后台的文章、用户、操作记录、模型用量及模型目录表格共用 [AdminTableRegion](../chat-book-ui-admin/src/components/shared/AdminTableRegion.vue)。页面传入表格名称并保留原生表格标签和列标题。当表格在横向或纵向溢出时，滚动容器进入 Tab 顺序，并向屏幕阅读器提供对应的方向键操作说明。模型目录表头、交替行、悬停和选中行沿用工作区色阶。

后台列表的[筛选面板](../chat-book-ui-admin/src/components/shared/WorkspaceFilters.vue)负责把筛选区放在工作区顶部。页内搜索使用带名称的原生表单，Enter 和搜索按钮走同一提交事件。账号及操作记录用路由查询参数保存已提交的条件，重复提交会刷新当前结果，连续筛选时以最近一次请求为准。

用户端首页、文章分类及全站搜索弹窗共用[文章搜索表单](../chat-book-ui-blog/src/components/common/ArticleSearchForm.vue)。组件统一输入长度、焦点样式和关键词首尾空白处理。页面负责应用路由条件，弹窗打开时优先聚焦搜索框，关闭后焦点回到当前布局中可见的搜索按钮或「更多」菜单。主导航通过 `aria-current="location"` 标识所在分区。

[评论管理](../chat-book-ui-admin/src/views/InteractionsView.vue)将评论正文与作者、时间和来源放在一起，状态和处理动作相邻。[模型路由总览](../chat-book-ui-admin/src/views/model-directory/ModelRouteOverview.vue)每行对照一个对外模型、默认任务和上游渠道。窄屏按同一顺序堆叠，并显示各组标签。总览沿用模型目录的可用性判定。

用户端的[基础组件](../chat-book-ui-blog/src/components/ui)提供按钮、输入、弹层等原语。管理端的[共享组件](../chat-book-ui-admin/src/components/shared)提供分页、确认框和请求状态。复用时统一语义和交互，保留页面自身的文案、业务状态和事件处理。只有单一页面引用的业务组件与页面放在一起。

[用户端分页](../chat-book-ui-blog/src/components/ui/UiPagination.vue)和[后台分页](../chat-book-ui-admin/src/components/shared/PaginationControls.vue)都接收用于导航区域命名的 `label`，用「列表名称 + 分页」区分同页的分页区域。分页显示时，页码与总条数由状态区域播报，上一页和下一页在对应边界禁用。后台在单页结果时收起分页控件，保留列表结果数量。若当前仍在过期页码上，分页可返回有效页。

确认操作通过各端的公共入口发起。管理后台调用 [confirmAction](../chat-book-ui-admin/src/composables/useConfirmDialog.ts)，由 [ConfirmDialogHost](../chat-book-ui-admin/src/components/shared/ConfirmDialogHost.vue) 按请求顺序显示。用户端由 [UiFeedback](../chat-book-ui-blog/src/components/ui/UiFeedback.vue) 和 [UiOverlay](../chat-book-ui-blog/src/components/ui/UiOverlay.vue) 显示确认内容。两端都使用原生模态对话框防止焦点进入背景，确认时初始焦点落在取消按钮。后台对话框的说明和备注会一起提供给屏幕阅读器。

用户端连续确认共用一个弹窗，切换请求时重新聚焦取消按钮，队列结束后由浏览器恢复触发焦点。允许点击遮罩关闭的弹窗要求按下和释放都在弹窗外，避免选中文字或拖动时误关闭。

后台的用户角色、文章驳回、系统标签和标签映射表单共用 [AdminFormDialog](../chat-book-ui-admin/src/components/shared/AdminFormDialog.vue)。页面用 `v-if` 控制打开状态，响应 `close` 事件，并把提交状态传给 `busy`，防止操作进行中被 Escape 或遮罩关闭。允许遮罩关闭的表单显式传入 `close-on-backdrop`。需要立即编辑的表单可给主输入加 `autofocus`。

[模型目录弹窗](../chat-book-ui-admin/src/views/model-directory/DirectoryDialog.vue)复用同一表单弹窗，保留目录专用的标题区域、关闭按钮与错误提示。打开期间锁定背景滚动，点击遮罩不关闭，编辑模型或渠道时优先聚焦名称输入框。

用户端文章、收藏、通知、个人主页和创作列表通过 [UiRequestState](../chat-book-ui-blog/src/components/ui/UiRequestState.vue) 展示请求状态。页面传入文案，加载中使用 `state="loading"`，失败使用 `state="error"` 并处理 `retry`，成功但无结果使用默认状态。其他操作可通过 `actions` 插槽提供，比如找不到分类时返回全部文章。错误消息单独向屏幕阅读器播报，重试按钮关联该消息。

后台内容、用户、审计日志、评论、审核队列、模型目录及模型用量的首屏状态使用 [RequestStatePanel](../chat-book-ui-admin/src/components/shared/RequestStatePanel.vue)。加载和失败沿用上述 `state` 与 `retry` 约定，另外可传入 `description` 补充错误原因或筛选建议。保留上次结果的页面在刷新失败时显示行内提示。

[后台工作台](../chat-book-ui-admin/src/views/DashboardView.vue)直接显示模型总数、已启用模型数和配置可用模型数。启用数读取模型目录的开关状态，配置可用数沿用[模型配置的可用性判定](../chat-book-ui-admin/src/views/model-directory/model-directory.ts)，包括厂商、首选渠道和绑定验证。渠道明细和配置在「模型配置」查看。

工作台的 Token 用量按北京时间聚合同一 Redis 调度域中完成的模型调用，展示厂商回传的输入与输出 Token，并单独显示有用量回传的调用数。每日计数保留 32 天，统计起点是首次采集到的模型调用。Agent 资源区显示响应请求的单个 Agent 实例，包括进程 CPU、JVM 堆内存、模型并发和队列容量。

「模型用量」按调用实际使用的厂商、模型键和渠道 ID 记录明细，支持近 7 天、近 30 天和厂商、渠道筛选。旧汇总保留在工作台，明细从新版采集起开始积累。缓存读取与写入按厂商回传字段分别统计，明确回传的零计入覆盖率，缺失字段显示「—」。[DeepSeek](https://api-docs.deepseek.com/guides/kv_cache/) · [OpenAI](https://developers.openai.com/api/docs/guides/prompt-caching) · [Claude](https://platform.claude.com/docs/en/build-with-claude/prompt-caching) · [Gemini](https://ai.google.dev/api/generate-content)

用量趋势支持今天按小时、近 7 天和近 30 天按日查看。小时数据从开启小时采集后积累并保留两天。Token 趋势按可核对的缓存读取字段拆分输入命中和未命中，其余输入列为「输入未拆分」。厂商、渠道筛选联动概况、趋势和明细。

## 验证与历史清理

- 用户端[评论侧栏](../chat-book-ui-blog/src/views/article/article-sidebar/SidebarComment.vue)由独立滚动的评论列表和底部输入栏组成。楼中楼默认折叠，回复复用底部输入栏并保留未发表的主评论草稿。书稿检查支持粘贴清单或从本地 JSON 文件载入，载入后由用户主动发起检查。

- 在 `chat-book-ui-blog` 和 `chat-book-ui-admin` 各自目录运行 `npm test` 和 `npm run build`。管理后台构建包含 TypeScript 类型检查。CI 在两端构建前执行测试。
- [重构验证记录](./refactor-verification.md)列出了源码规模、前端加载体积、操作耗时及测试环境。
- 修改后台色阶时，用 Stylelint 检查涉及的工作区样式、组件变量和主题预设。切换默认及深色主题，检查表格的默认、悬停、选中和键盘焦点状态。
- 检查布局时，从页面起点按 Tab，再按 Enter，确认焦点到达正文。后台窄屏再检查菜单展开、Escape 关闭和切换路由后的收起状态。
- 发布前使用测试账号验证真实接口下的评论发布和回复、审核处理、书稿检查及模型目录保存。自动化测试和浏览器模拟数据用于检查前端行为，真实接口和辅助技术仍需单独验收。
- 第一轮移除了已无引用的后台示例数据、用户端旧路径迁移脚本和 Vite 模板图标。删除类似文件前，核对导出名称、路由、构建入口、部署配置和动态引用。
- 用户端旧页头、旧标志和两张示例资料卡已完成清理。导航入口由 [WorkspaceNavigation](../chat-book-ui-blog/src/layouts/WorkspaceNavigation.vue) 维护，文章搜索由公共表单提供。
