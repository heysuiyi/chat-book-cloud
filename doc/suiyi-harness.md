# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

## 运行时的分工

| 入口 | 复用的能力 | 由业务保持的约束 |
| --- | --- | --- |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/resource/ProjectReadLoop.java) | ActionLoop 管理剩余决策次数、历史观察和重复动作 | 最多 4 次决策。路径、版本、起止偏移共同决定是否重复。只有明确结束且存在非空摘录才算完成 |
| [资料读取](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/resource/ProjectResourceReader.java) | TextSnapshot 固定输入、校验指纹、按目录返回规则引用 | 只访问提交的项目快照，取证单次最多 4000 个 UTF-16 单元。保留文件类型、项目 ID 和 HTTP 状态 |
| [流式聊天](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/WritingAgentRuntime.java) | ActionLoop 驱动一次可选读稿，Excerpt 控制文本边界 | 最多 2 次请求，读稿最多一次，正文上限 12000 个 UTF-16 单元。复用渠道、分开流式预览，按原规则汇总用量并保留末轮窗口 |
| [复杂改写](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/runtime/DraftRewriteLoop.java) | ReviewLoop 生成、预检、独立评审和返工 | 最多尝试 2 次，原稿和版本固定。标题与正文预检失败时仅反馈问题，评审拒绝时同时回传候选 |
| [工具目录](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolRegistry.java) | ToolCatalog 让目录和执行复用可用性条件 | 按当前计划、文章和草稿状态筛选。写入前仍需归属、审批与版本校验 |

这里使用 AgentLoop 底层的类型化 ActionLoop。ModelTaskExecutor 和 ModelTaskGateway 继续生成真实模型请求，保留现有决策 DTO、流式回调、调度错误和取消异常。Chat Book 的记事本、会话窗口、提示词和存储继续由现有服务组装。资料内的 AGENTS.md、CLAUDE.md 只作为规则引用，不向宿主文件系统取文件，也不自动升级为可信指令。

## 在本机同时校验两个项目

默认两个仓库位于同一父目录。使用 JDK 17 兼容的构建环境、Maven 3.9 和 PowerShell 7，在 Chat Book 根目录执行。

```powershell
./scripts/verify-harness.ps1
# 指定其他检出位置，以及已缓存依赖的 Maven 配置
./scripts/verify-harness.ps1 -HarnessPath ../suiyi-harness -Settings "$HOME/.m2/settings.xml" -Offline
```

脚本检查版本，运行 Harness 的 clean install，再运行 Chat Book 的 `-pl chat-book-cloud-agent -am clean verify`，最后比较 Spring Boot 包内的依赖和本次构建产物。脚本会更新本机 Maven 仓库，关闭远程快照更新，不向 Nexus 发布。仅需消费已发布依赖时运行 `mvn -U -pl chat-book-cloud-agent -am verify` 即可。

外部服务测试按环境变量启用。请使用独立测试实例。Redis 监听回环地址，设置 AGENT_TEST_REDIS_PORT。MySQL 先在空实例上导入 [create.sql](../chat-book-cloud-agent/src/main/resources/db/create.sql)，再设置 WRITING_CHECKPOINT_MYSQL_URL、WRITING_CHECKPOINT_MYSQL_USER 和 WRITING_CHECKPOINT_MYSQL_PASSWORD，连接该脚本创建的 chat_book_agent 数据库。未设置时部分集成测试会跳过。

## Nexus 与 CI

1. 由库维护者将包含上述组件的当前快照发布到 Nexus。若仍使用相同的 SNAPSHOT 版本，消费端需要刷新本地缓存。正式发布时同步更新 BOM 和库版本。
2. 受信主机在 Maven settings.xml 中配置启用 snapshots 的只读仓库及匹配的 server ID。局域网构建脚本读取构建机的 cache/maven/lan-settings.xml。凭证不进入 POM。
3. 托管 CI 可以将 GitHub Actions 仓库变量 SUIYI_SNAPSHOT_URL 设为运行器能访问且允许向 PR 提供制品的只读 HTTPS 地址。该变量启用[快照配置](../.github/suiyi-snapshots.xml)，仅解析快照并严格验证文件摘要。不要在地址中放密钥。未设置变量时沿用原 Maven 配置；全新运行器如果没有可用的制品来源将无法解析此依赖。
4. 仅限内网访问的 Nexus 需要另行提供受信构建通道。不要把内网写权限、发布令牌或私有凭证传给不受信的 PR。
