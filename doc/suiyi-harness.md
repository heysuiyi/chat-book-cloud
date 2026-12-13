# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前依赖为正式版 `online.putl:suiyi-harness:0.2.0`，对应源码标签 `v0.2.0`（`faf6b7b`）。此版本与 0.1 系列不兼容。升级时需要重新编译 Agent。已配置 Nexus 的环境可直接执行 `mvn -pl chat-book-cloud-agent -am clean verify`。同时开发两仓时使用下方校验脚本。

`Harness.builder()` 负责组装模型、工作区和轮次限制，`Harness.run(task)` 为单次任务打开并关闭临时会话。工具权限由角色和当前工作区视图共同限定。旧版的独立动作循环、评审循环和工具目录已移除。

## 运行时的分工

| 入口 | 实现方式 | 业务约束 |
| --- | --- | --- |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/resource/ProjectReadLoop.java) | 用 `Decision.Use` 请求只读工具，`HarnessRuntime.Stage` 验收最终请求中的正文证据 | 最多 4 次决策。路径、版本、起止偏移共同决定调用 ID。只有明确结束且存在非空白摘录才算完成 |
| [资料读取](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/resource/ProjectResourceReader.java) | TextSnapshot 固定输入、校验指纹、按目录返回规则引用 | 只访问提交的项目快照，取证单次最多 4000 个 UTF-16 单元。保留文件类型、项目 ID 和 HTTP 状态 |
| [流式聊天](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/StreamingChatLoop.java) | `Communication` 分发模型正文和读稿进度，`TextEvidence` 记录版本与范围 | 最多 2 次请求，读稿最多一次，正文上限 12000 个 UTF-16 单元。复用渠道、分开流式预览，按原规则汇总用量并保留末轮窗口 |
| [整篇首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingAgentRuntime.java) | StreamingModelClient 运行一轮，向原有工件预览转发 JSON 增量 | 同步首稿保持非流式。按节首稿继续在单节验收后输出，沿用原有检查点和保存流程 |
| [复杂改写](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/DraftRewriteLoop.java) | Chat Book 通过 `DraftRewriteTurn` 组织生成、预检、独立评审和返工 | 最多尝试 2 次，原稿和版本固定。标题与正文预检失败时仅反馈问题，评审拒绝时同时回传候选 |
| [工作台工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolRegistry.java) | 业务注册表按名称排序，目录与执行共享每项工具的可用性条件 | 按当前计划、文章和草稿状态筛选。需要审批的工具不开放给 Harness 直接执行，写入前仍需归属、审批与版本校验 |

ModelTaskExecutor 和 ModelTaskGateway 继续生成真实模型请求，保留现有决策 DTO、调度错误和取消异常。Chat Book 负责记事本、会话窗口、提示词和存储。资料内的 AGENTS.md、CLAUDE.md 只作为规则引用，不向宿主文件系统取文件，也不自动升级为可信指令。生成资料指纹时如果正文或适用规则含未配对的代理项，服务会报告无效 Unicode，截取范围错误另行提示。

## 流式请求与终止

[WritingStream](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingStream.java) 将取消信号和进度回调绑定到本次请求。[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/HarnessRun.java) 保留调度和读取异常，避免把失败当成正常结束或自动重试。Harness 上下文仅装配任务、工具声明和有界摘录，模型渠道仍按原有规则构造完整请求并计量。

- [聊天解码器](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ChatPreviewDecoder.java) 按模型调用隔离，提取预览标签、顶层 `content` 或普通文本。工具参数和内部回执不进入正文增量。完整回复到达后，保留原有的空正文及短前缀回填规则。
- 只有关联稿件的会话才注册 `read_current_draft`。工作区在执行前复核当前会话对象的稿件 ID，服务只读取经过归属检查的稿件，进度通过 `message.activity` 发送。读稿后禁用工具，续轮发送前再核对绑定、版本和已选正文范围。重复请求读稿时返回提示。显式 `read_article_draft` 和写操作仍需工作台审批。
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
