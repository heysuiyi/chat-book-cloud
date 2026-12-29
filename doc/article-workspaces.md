# AI 共创中的工作区、对话与文章

工作区由作者按主题创建。对话可以单独存在，也可以放进一个工作区。文章独立保存在「我的文章」，同一篇文章可以添加到多个工作区。工作区可以只有对话、只有文章，或暂时留空。

例如，作者可以建立「科技周报」工作区，在其中分别讨论选题和采访提纲，再把三期周报添加进来。选择第一期改稿时，工具只使用这篇文章。另两篇周报和其他对话的内容不会自动进入模型上下文。

## 操作与归属

| 操作 | 结果 |
| --- | --- |
| 点击「新聊天」 | 第一次发送时创建未分组的对话，不预选文章 |
| 点击「工作区」旁的加号 | 只需填写名称，创建后聚焦聊天输入框。此时没有创建文章和对话 |
| 点击工作区名称或行内的「新对话」 | 在该工作区准备一条新对话，第一次发送时创建。左侧箭头单独控制展开与收起 |
| 点击对话行的「移动对话」 | 选择其他工作区或「最近对话」。保留消息、计划、稿件和审批记录 |
| 点击工作区行的「重命名工作区」 | 可以改名，也可以选择「删除工作区」。确认删除后，对话回到「最近对话」，文章仍在「我的文章」 |
| 点击右上角「文章」 | 在工作区内可切换「工作区文章」和「我的文章」，用「添加」或「移除」管理引用。工作区外直接显示个人文章 |
| 点击文章标题 | 打开画布，准备围绕这篇文章的新对话。首次发送时使用选中的文章和当前分组 |
| 点击文章行的「新对话」 | 收起画布，显示文章名并聚焦输入框。同一篇文章的未保存编辑仍然保留 |
| 在文章选择器中点击「新建文章」 | 确认标题后保存空白草稿并打开画布。需要在工作区中收藏时，再从「我的文章」添加 |
| 重命名文章 | 草稿和作者撤回的文章可以改名。使用同一篇文章时保留未保存的正文和撤销记录 |
| 在空白聊天画布写作 | 展开画布不会创建文章。保存和自动保存只写入文章，点击「在当前对话中使用」才为对话选用稿件 |
| 确认 AI 生成首稿 | 成功后，当前对话使用这篇稿件。对话分组和工作区文章列表保持原样 |
| 从回答新建分支 | 继承原对话的分组和目标稿件，复制至锚点的公开问答。计划和审批分开管理 |
| 删除对话 | 只删除所选对话，保留工作区和文章 |

侧栏按工作区名称、对话标题搜索。工作区按创建或改名时间排序，各组对话按最近更新时间排序。展开工作区时按需加载对话，文章选择器单独按标题搜索和分页。工作区和文章的命名弹窗接受 1 到 48 个字符。

## 数据边界

- **分组**由 Agent 服务的 `agent_workspace` 维护。可空的 `agent_session.workspace_id` 决定对话分组。删除工作区时，外键将其置空，并清理 `agent_workspace_article` 中的文章引用。
- **稿件**由文章服务维护。文章 ID 与工作区 ID 相互独立。`article.workspace_draft_id` 关联内部工作稿和版本历史，首稿的 `source_session_id` 用于追溯和生成去重。
- **工具**只使用本对话的 `target_article_id` 与服务端核实的 `target_draft_id`。把文章添加到工作区不会授权工具读写它，移动对话也不会添加或更换文章。各对话分别维护消息、计划、摘要、运行记录与审批。
- **入口**包括 `/creative/agent?workspaceId=8`、`?articleId=42` 和 `?articleId=new`。工作区和文章参数可组合。已有会话地址 `/creative/agent/11` 以服务端详情为准，地址参数不能覆盖分组或稿件。同一文章切换对话时优先保留当前编辑器，离开前会处理未保存的修改。

## 工具与版本

前端工具菜单和模型使用同一套 [WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingTool.java) 可用性规则。选择菜单项只把请求写入输入框。执行需要作者确认的操作时，卡片显示操作、文章、版本和必要参数。服务端保留实际执行参数，确认时复核身份、绑定、状态与基准版本。删除草稿需要二次确认。

| 已保存状态 | 可用操作 |
| --- | --- |
| 对话未选用稿件 | 创建或修改写作计划、生成首稿 |
| 草稿 | 读稿、审稿、整篇或局部改写、资料改稿、事实标注、定点复验、打开画布、送审、删除 |
| 待审核 | 读稿，等待审核结果 |
| 已发布 | 读稿、下架 |
| 作者撤回 | 读稿、打开画布、手工编辑保存、重新送审 |
| 缺少工作稿版本 | 旧文仍可在画布查看。完成版本初始化后可使用稿件工具 |
| 文章失效或无法核验 | 保留历史对话与稿件标识，禁止写入和重复生成首稿 |

有写作计划的对话还可以读取自己的计划。对话选用稿件后，该对话既有计划冻结。要改写其他稿件，可围绕那篇文章新建对话。自动读稿和按配置启用的公开网页检索是本轮上下文能力，工具菜单只展示业务操作。

例如，对话甲提出修改 v3。对话乙或作者在画布保存 v4 之后，甲的 v3 提议失效。甲应基于 v4 重新提出操作。画布中尚未保存的文字不会自动发给模型。新版本到达时保留本地修改，由作者选择如何处理。

## 接口

以下路径省略网关前缀 `/api`。作者身份来自登录上下文。

| 接口 | 用途 |
| --- | --- |
| `POST /article/saveDraft` | 从文章选择器新建时提交标题和空正文，返回新文章 ID |
| `POST /article/rename` | 提交 `articleId`、`originalTitle` 和 `title`。画布已打开时还须核对 `currentVersionNo`，旧文无版本传 0。重命名同步文章和工作稿版本 |
| `GET /agent/session/workspaces` | 按 `pageNo`、`pageSize`、`keyword` 查询自己的工作区，包含空工作区。匹配名称或组内对话标题 |
| `GET /agent/session/workspace` | 按 `workspaceId` 读取自己的工作区 |
| `POST /agent/session/workspace/create`、`POST /agent/session/workspace/rename` | 提交 `title`，改名时还需提交 `workspaceId` |
| `DELETE /agent/session/workspace` | 按 `workspaceId` 删除工作区，保留对话和文章 |
| `GET /agent/session/articles` | 分页查询作者的文章。指定 `workspaceId` 可返回本页已关联的 `linkedIds`，设置 `linkedOnly=true` 只查询已添加的文章 |
| `POST /agent/session/workspace/article` | 提交 `workspaceId`、`articleId` 和布尔值 `linked`，添加或移除引用 |
| `GET /agent/session/page` | 指定 `workspaceId` 查询组内对话。仍支持按 `articleId` 过滤。两者都不传时返回所有未分组的对话，包括已选用稿件的对话 |
| `POST /agent/session/create` | 提交 `title`，可分别选填 `workspaceId` 和 `articleId` |
| `POST /agent/session/move` | 提交 `sessionId` 和 `workspaceId`，后者传 `null` 表示移回「最近对话」 |
| `POST /agent/session/bind` | 作者主动选用稿件时提交 `sessionId`、`articleId`。会话行锁内核对归属，重复提交同一目标幂等，禁止直接改绑 |
| `GET /agent/session/detail` | 按 `sessionId` 返回消息、文章、计划与工具目录 |
| `GET /agent/session/context` | 以 `sessionId` 刷新工具、状态和版本。无会话时可用 `articleId` 预览，全部省略返回新聊天能力 |
| `POST /agent/tools/decision` | 提交当前会话的审批决定。首稿经原有 WebSocket 通道生成，其他操作返回工具结果 |

已移除独立编辑助手和单独的候选操作面板。旧消息保留可读文本。`open_draft_editor` 继续识别既有工具协议，操作在右侧画布内完成。

## 存量部署

新库使用两服务最新的 `create.sql`。数据库迁移不会在应用启动时自动执行。存量库使用 MySQL 8 和 InnoDB，升级前先备份。

### 从按文章分组的版本升级

1. 在 Agent 库执行[独立工作区迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-independent-workspaces.sql)。脚本创建工作区表、文章引用表，为会话添加可空的分组字段、索引和外键，可重复执行。
2. 依次更新 Article、Agent 和博客前端。文章服务的 ID 列表现在用于限定查询范围，三端需配套更新。两服务的 `authentication.internal-secret` 保持一致。
3. 核对旧对话可从「最近对话」打开，旧文章可在「我的文章」中找到。迁移不会按文章生成工作区，也不会重写对话原有的稿件和计划。再验证新建空工作区、移入和移出对话、添加和移除文章、删除工作区、跨作者拒绝和跨对话版本冲突。

### 从更早的版本升级

如果旧库还没有文章和工作稿的对应关系，先核对以下基础迁移，再执行独立工作区迁移。

1. 确认已经应用[文章身份](../chat-book-cloud-article/src/main/resources/db/migrate-workspace-article-identity.sql)、版本、治理、[写作计划](../chat-book-cloud-agent/src/main/resources/db/migrate-agent-plan-document.sql)及会话相关的基础迁移。已存在的列和索引无需重复添加。
2. 若历史文章缺少工作稿，在文章库用支持 `DELIMITER` 的客户端执行[旧文章初始化](../chat-book-cloud-article/src/main/resources/db/migrate-legacy-article-workspaces.sql)。账号需要创建、执行和删除存储过程的权限。脚本仅为可确认归属的文章创建初始版本，保留原始 HTML 或 Markdown 和发布时间。
3. 具备两个库访问权限的迁移账号执行[会话稿件标识迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-agent-article-workspaces.sql)。脚本按同一实例上的 `chat_book_article` 和 `chat_book_agent` 编写。分库部署需先在迁移环境准备作者、文章和工作稿的对应关系。仅补齐可验证的缺失 ID，末尾列出仍缺失或冲突的记录供核对。不要按标题或相近时间合并。
