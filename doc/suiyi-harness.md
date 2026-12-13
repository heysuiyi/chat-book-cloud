# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前依赖为正式版 `online.putl:suiyi-harness:0.2.0`，对应源码标签 `v0.2.0`（`faf6b7b`）。此版本与 0.1 系列不兼容。升级时需要重新编译 Agent。已配置 Nexus 的环境可直接执行 `mvn -pl chat-book-cloud-agent -am clean verify`。同时开发两仓时使用下方校验脚本。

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
    I -->|本地回执| H
    H --> J[交付完成事件或同步结果]
    I -->|后续请求确认| K[ToolExecutor 复核并执行]
    K --> L[计划、首稿、修订或文章状态]
```

1. [ChatDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/ChatDelivery.java) 处理同步回复和流式事件。[ActiveStreams](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/ActiveStreams.java) 按用户、会话和任务类型管理 WebSocket 请求，处理本地和跨实例取消。[ChatConversation](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatConversation.java) 取得会话归属，[ConversationTurns](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ConversationTurns.java) 管理尾轮替换及失败回退，[ChatTranscript](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatTranscript.java) 保存和加载实际进入模型的对话历史。
2. [ChatAgent](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ChatAgent.java) 为每条消息创建独立工作区。同一条消息最多请求模型两次，共用首次选中的渠道。[WritingWorkspace](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java) 只暴露当前可用的操作。[WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingTool.java) 统一定义 15 项审批操作的名称、说明和资源条件。
3. 只有已关联稿件的会话才注册内部只读工具 `read_current_draft`。预检快照可复用，读取前后校验会话绑定，续答前复核 Harness 选入的版本和范围。摘录最多 12,000 个 UTF-16 代码单元，截断保留完整字符。显式展示稿件的 `read_article_draft` 仍需审批。
4. [ToolExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolExecutor.java) 创建审批，[ApprovalArguments](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ApprovalArguments.java) 冻结服务端参数。首稿单独冻结写作素材和计划版本。工作区消费本地回执后通过 `Decision.Ask` 等待用户，审批号和私有参数不会回送给模型。用户确认时复核权限和版本，保留 Redis 原子抢占、删除二次确认与指定操作的回执恢复。
5. [ChatProgress](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatProgress.java) 分离预览、活动和最终正文。[ChatNotebook](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatNotebook.java) 只在交互回答或模型要求更新时刷新摘要。[ChatMetrics](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatMetrics.java) 记录读稿耗时及模型调用次数，客户端仅接收公开消息、上下文用量和预览回填标记。

## 其他写作流程

| 入口 | 如何执行 | 完成条件 |
| --- | --- | --- |
| [首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) | 冻结已批准的素材或已确认的计划。[ManuscriptWriter](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/ManuscriptWriter.java) 调用一次生成任务，[SectionalFirstDraft](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) 逐节生成和评审。[DraftDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/websocket/draft/DraftDelivery.java) 发布进度 | 保存前在会话锁内核对计划。已完成的小节可恢复，缺节或预览失败时不提交整篇 |
| [改稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRevisionService.java) | [DraftCandidates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftCandidates.java) 选择单次润色或 [改写循环](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRewriteLoop.java)。改写和按节生成共用 [DraftReviewStages](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/DraftReviewStages.java) | 作者发布标题、摘要和正文，评审只读已发布副本。验收失败时带问题重试，最多两次，采用时由 Article 复核基准版本 |
| [编辑器](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/editor/EditorAssistService.java) | 只有替换选区才进入 [SelectionEdit](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/SelectionEdit.java)。编辑角色只可调用 `precise_edit_draft`。整稿和聊天直接调用模型 | 比对包含首尾空白的完整原文，生成替换预览，交由作者决定是否采用 |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectReadLoop.java) | [ProjectResourceReader](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectResourceReader.java) 仅打开作者提交的快照。最多 4 次决策，每次读取最多 4,000 个 UTF-16 单元 | `ReadHistory` 核对角色、版本和范围，`CompletionChecks.shows` 要求完成时仍能看到证据。上传的规则文件只产生引用 |
| [记事本摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/NotebookSummaryTask.java)、[文章摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ArticleSummaryTask.java)、[证据审查](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftEvidenceReviewTask.java)、[事实标注](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftFactProposalTask.java)、[文章答疑](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/CommentReadingTask.java) | 各自构造专用输入，直接交给模型执行器 | 业务调用方校验结构化结果、出处和保存条件 |

## 流式输出和异常

[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/HarnessRun.java) 负责打开和关闭会话，传递取消信号并保留原始业务异常。读稿后再申请操作最多需要三步 Harness 决策，最后一步只消费回执。工作台字符预算为 16,384 个 UTF-16 单元，长稿评审和编辑器本地交接需要完整原文。最终的 token 限额与用量由模型渠道处理。

[ChatPreviewDecoder](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ChatPreviewDecoder.java) 为每次模型调用独立解码预览标签、顶层 `content` 或普通文本。工具参数和回执不进入正文增量。渠道报告截断、提前断流、取消或输出交付失败时，停止后续派发，禁止将部分预览写成完整回复或首稿。

跨请求审批、私有结构化参数、类型化结果、异常语义及最终上下文预算的复现与验收条件记录在 suiyi-harness 仓库的 `docs/integration-feedback/chat-book-cloud.md`。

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

1. 受信主机在 Maven `settings.xml` 中配置可读的 Nexus 聚合仓库 `maven-public` 或包含 0.2.0 的正式版仓库。局域网构建脚本读取构建机的 `cache/maven/lan-settings.xml`。凭证不进入 POM。
2. 托管 CI 的仓库变量已从 `SUIYI_SNAPSHOT_URL` 改为 `SUIYI_RELEASE_URL`。将新变量设为运行器可访问且允许向 PR 提供制品的只读 HTTPS 地址。原地址若只提供快照，请换成正式版或聚合仓库地址。[CI 配置](../.github/suiyi-releases.xml) 仅解析正式版并严格验证文件摘要。未设置新变量时沿用原 Maven 配置，全新运行器仍需有可用的制品来源。
3. 仅限内网访问的 Nexus 需要另行提供受信构建通道。不要在地址中放密钥，也不要把内网写权限、发布令牌或私有凭证传给不受信的 PR。
