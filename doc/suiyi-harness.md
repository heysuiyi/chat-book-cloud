# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前依赖为正式版 `online.putl:suiyi-harness:0.2.0`，对应源码标签 `v0.2.0`（`faf6b7b`）。此版本与 0.1 系列不兼容。升级时需要重新编译 Agent。已配置 Nexus 的环境可直接执行 `mvn -pl chat-book-cloud-agent -am clean verify`。同时开发两仓时使用下方校验脚本。

`Harness.builder()` 组装模型、工作区和轮次限制。[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/HarnessRun.java) 用 `Harness.open(inputs)` 为当前请求绑定输入，在 `session.run(task)` 完成、取消或异常退出时关闭会话。模型渠道和业务存储保持原有接口。

## 运行时的分工

| 入口 | Harness 负责 | Chat Book 负责 |
| --- | --- | --- |
| [工作台聊天](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/StreamingChatLoop.java) | 工作区按轮次给出指令、状态、工具和观察。通过 `Decision.Use` 执行读稿或发起审批，`Decision.Ask` 等待补充信息或确认 | 组装历史和记事本，转换模型的结构化回复，发送界面事件并保存消息 |
| [工作台工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingWorkspace.java) | `WorkspaceContext.tool` 注册工具。当前视图按资源状态禁用操作并绑定目标，运行时复核授权、处理重复调用 | [WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/WritingTool.java) 定义 15 项审批操作的协议名称、说明和可用条件。审批服务冻结参数，确认时重新核对归属及版本 |
| [编辑器](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/editor/EditorAssistRun.java) | `Role` 只在替换选区时开放 `precise_edit_draft`。工具要求原文和替换文本两个字符串参数 | 比对包含首尾空白的完整选区，返回替换预览。整稿和聊天模式不开放选区工具 |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/resource/ProjectReadLoop.java) | `TextSnapshot` 固定输入，`ReadHistory` 核对当前角色的版本和读取区间，`CompletionChecks.shows` 验收最终请求中的证据 | 仅接受提交的项目快照，保留项目 ID、文件类型和规则引用。最多 4 次决策，单次读取上限 4000 个 UTF-16 单元 |
| [改写](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/DraftRewriteLoop.java) 和 [按节首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) | [DraftReviewStages](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/DraftReviewStages.java) 用作者和评审两个阶段交接标题、摘要、正文。作者须发布非空标题和正文，评审只有读取权限 | 格式预检、事实核对、问题反馈和最多两次尝试。通过后才保存检查点。旧检查点由宿主提供候选，仅重新评审 |
| [单轮任务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingTask.java) | 一轮、无工具，统一处理角色指令、增量、取消和阶段验收 | 整篇首稿、单次润色、项目候选、文章及记事本摘要、证据审查、事实标注、文章问答分别提供输入和结果校验 |

[ModelTaskExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTaskExecutor.java) 和 [ModelTaskGateway](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/ModelTaskGateway.java) 继续构造真实渠道请求和解析业务结果。每次模型调用只进入所属流程的 Harness 运行，渠道层不再开启额外的循环。上传资料中的 `AGENTS.md` 和 `CLAUDE.md` 只产生规则引用，不读取宿主文件，也不提升为可信指令。

## 0.2.0 接入时需要适配的地方

- **异步审批**　`Communication.approve` 在当前调用内返回决定。工作台确认可能跨 HTTP 请求或进程，因此聊天工具只创建 Redis 审批记录。下一步由本地策略消费工具回执并返回 `NEEDS_INPUT`，不会再次请求模型。用户确认后由 [ToolExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolExecutor.java) 执行，保留删除二次确认、原子抢占、过期和回执恢复。
- **工具参数**　`Tool.Spec` 的参数都是必填字符串。编辑器选区直接使用两个原生参数。工作台操作含可选字段、证据列表和长计划，服务端只在本次运行内绑定一份 `DraftToolCall`。工具回执只含等待或拒绝状态，审批 ID 与原始参数不进入下一轮模型输入。
- **阶段交接**　Harness 在一次运行内按角色共享字符串成果。评审前用 `checkedArtifact` 核对三个字段，评审结束后确认内容没有被修改。返工开启新运行，按业务规则带入上一轮反馈。普通改写格式无效时只反馈问题，按节首稿允许带着有问题的候选修复。
- **上下文预算**　聊天使用 16384 个 UTF-16 单元装配工具、状态和摘录。长稿交接与编辑器本地回执需要完整原文，因此显式放宽这两处的字符预算。Harness 的字符数不能替代渠道的实际 token 窗口和计量。
- **错误语义**　运行时将渠道及工具异常转换为状态。[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/HarnessRun.java) 在请求内保留原始业务异常，单独处理取消和输出失败，防止自动重试及泄露底层回调错误。

## 流式请求与终止

[WritingStream](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingStream.java) 将取消信号和进度回调绑定到本次请求。聊天最多两次真实模型调用，共用同一条渠道，合并用量并保留末轮窗口。读稿后发起审批时最多有三步 Harness 决策，最后一步只处理回执。

- [聊天解码器](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ChatPreviewDecoder.java) 按模型调用隔离，提取预览标签、顶层 `content` 或普通文本。工具参数和内部回执不进入正文增量。完整回复到达后，保留原有的空正文及短前缀回填规则。
- 只有关联稿件的会话才注册 `read_current_draft`。工作区在执行前复核当前会话对象的稿件 ID，服务只读取经过归属检查的稿件正文前 12000 个 UTF-16 单元，进度通过 `message.activity` 发送。读稿后禁用工具，续轮发送前再核对绑定、版本和已选正文范围。重复请求读稿时返回提示。显式 `read_article_draft` 和写操作仍需工作台审批。
- OpenAI Responses 要求 `response.completed`，Anthropic 与 MiniMax 要求 `message_stop`，DeepSeek 要求 `[DONE]`，Gemini 支持 `STOP` 或兼容网关的 `[DONE]`。渠道明确报告截断、提前断流、取消或输出交付失败时，停止后续派发，不用部分预览保存助手消息或首稿。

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
