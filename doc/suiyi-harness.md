# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前使用正式版 `online.putl:suiyi-harness:0.4.2`，对应 [v0.4.2](https://github.com/heysuiyi/suiyi-harness/tree/v0.4.2) 和提交 `1df3f08`。本次迁移依据 [0.4.2 的审批设计，尤其是第 9.2 节](https://github.com/heysuiyi/suiyi-harness/blob/v0.4.2/docs/design-0.4.2.md) 和[发布说明](https://github.com/heysuiyi/suiyi-harness/blob/v0.4.2/docs/release-0.4.2.md)。已配置 Nexus 的环境可直接执行 `mvn -pl chat-book-cloud-agent -am clean verify`。

## 从作者的操作看接口

作者在输入框下方选择[写作权限](../chat-book-ui-blog/src/views/creator/components/agent/WritingPermissionPicker.vue)，然后发送「把开头的‘次日’改为‘第二天’」。两种模式都只能操作当前会话允许使用的资源。

| 入口 | 由我确认 `manual`，初始值 | 完全访问 `full-access` |
| --- | --- | --- |
| 讨论稿件、检索公开资料 | 可直接读取内部摘录或检索 | 相同 |
| 精确改稿 | 展示原文、替换内容和稿件版本，确认后再执行 | 直接核对已保存版本与唯一原文，执行后返回新版本 |
| 提交发布审核、下架、删除草稿 | 按原有流程核对，删除还需二次确认 | 开启该权限时明确提示风险，此后直接执行。送审仍要满足文章服务的发布条件 |
| 用项目资料改稿 | 可先用「＋」添加资料，也可以在确认卡中补选 | 先用「＋」添加本次资料，未提供时提示补充，资料不足时保留原稿 |

参照 [Codex 的权限与资源边界](https://learn.chatgpt.com/docs/sandboxing) 和[文件上下文用法](https://learn.chatgpt.com/docs/prompting)，作者可以持续使用同一种权限，文件则随当前输入提供。[Codex 开源输入框](https://github.com/openai/codex/blob/main/codex-rs/tui/src/bottom_pane/chat_composer.rs) 将附件关联到待发送内容。Chat Book 在浏览器中只读取作者选择的文件，权限切换不会授权浏览本地目录。这里使用框架自带的两种模式，无需配置另一位模型审查者。

### 发送消息

登录后调用 `GET /agent/writing-permissions`，从响应的 `data.approvalMode` 取得当前选择。只有主动切换才调用 `PUT /agent/writing-permissions`，例如提交 `{"approvalMode":"full-access"}`。切换成功后，发送消息时带上界面已经确认的选择。

```json
{
  "type": "message.create",
  "data": {
    "sessionId": 101,
    "requestId": "writer-101-42",
    "approvalMode": "full-access",
    "content": "把开头的‘次日’改为‘第二天’。"
  }
}
```

- 点选固定操作时，同一条消息可带 `"requestedTool":"review_draft"`。服务端核对允许的菜单项和稿件状态，省去判断意图的模型调用，工具本身仍可能调用模型。表单、回执和编辑请求不能指定菜单操作。
- 用项目资料改稿时先向 `POST /agent/project-inputs` 提交 `{"sessionId":101,"files":[{"path":"notes.md","text":"项目访谈摘录"}]}`，把返回的 `data.projectInputId` 放在普通消息的 `data` 中。每次最多 20 个文件、合计 100 万个 UTF-16 代码单元，页面还限制总大小为 3 MB。[ProjectInputs](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/ProjectInputs.java) 按用户和会话暂存 10 分钟，原子取走一次。聊天帧只发送引用。人工待批时，所选内容随本次审批快照保存，页面只展示文件名。
- 人工模式返回 `tool_approval`，确认仍走原来的审批接口。直接执行时，`message.activity` 显示进度，`message.completed` 的 `finalMessage.payload.operation` 只带 `tool` 和可选的 `articleId`。界面据此刷新发起操作的对话，保留画布中未保存的修改。拒绝与版本冲突只显示原因，不发送成功操作。

### 选择的持续时间

[WritingPermissions](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingPermissions.java) 按认证账号保存，Redis 键不设置过期时间。新对话、刷新、换设备或重新登录时沿用上次选择，直到作者切换。持久性依赖 Redis 的数据保留策略，键缺失时回到人工确认。先部署后端再更新页面，旧客户端省略 `approvalMode` 时始终走人工确认。原写作偏好接口及历史数据保留，其值不会影响权限。

[页面](../chat-book-ui-blog/src/store/writingPermissions.js) 在进入工作台和窗口重新获得焦点时同步权限。请求中的模式必须与服务端一致。旧页面带着过期选择发送时，请求会被拒绝，刷新权限后由用户重新发送。直接执行还会在派发前复查一次。切回人工确认会阻止尚未通过复查的自动操作，已经提交给业务服务的操作不会因此撤销。旧确认卡仍按原卡处理，卡片回执触发的自动续答沿用人工模式。

## 从请求到结果

业务代码继续调用 [ChatAgent](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ChatAgent.java)。常规对话只需提供当前请求、工作区能力、输出和取消控制。例中 `mode` 已经通过账号校验，`actions` 只绑定当前登录用户与会话。

```java
var question = new ChatAgent.Request(history, summary, selection, mode, request.getRequestedTool());
var turn = agent.respond(question, actions, progress, control);
```

`ChatAgent` 用 `@Agent("writing")` 声明身份，通过 `AgentDefinition.from(ChatAgent.class)` 加载 [AGENT.md](../chat-book-cloud-agent/src/main/resources/agents/writing/AGENT.md)。这份文件规定助手如何判断用户的意图、使用资料和区分操作状态。[discussion-chat-v3.txt](../chat-book-cloud-agent/src/main/resources/prompts/discussion-chat-v3.txt) 定义普通正文与记事本更新的输出方式。表单、读稿与兼容工具协议只在对应分支出现。新会话记录 [PromptTemplates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/constants/PromptTemplates.java) 的 `v3` 版本，已有会话保留原标记，后续调用加载当前模板。旧版预览与回执仍由解析器兼容。

提示词按[OpenAI 的编写建议](https://developers.openai.ac.cn/api/docs/guides/prompt-guidance)先说明交付结果、范围和完成条件，按[Claude 的提示词实践](https://platform.claude.com/docs/zh-CN/build-with-claude/prompt-engineering/claude-prompting-best-practices)区分指令、示例和资料。工作区只提供当前可用的操作示例。稿件、记事本、对话和外部摘录作为用户数据传入，模型输出仍须经过解析、权限和版本校验。

[ModelTaskExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTaskExecutor.java) 负责一次模型调用的渠道选择、排队、计量和解析。对话、项目取证、生成及评审各自组装适合自己的流程。只有 `harness` 包引用 `online.putl.harness`。

```mermaid
flowchart TD
    A[消息或菜单操作] --> B[校验账号权限、会话归属和当前版本]
    B --> C[ChatAgent 打开本次工作区]
    C --> D[本轮可用工具与权限说明]
    D --> E{Harness 执行前决策}
    E -->|内部读稿或检索| F[只读结果]
    F --> D
    E -->|等待确认| G[暂存私有命令并交回引用]
    G --> H[核对 NEEDS_INPUT 与引用后创建确认卡]
    H -->|作者确认| I[核对归属与版本并执行]
    E -->|直接放行| J[重新校验账号权限和请求号]
    J --> I
    I --> K[保存业务结果并刷新对应工作区]
    E -->|拒绝或冲突| L[提示原因并结束]
```

1. [ChatConversation](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatConversation.java) 组织消息、预检和服务端回执。[ConversationTurns](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ConversationTurns.java) 管理请求防重、尾轮替换和失败回退。普通讨论可直接结束，追问使用 `Decision.Ask`。
2. [WritingModules](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingModules.java) 共享模块声明。每次 `open` 都使用独立的 [WritingWorkspace](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java)，只绑定这次会话的目标、读取结果和可用能力。[WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingTool.java) 按计划、稿件、编辑器、文章管理声明 15 个操作。Harness 按轮生成目录、目标和权限说明，提示词无需重复判断审批策略。
3. 用 `standardApprovals()` 注册标准模式，用 `newRun(...).approvalMode(mode)` 为本次运行选择模式。内部读稿和公开检索登记为 `LOW`，文章状态变更为 `HIGH`，其余显式操作为 `NORMAL`。人工模式下内部摘录可直读，显式展示全文的 `read_article_draft` 仍会出现确认卡。摘录最多 12,000 个 UTF-16 代码单元，截断保留完整字符。检索后只能续答。
4. `Decision.Use.withInput` 将结构化参数交给 `Tool.bound`。需要人工确认时，`allowInputHandoff()` 允许 `Communication.deferTools` 在内存暂存单条命令。只有收到 `NEEDS_INPUT`，且引用、目标和版本仍匹配时，[ToolExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolExecutor.java) 才将快照写入 Redis。取消或引用不匹配时不会激活暂存命令。人工确认保留原子抢占、30 分钟审批有效期和支持的回执恢复。
5. 直接放行时，[DirectTools](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DirectTools.java) 与人工流程共用参数绑定和业务执行器。独立操作号用于下游幂等，兼容原有 `approvalId` 字段，不会生成可确认的审批。请求号按用户和会话额外防重 24 小时，审稿结果按同一用户和会话保留 30 分钟供修复使用。`Tool.Result.complete` 直接交付业务回执，读稿再改稿最多两轮决策，无需第三轮模型复述。
6. [ChatProgress](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatProgress.java) 分离预览、活动和最终正文。即使预览与最终结果相同，也会交付服务端操作回执。模型预览不能代替失败原因。若提交后连接中断，先核对会话与稿件状态，客户端不会自动重发写入。

## 其他写作流程

| 入口 | 如何执行 | 完成条件 |
| --- | --- | --- |
| [首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) | 按授权结果冻结素材和计划版本。[ManuscriptWriter](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/ManuscriptWriter.java) 调用一次生成任务，[SectionalFirstDraft](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) 逐节生成和评审。人工确认后由 [DraftDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/websocket/draft/DraftDelivery.java) 发布进度。完全访问在本次对话内生成，显示工具进度，成功后打开画布 | 保存前在会话锁内核对计划。已完成的小节可恢复，缺节或预览失败时不提交整篇 |
| [改稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRevisionService.java) | [DraftCandidates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftCandidates.java) 选择单次润色或 [改写循环](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRewriteLoop.java)。改写和按节生成共用 [DraftReviewStages](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/DraftReviewStages.java) | 作者发布标题、摘要和正文，评审只读已发布副本。验收通过后用 `withValue` 交付候选稿。验收失败时带问题重试，最多两次，采用时由 Article 复核基准版本 |
| [文章画布](../chat-book-ui-blog/src/views/creator/components/agent/DraftCanvas.vue) | 右侧编辑与对话共用文章工作区，通过对话提出 `precise_edit_draft` 等工具操作 | [稿件工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DraftTools.java) 核对已保存版本与原文，按本次授权的内容执行 |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectReadLoop.java) | [ProjectResourceReader](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectResourceReader.java) 仅打开作者提交的快照。每轮可读取最多 3 处，每处最多 4,000 个 UTF-16 代码单元 | `ReadHistory` 核对角色、版本和范围，`CompletionChecks.shows` 要求完成时仍能看到证据。上传的规则文件只产生引用 |
| [记事本摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/NotebookSummaryTask.java)、[文章摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ArticleSummaryTask.java)、[证据审查](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftEvidenceReviewTask.java)、[事实标注](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftFactProposalTask.java)、[文章答疑](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/CommentReadingTask.java) | 各自构造专用输入，直接交给模型执行器 | 业务调用方校验结构化结果、出处和保存条件 |

## 取证和审批的执行规则

只有项目快照的 `read_project` 开启批量调用。一次任务最多 4 轮决策、4 次读取，同时最多执行 2 次读取。剩余决策次数、剩余总读取数和本轮可读数直接取自 Harness 的 `TurnBudget`。[取证任务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ProjectReadDecisionTask.java) 接受单个 `read` 或非空 `reads` 数组。多个选区通过 `Decision.Batch` 传入，各自的路径、版本和区间使用私有参数。下一轮按 `Observation.turn()` 和调用 ID 关联结果，保持请求顺序。需要新版本或游标的续读另起一轮。

例如，比较三份已知资料时，第一轮可一次读取三处，第二轮核对证据后结束。重复选区和超额批次都不会派发。取证完成后，生成和审稿共用有序摘录。审稿指纹仍按来源 ID 排序计算。

对话每轮至多调用一个工具，最多两轮，不自动重试冲突。服务端先将预检或读稿时的稿件 ID 和版本与最新绑定结果核对。更新计划还要校验已读版本。人工模式在创建审批时拒绝冲突，完全访问在工具执行中通过 `Tool.Result.conflict` 结束冲突请求。实际写入仍由业务服务复核版本。一个对话只绑定一篇稿件，批量读取多处资料不会扩大稿件范围。

## 流式输出和异常

[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/HarnessRun.java) 打开和关闭会话，优先处理取消。工具流程启用 `stopOnToolFailure()`。宿主根据 `RunResult.failure()` 的来源恢复模型和工具的业务异常，对输出和运行时异常只返回通用提示。回复通过 `value` 交付，每次调用的用量随 `metadata` 汇总，上下文窗口和缓存取最后一次回执。

工作台用 16,384 个 UTF-16 代码单元选取上下文。聊天每轮在模型调用前由 `requestBudget` 检查组装后的请求。[RequestBudget](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/request/RequestBudget.java) 估算包含模板、工具说明、历史、稿件和 JSON 转义的输入，按模型上限和任务配置预留输出。自动选模先按可用输入空间最大的候选预检，排队后按实际渠道复核。首轮可跳过窗口不足的候选，读稿续答沿用原渠道。超限返回 `MODEL_CONTEXT_LIMIT`，不裁剪证据。估算值可能与厂商分词结果不同，计量仍取渠道回执。

[ChatPreviewDecoder](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ChatPreviewDecoder.java) 为每次模型调用独立解码普通文本、顶层 `content` 和旧版预览标签。工具参数和回执不进入正文增量。渠道报告截断、提前断流、取消或输出交付失败时，停止后续派发，禁止将部分预览写成完整回复或首稿。

### 模型引擎如何选择协议

业务仍用上面的 `agent.respond`。例如作者要求“把第一句改成雨停了”，工作区可先开放内部读稿。取到当前版本后，下一次请求重新生成可用工具列表。模型提交精确修改，手动模式只创建一张审批卡。审批、目标绑定和版本检查始终由原工作区负责。

[ModelTaskExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTaskExecutor.java) 先取得调度许可和最新渠道快照。[ModelFormats](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/provider/ModelFormats.java) 根据适配器能力、渠道 ID 和上游模型 ID 选择格式。发送前检查实际格式的输入预算。原生工具定义超出窗口时可以选用能放下的文本格式，两种格式都放不下时沿用原路由策略。

| 适配器 | 工具传输 | 独立结构化任务 |
|---|---|---|
| [OpenAI Responses](https://developers.openai.com/api/docs/guides/function-calling) | `function_call`，用完成事件核对分片 | [text.format](https://developers.openai.com/api/docs/guides/structured-outputs) |
| [Anthropic Messages](https://platform.claude.com/docs/en/build-with-claude/streaming) | `tool_use`，按内容块合并参数 | [output_config.format](https://platform.claude.com/docs/en/build-with-claude/structured-outputs) |
| [MiniMax Messages](https://platform.minimax.io/docs/api-reference/text-anthropic-api) | 与 Anthropic 共用内容块处理 | 任务提示词与结果解析 |
| [DeepSeek Chat Completions](https://api-docs.deepseek.com/guides/tool_calls) | 按调用索引合并 `tool_calls` | 任务提示词与结果解析 |
| [Gemini](https://ai.google.dev/api/generate-content) | `functionDeclarations` 和 `functionCall` | `responseJsonSchema` |

[ModelStream](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/response/ModelStream.java) 将正文和思考事件分别投递。原生工具参数须符合[本轮定义](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/TaskSchemas.java)，整轮只接受一个调用，收到正常完成事件后才交付。模型正文中的工具示例不能触发原生动作。独立结构化任务和对话工具调用分别选择协议。

渠道在生成前以 HTTP 400 或 422 明确拒绝工具或结构化格式时，引擎在同一渠道、同一调度许可内复核预算并回退一次。OpenAI 兼容渠道若单独拒绝可选的思考摘要，只移除摘要请求，保留工具。节点按渠道、连接版本、端点、上游模型和能力缓存拒绝结果 10 分钟。断流、取消、认证失败、限流、模型输出不合法或已收到模型事件时，不重放本次生成。

如果某个兼容端点会静默忽略参数，可在服务端显式关闭对应能力。下面仅为配置示例，使用实际渠道编号和上游标识。未配置的组合默认按适配器能力协商。

```yaml
agent:
  ai:
    capabilities:
      - channel-id: 42
        upstream-model-id: "example-model"
        native-tools: false
        json-schema: false
```

[NativeModelTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/client/engine/provider/NativeModelTest.java) 通过本地 HTTP 服务验证实际请求编码、SDK、增量、终止条件、回退和审批。实机接入时还需确认该渠道会识别工具参数、返回完整结束信号，并能通过结构校验。

### V3 提示词如何组合

业务代码选择任务并传入业务数据。例如同一份计划可以写整篇，也可以限定为只用项目摘录成稿。模型渠道、模板名、输出结构和示例由任务及引擎处理。

```java
var manuscript = engine.execute(generate, new FirstDraftTask.Manuscript(plan, selection));
var project = engine.execute(generate, new FirstDraftTask.FromEvidence(plan, evidence));
```

上面两行各演示一次独立调用。工作台通过原有首稿或项目流程负责授权、取证和保存。项目没有可用摘录时，取证流程返回资料不足。即使绕过取证直接构造空输入，任务也会在调用模型前拒绝，避免把缺失的事实编进普通首稿。

| 作者在当前会话说的话 | 助手应如何回应 | 可以核对的结果 |
| --- | --- | --- |
| 这段怎么改，先别保存 | 指出具体问题并给一版示例。需要原文时内部只读一次 | 不出现改稿操作，版本不变 |
| 帮我把这段改短 | 目标明确时定位原句并精确替换。若仅指粘贴的文字，则在聊天中给改文 | 关联稿件按当前权限展示差异卡或执行，只有成功回执说明已保存 |
| 再短点 | 上文只讨论示例时继续改示例。示例与稿件指代不明时问清目标 | 不把旧的工作台建议当成授权 |
| 按计划生成首稿 | 已有计划时由服务端冻结版本。找不到指定计划时说明缺口。作者要求直接成稿时，传入明确的写作目标和素材 | 保存计划与生成稿件是独立操作，计划版本来自当前文档 |
| 帮我查一下公开出处 | 仅使用公开关键词检索一次，依据返回的摘要和链接续答 | 无结果或服务不可用时说明缺口。续答不会触发工具、表单或偏好更新 |

**对话。** [WritingWorkspace](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java) 以当前会话状态、可用操作和本轮读取结果构建视图。[DiscussionChatTask](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DiscussionChatTask.java) 选择响应格式，`prepare` 合并 Harness 提供的助手指令、权限与读稿或检索规则。只有本轮允许修改稿件时才提供批量表单示例。读稿后区分全文、部分摘录和无法读取，目标不在摘录内时请作者提供原文。检索续答只保留正文格式。

[ChatToolPrompt](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ChatToolPrompt.java) 从同一份工具定义生成原生参数和兼容目录。原生调用不带兼容目录或调用示例。兼容时用 `agent_final` 包裹唯一对象，内部读稿单独使用 `read_current_draft`。工具菜单和可直接展示的业务回执沿用服务端路径。语义判断由模型完成，真正的读写仍须通过权限、参数和版本检查。

**独立任务。** [模板目录](../chat-book-cloud-agent/src/main/resources/prompts) 存放固定文案。[PromptTemplateLoader](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/prompt/PromptTemplateLoader.java) 只缓存静态资源。任务按输入补充本次范围与示例，[TaskSchemas](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/TaskSchemas.java) 声明模型输出结构。对话、稿件、搜索摘要和项目证据作为数据传递。除 `article_discuss` 外的十个业务任务按下表组合。

| 任务 | 主要模板和条件 | 验收重点 |
| --- | --- | --- |
| `article_generate` | `first-draft`、`first-draft-section`、`first-draft-project` 三选一，共用 `article-output` | 整篇遵循计划，单节只交付指定目标且返工才带修复规则，项目事实须有摘录与出处 |
| `article_optimize` | `draft-polish` 与 `article-output` | 完整返回原稿，局部润色不改指定范围以外的文字 |
| `draft_edit_step` | `draft-rewrite-candidate` 与 `article-output` | 以原稿为事实基准，返工逐项处理上一次问题 |
| `draft_edit_review` | `draft-rewrite-review` | 允许作者要求的删减与重排，只有满足要求且问题列表为空才通过 |
| `draft_evidence_review` | `draft-evidence-review` 加整篇、定点、跨章或单节范围 | 无资料时事实只能标为缺证。引文逐字定位，定点复验须逐字引用修复后的断言，单节另判目标覆盖 |
| `draft_fact_proposal` | `draft-fact-proposal` | 保留作者目录的口径与单位，原文数值不换算，目标、假设和其他负载不算实测 |
| `project_read_decision` | `project-read-decision`，还能读取时加入 `project-read-selection` | 选区示例与剩余额度一致。最后一轮只结束，不能继续读。单项与批量读取互斥 |
| `notebook_summarize` | `notebook-summary` 加讨论或编辑阶段 | 保留有效约束、区分提议和执行。场景、准备度和下一步由 `ChatSceneRouter` 计算 |
| `article_summary` | `article-summary` | 给文章列表写一段保留事实条件的中文摘要，正文未给出的结果不能靠标题推断 |
| `article_reading` | `comment-reading` | 评论区只引用提供的段落编号。证据不足返回空答案与空引用 |

模型渠道的 `Reply OK.` 探活独立于业务任务，不加载作者资料和写作规则。提示词发布版本与业务审查规则、分节检查点版本分别管理。

### 提示词回归验证

- 用 [WorkspacePromptTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/client/task/WorkspacePromptTest.java) 检查原生工具参数和兼容示例是否一致。用 [ChatAgentContractTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/harness/ChatAgentContractTest.java) 检查计划状态、读稿与检索续答。模拟回包可以验证组装和执行路径，真实模型的意图识别和写作质量需要单独验收。
- 用“这句怎么改，先别保存”和“把这句改成口语并保存”对照测试。前者只给建议，后者根据权限给出审批卡或实际执行回执。带有工具示例的说明文字、截断或重复的动作均不应触发写入。
- 检查证据为空、只支持部分结论、口径冲突和单节复验。核对引文能否在来源中定位、编号是否真实、缺证据时能否明确保留疑问。用[任务测试](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/client/task/TaskPromptContractTest.java)检查实际请求和示例解析。
- 实机对比时固定渠道、上游模型、历史长度和并发，分别统计普通回答、读稿续答和记事本更新。记录首字、输出用量、解析失败和超时。日志中的 `afterLastDeltaMs` 从服务端最后一次正文增量计至整轮完成前的统计点，包含后续工具、记事本和持久化耗时。无增量时为 `null`，不包含浏览器显示耗时。结合 `chatModelCalls`、`notebookSummaryCalls` 和 `turnLatencyMs` 判断等待发生在哪里。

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

外部服务测试按环境变量启用。请使用独立测试实例。Redis 监听回环地址，设置 AGENT_TEST_REDIS_PORT。MySQL 先在空实例上导入 [create.sql](../chat-book-cloud-agent/src/main/resources/db/create.sql)，再设置 WRITING_CHECKPOINT_MYSQL_URL、WRITING_CHECKPOINT_MYSQL_USER 和 WRITING_CHECKPOINT_MYSQL_PASSWORD，连接该脚本创建的 chat_book_agent 数据库。本地未设置这些变量时部分集成测试会跳过，CI 会自动准备独立的测试库。

## Nexus 与 CI

1. 受信主机在 Maven `settings.xml` 中配置可读的 Nexus 聚合仓库 `maven-public` 或包含 0.4.2 的正式版仓库。局域网构建脚本读取构建机的 `cache/maven/lan-settings.xml`。凭证不进入 POM。
2. 托管 CI 的仓库变量已从 `SUIYI_SNAPSHOT_URL` 改为 `SUIYI_RELEASE_URL`。将新变量设为运行器可访问且允许向 PR 提供制品的只读 HTTPS 地址。原地址若只提供快照，请换成正式版或聚合仓库地址。[CI 配置](../.github/suiyi-releases.xml) 仅解析正式版并严格验证文件摘要。未设置新变量时沿用原 Maven 配置，全新运行器仍需有可用的制品来源。
3. 仅限内网访问的 Nexus 需要另行提供受信构建通道。不要在地址中放密钥，也不要把内网写权限、发布令牌或私有凭证传给不受信的 PR。
