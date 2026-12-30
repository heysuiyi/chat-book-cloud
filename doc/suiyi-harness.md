# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前依赖为正式版 `online.putl:suiyi-harness:0.3.1`，对应 [v0.3.1 发布说明](https://github.com/heysuiyi/suiyi-harness/blob/v0.3.1/docs/release-0.3.1.md) 和源码提交 `f845bfe`。已配置 Nexus 的环境可直接执行 `mvn -pl chat-book-cloud-agent -am clean verify`。同时开发两仓时使用下方校验脚本。

## 从请求到结果

[ModelTaskExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTaskExecutor.java) 执行一次模型调用，负责选渠道、排队、计量和解析。每个 [ModelTask](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTask.java) 声明自己的输入与结果。需要多轮决策、工具授权、证据核验或角色交接时，由 `harness` 包组装 suiyi-harness。只有这个包引用 `online.putl.harness`。

```mermaid
flowchart TD
    A[HTTP / SSE / WebSocket] --> B[ChatDelivery]
    B --> C[ChatConversation]
    C --> D[锁定会话轮次、取历史、预检资源]
    D --> E[ChatAgent + WritingWorkspace]
    E --> F[DiscussionChatTask]
    F -->|请求一次内部读稿| G[核对绑定和版本、截取正文]
    G --> F
    F -->|文本或追问| H[保存回复、按需更新记事本]
    F -->|申请操作| I[冻结参数、创建审批]
    I -->|暂停并交回审批引用| H
    H --> J[交付完成事件或同步结果]
    I -->|后续请求确认| K[ToolExecutor 复核并执行]
    K --> L[计划、首稿、修订或文章状态]
```

1. [ChatDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/ChatDelivery.java) 处理同步回复和流式事件。[ActiveStreams](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/ActiveStreams.java) 按用户、会话和任务类型管理 WebSocket 请求，处理本地和跨实例取消。[ChatConversation](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatConversation.java) 取得会话归属，[ConversationTurns](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ConversationTurns.java) 管理尾轮替换及失败回退，[ChatTranscript](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatTranscript.java) 保存和加载实际进入模型的对话历史。
2. [ChatAgent](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ChatAgent.java) 为每条消息创建一次执行上下文。同一条消息最多请求模型两次，共用首次选中的渠道。[WritingWorkspace](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java) 根据[当前对话所属文章](article-workspaces.md)和计划注册本轮工具。[WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingTool.java) 统一定义 15 项审批操作的名称、说明和资源条件。
3. 只有已关联稿件的会话才注册内部只读工具 `read_current_draft`。预检快照可复用，读取前后校验会话绑定，续答前复核 Harness 选入的版本和范围。摘录最多 12,000 个 UTF-16 代码单元，截断保留完整字符。显式展示稿件的 `read_article_draft` 仍需审批。
4. [ToolExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolExecutor.java) 创建审批，[ApprovalArguments](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ApprovalArguments.java) 冻结服务端参数。首稿单独冻结写作素材和计划版本。`Decision.Use.withInput` 把结构化参数交给 `Tool.bound`，公开参数保持为空。工具通过 `Tool.Result.pause` 直接暂停，宿主核对 `pauseReference`、提案与会话绑定。审批号和私有参数不会回送给模型。普通追问使用 `Decision.Ask`。用户确认时复核权限和版本，保留 Redis 原子抢占、删除二次确认与指定操作的回执恢复。
5. [ChatProgress](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatProgress.java) 分离预览、活动和最终正文。[ChatNotebook](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatNotebook.java) 只在交互回答或模型要求更新时刷新摘要。[ChatMetrics](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatMetrics.java) 记录读稿耗时及模型调用次数，客户端仅接收公开消息、上下文用量和预览回填标记。

## 其他写作流程

| 入口 | 如何执行 | 完成条件 |
| --- | --- | --- |
| [首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) | 冻结已批准的素材或已确认的计划。[ManuscriptWriter](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/ManuscriptWriter.java) 调用一次生成任务，[SectionalFirstDraft](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) 逐节生成和评审。[DraftDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/websocket/draft/DraftDelivery.java) 发布进度 | 保存前在会话锁内核对计划。已完成的小节可恢复，缺节或预览失败时不提交整篇 |
| [改稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRevisionService.java) | [DraftCandidates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftCandidates.java) 选择单次润色或 [改写循环](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRewriteLoop.java)。改写和按节生成共用 [DraftReviewStages](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/DraftReviewStages.java) | 作者发布标题、摘要和正文，评审只读已发布副本。验收通过后用 `withValue` 交付候选稿。验收失败时带问题重试，最多两次，采用时由 Article 复核基准版本 |
| [文章画布](../chat-book-ui-blog/src/views/creator/components/agent/DraftCanvas.vue) | 右侧编辑与对话共用文章工作区，通过对话提出 `precise_edit_draft` 等工具操作 | [稿件工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DraftTools.java) 核对已保存版本与原文，按批准的内容执行 |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectReadLoop.java) | [ProjectResourceReader](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectResourceReader.java) 仅打开作者提交的快照。每轮可读取最多 3 处，每处最多 4,000 个 UTF-16 代码单元 | `ReadHistory` 核对角色、版本和范围，`CompletionChecks.shows` 要求完成时仍能看到证据。上传的规则文件只产生引用 |
| [记事本摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/NotebookSummaryTask.java)、[文章摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ArticleSummaryTask.java)、[证据审查](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftEvidenceReviewTask.java)、[事实标注](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftFactProposalTask.java)、[文章答疑](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/CommentReadingTask.java) | 各自构造专用输入，直接交给模型执行器 | 业务调用方校验结构化结果、出处和保存条件 |

## 取证和审批的执行规则

只有项目快照的 `read_project` 开启批量调用。一次任务最多 4 轮决策、4 次读取，同时最多执行 2 次读取。[取证任务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ProjectReadDecisionTask.java) 接受单个 `read` 或非空 `reads` 数组。多个选区通过 `Decision.Batch` 传入，各自的路径、版本和区间使用私有参数。下一轮按 `Observation.turn()` 和调用 ID 关联结果，保持请求顺序。需要新版本或游标的续读另起一轮。

例如，比较三份已知资料时，第一轮可一次读取三处，第二轮核对证据后结束。重复选区和超额批次都不会派发。取证完成后，生成和审稿共用有序摘录。审稿指纹仍按来源 ID 排序计算。

对话中的内部读稿、联网检索和审批仍各自独占一轮。稿件审批前，服务端将预检或读稿时的稿件 ID、版本号与最新绑定结果核对。更新计划时也要校验已读取的计划版本。确认尚未创建审批且版本不符时返回 `Tool.Result.conflict`，结束本次对话操作并提示作者重新读取。实际写入仍由业务服务校验版本，提交结果未知时沿用原有回执核对流程。

## 流式输出和异常

[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/HarnessRun.java) 打开和关闭会话，优先处理取消。工具流程启用 `stopOnToolFailure()`。宿主根据 `RunResult.failure()` 的来源恢复模型和工具的业务异常，对输出和运行时异常只返回通用提示。读稿后申请审批最多两轮决策。回复通过 `value` 交付，每次调用的用量随 `metadata` 汇总，上下文窗口和缓存取最后一次回执。

工作台用 16,384 个 UTF-16 代码单元选取上下文。聊天每轮在模型调用前由 `requestBudget` 检查组装后的请求。[RequestBudget](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/request/RequestBudget.java) 估算包含模板、工具说明、历史、稿件和 JSON 转义的输入，按模型上限和任务配置预留输出。自动选模先按可用输入空间最大的候选预检，排队后按实际渠道复核。首轮可跳过窗口不足的候选，读稿续答沿用原渠道。超限返回 `MODEL_CONTEXT_LIMIT`，不裁剪证据。估算值可能与厂商分词结果不同，计量仍取渠道回执。

[ChatPreviewDecoder](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ChatPreviewDecoder.java) 为每次模型调用独立解码预览标签、顶层 `content` 或普通文本。工具参数和回执不进入正文增量。渠道报告截断、提前断流、取消或输出交付失败时，停止后续派发，禁止将部分预览写成完整回复或首稿。

批量取证、版本变化及审批流程的回归用例见 [ProjectReadLoopTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/harness/ProjectReadLoopTest.java)、[ProjectArticleCandidateTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/draft/ProjectArticleCandidateTest.java) 和 [ToolExecutorTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/tool/ToolExecutorTest.java)。

## 创作 WebSocket 的投递与恢复

网页通过 `/api/agent/ws` 建立连接。网关完成认证后，[WebSocketHandler](../chat-book-cloud-framework/chat-book-cloud-websocket/src/main/java/fun/amireux/chat/book/framework/websocket/server/WebSocketHandler.java) 从服务端会话构造 `SocketPeer(userId, connectionId)`。请求中的会话编号 `sessionId` 指创作对话，和 WebSocket 连接编号各自独立。

- 心跳、对话增量、首稿、失败和停止确认用 `sendToSession` 投递给原连接。传输或写入失败时只关闭出错的连接，不会改投另一个页面。已保存的审批状态和私聊消息通过 `sendToUserSessions` 同步。
- 每个聊天和首稿命令都带 `data.sessionId` 和 `data.requestId`。同一对话在另一个页面发起新聊天时，正在运行的请求受到保护。不同对话、聊天和首稿可以分别恢复。
- [SocketService](../chat-book-ui-blog/src/utils/websocket.js) 每次握手重新读取登录令牌。每 20 秒发一次心跳，发出后 10 秒内没有收到任何数据就断开重连。重试间隔从约 1 秒开始指数增长，加入随机延迟，上限 15 秒。自动尝试 10 次后仍可由网络恢复或用户发送触发。重连不会自动重发提问、审批、生成和停止命令。

[Agent 工作台](../chat-book-ui-blog/src/store/agentStudio.js) 重连时为每个未完成的请求发送 `run.resume`，例如 `{"type":"run.resume","data":{"kind":"chat","sessionId":37,"requestId":"assistant-example"}}`。首稿用 `kind: "draft"`。服务端用当前账号、任务类型、会话和原请求编号查找任务，返回 `run.state`。

| 观察到的状态 | 工作台行为 |
| --- | --- |
| 首次等待超过 12 秒、业务进度停顿 45 秒，或停止等待 8 秒 | 查询原任务状态，心跳不延长业务等待时间 |
| `active=true` | 任务继续向当前连接发送进度。恢复后的聊天完成事件包含已保存的全文，补齐断线时漏掉的文字。停止未生效时允许再次停止 |
| `active=false`、查询 8 秒无响应、断线 20 秒或连续 330 秒没有业务进度 | 从会话详情核对已保存结果。聊天用可选的 `requestId` 查询 `recoveredMessageId`，同名问题各自匹配。恢复首稿时保留用户在画布中尚未保存的修改 |
| 读取历史失败或 10 秒未返回 | 结束本地等待，提示检查历史记录。保留输入和本地预览，避免自动重复提交 |

重连后正在核对状态时，如果用户点击停止，工作台会等到确认任务仍在运行后再发送停止命令。若任务已经结束，直接恢复已保存的结果。

运行登记保存在 Agent 实例内。重连到其他实例或服务重启后，只能从持久化历史恢复已保存的结果。多实例部署若需要继续接收同一轮增量，应将重连路由到原实例。上线时先更新使用 WebSocket 框架的服务，再更新博客前端。请求关联信息复用消息的 JSON 字段，无需数据库迁移。

回归测试见 [AgentSocketFlowTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/api/AgentSocketFlowTest.java)、[连接测试](../chat-book-ui-blog/src/utils/websocket.spec.js) 和 [工作台测试](../chat-book-ui-blog/src/store/agentStudio.spec.js)。

## 在本机同时校验两个项目

默认两个仓库位于同一父目录。在 Chat Book 根目录执行以下命令。已验证的环境为 JDK 21（编译目标 Java 17）、Maven 3.9.11 和 PowerShell 7。

```powershell
./scripts/verify-harness.ps1
# 指定其他检出位置，以及已缓存依赖的 Maven 配置
./scripts/verify-harness.ps1 -HarnessPath ../suiyi-harness -Settings "$HOME/.m2/settings.xml" -Offline
```

脚本检查 Maven 坐标，运行 Harness 的 `clean install`，再运行 Chat Book 的 `-pl chat-book-cloud-agent -am clean verify`。Spring Boot 包中必须只有一个 Harness JAR，其文件名和 SHA-256 都必须与本次构建一致。

脚本通过 Maven 的 `maven.repo.local.head` 将本次安装写入 `build/harness-repository`，同时复用原有本地缓存。这样源码联调不会覆盖默认仓库里的同版正式包，也不会向 Nexus 发布。使用不支持该选项的旧版 Maven 时请先升级 Maven，以免安装到默认仓库。

Agent 模块在每次 `package` 时重新生成应用 JAR。源码联调和正式构建使用同一版本号时，Spring Boot 会重新装配当前解析到的依赖，避免沿用上一次打包的内容。

外部服务测试按环境变量启用。请使用独立测试实例。Redis 监听回环地址，设置 AGENT_TEST_REDIS_PORT。MySQL 先在空实例上导入 [create.sql](../chat-book-cloud-agent/src/main/resources/db/create.sql)，再设置 WRITING_CHECKPOINT_MYSQL_URL、WRITING_CHECKPOINT_MYSQL_USER 和 WRITING_CHECKPOINT_MYSQL_PASSWORD，连接该脚本创建的 chat_book_agent 数据库。未设置时部分集成测试会跳过。

## Nexus 与 CI

1. 受信主机在 Maven `settings.xml` 中配置可读的 Nexus 聚合仓库 `maven-public` 或包含 0.3.1 的正式版仓库。局域网构建脚本读取构建机的 `cache/maven/lan-settings.xml`。凭证不进入 POM。
2. 托管 CI 的仓库变量已从 `SUIYI_SNAPSHOT_URL` 改为 `SUIYI_RELEASE_URL`。将新变量设为运行器可访问且允许向 PR 提供制品的只读 HTTPS 地址。原地址若只提供快照，请换成正式版或聚合仓库地址。[CI 配置](../.github/suiyi-releases.xml) 仅解析正式版并严格验证文件摘要。未设置新变量时沿用原 Maven 配置，全新运行器仍需有可用的制品来源。
3. 仅限内网访问的 Nexus 需要另行提供受信构建通道。不要在地址中放密钥，也不要把内网写权限、发布令牌或私有凭证传给不受信的 PR。
