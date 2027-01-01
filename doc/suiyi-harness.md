# Chat Book 与 suiyi-harness 的接入边界

[项目首页](../README.md) · [创作工作台设计](creation-harness-conversation-design.md) · [双仓校验脚本](../scripts/verify-harness.ps1)

[依赖管理](../chat-book-cloud-dependencies/pom.xml) 声明 `online.putl:suiyi-harness` 和版本号，只有 [Agent 服务](../chat-book-cloud-agent/pom.xml) 直接引入。服务启动无需额外的 Harness 进程。模型渠道、排队、计量、用户授权、持久化及 WebSocket 消息协议仍由 Chat Book 负责。

当前使用正式版 `online.putl:suiyi-harness:0.5.0`，对应 [v0.5.0](https://github.com/heysuiyi/suiyi-harness/tree/v0.5.0) 和提交 `9860eaa`。从 0.4.2 升级需要按[升级指南](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/docs/release-0.5.0.md)重新编译 Agent。已配置 Nexus 的环境可执行 `mvn -pl chat-book-cloud-agent -am clean verify`。现有聊天记录和旧审批卡可以沿用。会话详情新增可选字段 `pendingApproval`。

**升级已有数据库**。先让旧版 Agent 停止接收请求，等待正在运行的任务结束。在 Agent 库执行[会话迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-harness-conversation.sql)，再部署新版 Agent 和博客前端。脚本可重复执行，依赖此前的[尾轮编辑表](../chat-book-cloud-agent/src/main/resources/db/migrate-agent-message-edit.sql)。新库直接使用 [create.sql](../chat-book-cloud-agent/src/main/resources/db/create.sql)。升级期间避免新旧实例同时写同一会话。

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

### 审批后继续

作者要求「把开头改短，再检查标题」。人工模式先显示确认卡。操作完成后，页面在同一会话发送 `message.create`，只用 `toolResultApprovalId` 指定卡片。服务端查验执行结果，继续原任务。检查标题时如果还需保存修改，助手会给出下一张卡。切到完全访问也不能升级先前任务的权限。

待确认时，当前对话暂停新提问、尾轮替换、文章绑定和从回答新建分支。取消后可以发送新消息。确认后等待当前任务续答，其他对话独立使用。首稿等待生成并保存后才续答。授权过期或明确取消时，下一次提交先结清原调用，不向模型报告成功。若操作已完成但续答中断，会话详情中的 `pendingApproval.ready` 为真，点击「操作已完成，继续回复」只请求续答。没有恢复点的旧卡片仍沿用原回执流程。

### 选择的持续时间

[WritingPermissions](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingPermissions.java) 按认证账号保存，Redis 键不设置过期时间。新对话、刷新、换设备或重新登录时沿用上次选择，直到作者切换。持久性依赖 Redis 的数据保留策略，键缺失时回到人工确认。先部署后端再更新页面，旧客户端省略 `approvalMode` 时始终走人工确认。原写作偏好接口及历史数据保留，其值不会影响权限。

[页面](../chat-book-ui-blog/src/store/writingPermissions.js) 在进入工作台和窗口重新获得焦点时同步权限。请求中的模式必须与服务端一致。旧页面带着过期选择发送时，请求会被拒绝，刷新权限后由用户重新发送。直接执行还会在派发前复查一次。切回人工确认会阻止尚未通过复查的自动操作，已经提交给业务服务的操作不会因此撤销。旧确认卡仍按原卡处理，卡片回执触发的自动续答沿用人工模式。

## 从请求到结果

业务代码继续调用 [ChatAgent](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ChatAgent.java)。常规对话只需提供当前请求、工作区能力、输出和取消控制。例中 `mode` 已经通过账号校验，`actions` 只绑定当前登录用户与会话。

```java
var question = new ChatAgent.Request(history, prompt, receipt, summary, selection, mode, request.getRequestedTool());
var turn = agent.respond(question, actions, progress, control);
```

`ChatAgent` 用 `@Agent("writing")` 声明身份，通过 `AgentDefinition.from(ChatAgent.class)` 加载 [AGENT.md](../chat-book-cloud-agent/src/main/resources/agents/writing/AGENT.md)。这份文件规定助手如何判断用户的意图、使用资料和区分操作状态。[discussion-chat-v3.txt](../chat-book-cloud-agent/src/main/resources/prompts/discussion-chat-v3.txt) 定义普通正文与记事本更新的输出方式。表单、读稿与兼容工具协议只在对应分支出现。新会话记录 [PromptTemplates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/constants/PromptTemplates.java) 的 `v3` 版本，已有会话保留原标记，后续调用加载当前模板。旧版预览与回执仍由解析器兼容。

提示词按[OpenAI 的编写建议](https://developers.openai.ac.cn/api/docs/guides/prompt-guidance)先说明交付结果、范围和完成条件，按[Claude 的提示词实践](https://platform.claude.com/docs/zh-CN/build-with-claude/prompt-engineering/claude-prompting-best-practices)区分指令、示例和资料。工作区只提供当前可用的操作示例。稿件、记事本、对话和外部摘录作为用户数据传入，模型输出仍须经过解析、权限和版本校验。

### 一条消息如何运行

[写作对话](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ChatAgent.java) 通过 `Harness.builder().model(client)` 接入原生模型会话。服务端每次验证归属后，重新打开同一个 `ConversationStore`，为这次提交创建独立的工作区、路由和输出监听。项目取证与候选稿评审用 [宿主决策接口](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/docs/loop.md#宿主决策) 表达批量选区、分角色交付和业务验收。

| 场景 | Harness 0.5.0 | Chat Book |
| --- | --- | --- |
| 作者继续追问 | `Conversation.prompt` 按完整问答和剩余预算选入历史。系统指令、工作区事实和本轮工具结果重新组装 | 工作区提供当前记事本、稿件和计划状态。多渠道网关只接收框架选中的消息、工具和经核验的当前摘录 |
| 从菜单选择「审稿」 | 确定的 `ToolCallBlock` 仍经过相同的工具准入、审批和暂停流程 | 跳过判断意图的远端请求 |
| 作者确认 | `recordToolResults` 关联原始调用，拒绝冲突回执。`resume` 继承原任务、权限和剩余额度 | 以服务端审批卡号找回冻结的命令，复核归属、版本并幂等执行。回执先于续答持久化 |
| 作者停止或断线 | `RunCall.cancel` 终止后续派发，模型输出流关闭后拒绝迟到的片段 | 取消排队或网络请求，保留已提交的业务结果。后续重试不会用预览代替实际结果 |
| 替换、恢复、新建分支 | `Conversation.branch` 移动到已保存节点，原路径可恢复 | 在事务内切换页面时间线。另建会话时只从选定路径复制可见文本，不继承原审批、工具结果、附件或私有摘要 |

### 历史、上下文和持久化

- [WritingHistory](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/WritingHistory.java) 实现框架的 [ConversationStore](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/docs/history.md)。`Snapshot.next(change)` 维护节点、叶子、压缩点、恢复点及回执。自定义书签关联页面消息与审批卡。模型无法读取书签，客户端不能指定框架内部的恢复引用。
- MySQL 表 `agent_harness_conversation` 按会话持有私有快照，保存时比较原版本。最终快照和页面回复在同一事务提交。旧会话首次使用时导入有效文字。页面继续读 `agent_message`，聊天不再维护 Redis 最近消息窗口。快照包含对话和工具数据，需与稿件库同级保护。压缩只改变模型输入，原记录仍保留。长会话的快照读写量会随历史增长。
- [WritingContext](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingContext.java) 在累计 16 轮后为早期问答提取约 3,000 字符以内的摘要，调用 `compact(summary, 8)` 保留最近 8 轮。框架决定生效范围和完整轮次边界。摘录避免额外付费请求。作者明确的长期偏好仍由记事本保存。
- 一次任务最多 8 轮和 7 次工具调用，每轮只派发 1 项。工作区字符预算上限为 65,536，同时受模型可用窗口限制。发送前再按实际渠道协议估算 token。续推前要求对应审批回执仍被选中，先前读取的正文不能代替当前版本。
- `agent_conversation_turn` 保证同一会话一次只有一个写者。生成期间每 30 秒续期，3 分钟失联后可由下一次请求接管。等待审批不占用写者。编辑请求未保存回答时，接管会先恢复原问答。执行模型请求期间无需持有数据库事务。

[ModelTaskExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/ModelTaskExecutor.java) 负责单次模型调用的渠道选择、排队、计量和解析。五个渠道保留各自的协议适配，覆盖 OpenAI Responses、Gemini、思考档位与摘要、结构化输出及格式回退。框架内置适配器的能力范围见[模型协议](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/docs/model.md#网关兼容配置)。

### 可以直接交给框架的工作

| 场景 | 直接复用 | 应用保留的约束 |
| --- | --- | --- |
| 作者要求改稿或审稿 | [Tool.Spec](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/src/main/java/online/putl/harness/runtime/tool/Tool.java) 的不可变参数定义同时用于原生请求、预算估算和 `accepts` 校验，包含嵌套证据、必填项和枚举 | `TaskSchemas` 根据有无计划决定首稿是否需要正文。计划版本和问题序号必须能绑定为 32 位整数。独立任务的可空响应字段仍使用 `anyOf` 校验 |
| 模型拒绝原生格式，重试途中作者点停止 | [AbstractCall](https://github.com/heysuiyi/suiyi-harness/blob/v0.5.0/src/main/java/online/putl/harness/call/AbstractCall.java) 管理单次调度的取消回调、解绑和终态。上一次请求的回调在关闭时移除 | [ModelCallScheduler](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/dispatch/ModelCallScheduler.java) 负责用户排队、Redis 租约和工作线程。连接退出后才释放名额，租约失效与用户停止分别处理 |
| 对照项目资料检查原稿 | `TextSnapshot` 负责路径、版本、摘录边界、读取状态和目录规则引用 | 只开放本次上传的快照。保留接口中的项目 ID、文件类型及 `startOffset`、`endOffset` 字段 |

工具的模型参数和执行时的公开参数有不同的可见范围。以精确改稿为例，模型提交原句和替换内容，服务端按本轮定义校验后，由 `Tool.prepared` 在授权后捕获本次不可变命令。`Tool.Call` 的公开参数仍为空，私有正文不会出现在调用参数记录中。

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
    K -->|人工审批回执| M[recordToolResults]
    M --> N[resume 继续原问题]
    N --> D
    E -->|拒绝或冲突| L[提示原因并结束]
```

1. [ChatConversation](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatConversation.java) 组织消息、预检和服务端回执。[ConversationTurns](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ConversationTurns.java) 管理请求防重、尾轮替换和失败回退。自然语言追问与表单都以正常回答结束本轮。
2. [WritingModules](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingModules.java) 用 `Workspace` 分别声明只读和聊天能力，每次打开会话从 `context.input` 取得独立的 [WritingWorkspace](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java)。工作区通过 `WorkspaceView.fact` 提供本轮状态，通过 `guard` 在工具准入和派发时复查稿件绑定。[WritingTool](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/workspace/WritingTool.java) 按计划、稿件、编辑器、文章管理声明 15 个操作。Harness 按轮生成目录、目标和权限说明。
3. 用 `standardApprovals()` 注册标准模式，用 `chat.prompt(prompt).approvalMode(mode)` 为本次运行选择模式。内部读稿和公开检索登记为 `LOW`，文章状态变更为 `HIGH`，其余显式操作为 `NORMAL`。人工模式下内部摘录可直读，显式展示全文的 `read_article_draft` 仍会出现确认卡。摘录最多 12,000 个 UTF-16 代码单元，截断保留完整字符。检索后只能续答。
4. `Tool.prepared` 将已核验的命令交给审批和执行处理器。人工确认时，`allowInputHandoff()` 允许 `Communication.deferTools` 暂存框架已核验的单条 `PendingBatch.Command`。调用 ID 只用于匹配本次暂停结果。只有收到 `NEEDS_INPUT`，且引用、目标和版本仍匹配时，[ToolExecutor](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolExecutor.java) 才将快照写入 Redis 并生成独立的审批 ID。取消或引用不匹配时不会激活暂存命令。人工确认保留原子抢占、30 分钟审批有效期和支持的回执恢复。
5. 直接放行时，[DirectTools](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DirectTools.java) 与人工流程共用参数绑定和业务执行器。独立操作号用于下游幂等，兼容原有 `approvalId` 字段，不会生成可确认的审批。请求号按用户和会话额外防重 24 小时，审稿结果按同一用户和会话保留 30 分钟供修复使用。`Tool.Result.complete` 直接交付业务回执，直接改稿成功后无需再调用模型复述。
6. [ChatProgress](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatProgress.java) 分离预览、活动和最终正文。即使预览与最终结果相同，也会交付服务端操作回执。模型预览不能代替失败原因。若提交后连接中断，先核对会话与稿件状态，客户端不会自动重发写入。

## 其他写作流程

| 入口 | 如何执行 | 完成条件 |
| --- | --- | --- |
| [首稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) | 按授权结果冻结素材和计划版本。[ManuscriptWriter](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/ManuscriptWriter.java) 调用一次生成任务，[SectionalFirstDraft](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) 逐节生成和评审。人工确认后由 [DraftDelivery](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/websocket/draft/DraftDelivery.java) 发布进度。完全访问在本次对话内生成，显示工具进度，成功后打开画布 | 保存前在会话锁内核对计划。已完成的小节可恢复，缺节或预览失败时不提交整篇 |
| [改稿](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRevisionService.java) | [DraftCandidates](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftCandidates.java) 选择单次润色或 [改写循环](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRewriteLoop.java)。改写和按节生成共用 [DraftReviewStages](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/DraftReviewStages.java) | 作者发布标题、摘要和正文，评审只读已发布副本。验收通过后用 `withValue` 交付候选稿。验收失败时带问题重试，最多两次，采用时由 Article 复核基准版本 |
| [文章画布](../chat-book-ui-blog/src/views/creator/components/agent/DraftCanvas.vue) | 右侧编辑与对话共用文章工作区，通过对话提出 `precise_edit_draft` 等工具操作 | [稿件工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DraftTools.java) 核对已保存版本与原文，按本次授权的内容执行 |
| [项目取证](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectReadLoop.java) | [ProjectResourceReader](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/ProjectResourceReader.java) 仅打开作者提交的快照。每轮可读取最多 3 处，每处最多 4,000 个 UTF-16 代码单元 | `ReadHistory` 核对角色、版本和范围，`AgentPlan.Stage` 只在最终请求仍有带来源的非空摘录时接受完成。上传的规则文件只产生引用 |
| [记事本摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/NotebookSummaryTask.java)、[文章摘要](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ArticleSummaryTask.java)、[证据审查](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftEvidenceReviewTask.java)、[事实标注](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/DraftFactProposalTask.java)、[文章答疑](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/CommentReadingTask.java) | 各自构造专用输入，直接交给模型执行器 | 业务调用方校验结构化结果、出处和保存条件 |

## 取证和审批的执行规则

只有项目快照的 `read_project` 开启批量调用。一次任务最多 4 轮决策、4 次读取，同时最多执行 2 次读取。剩余决策次数、剩余总读取数和本轮可读数直接取自 Harness 的 `TurnBudget`。[取证任务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/ProjectReadDecisionTask.java) 接受单个 `read` 或非空 `reads` 数组。多个选区通过 `Decision.Batch` 传入，各自的路径、版本和区间使用私有参数。下一轮按 `Observation.turn()` 和调用 ID 关联结果，保持请求顺序。需要新版本或游标的续读另起一轮。

例如，比较三份已知资料时，第一轮可一次读取三处，第二轮核对证据后结束。重复选区和超额批次都不会派发。取证完成后，生成和审稿共用有序摘录。审稿指纹仍按来源 ID 排序计算。

写作任务最多 8 轮，每轮至多调用一个工具。审批后沿用本次任务的剩余预算，版本冲突时停止。服务端先将预检或读稿时的稿件 ID 和版本与最新绑定结果核对。更新计划还要校验已读版本。人工模式在创建审批时拒绝冲突，完全访问在工具执行中通过 `Tool.Result.conflict` 结束冲突请求。实际写入仍由业务服务复核版本。一个对话只绑定一篇稿件，批量读取多处资料不会扩大稿件范围。

## 流式输出和异常

`RunCall.onProgress` 分开投递模型正文和工具进度。[HarnessRun](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/HarnessRun.java) 在取值期间订阅取消，结束时解绑。工具流程启用 `stopOnToolFailure()`。宿主根据 `RunResult.failure()` 的来源恢复模型和工具的业务异常，对输出和运行时异常只返回通用提示。写作对话把渠道用量与模型标识写入 `AssistantMessage` 的 `usage` 和 `response`。界面按请求累加输入、输出与耗时，窗口和缓存取最后一轮。直接执行的业务回执由 `RunResult.value` 交付。

Harness 先按工作区预算选入历史和事实，再用 `requestBudget` 检查组装后的模型请求。[RequestBudget](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/request/RequestBudget.java) 估算包含模板、工具说明、历史、稿件和 JSON 转义的输入，按模型上限和任务配置预留输出。自动选模先按可用输入空间最大的候选预检，排队后按实际渠道复核。首轮可跳过窗口不足的候选，读稿续答沿用原渠道。超限返回 `MODEL_CONTEXT_LIMIT`，不裁剪证据。估算值可能与厂商分词结果不同，计量仍取渠道回执。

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

[MessagesModelClient](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/engine/provider/MessagesModelClient.java) 使用 Anthropic Java SDK 的 `withOptions` 给每次请求设置地址、凭证和超时。Anthropic 和 MiniMax 各自复用由 Spring 管理的连接池，启动时不向连接池写入渠道密钥。切换配置无需维护按渠道缓存的客户端和引用计数。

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

跨请求审批与分支恢复的回归用例见 [WritingHistoryTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/chat/WritingHistoryTest.java)。批量取证、版本变化及审批流程的回归用例见 [ProjectReadLoopTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/harness/ProjectReadLoopTest.java)、[ProjectArticleCandidateTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/draft/ProjectArticleCandidateTest.java) 和 [ToolExecutorTest](../chat-book-cloud-agent/src/test/java/com/putl/agentservice/tool/ToolExecutorTest.java)。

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

运行登记保存在 Agent 实例内。重连到其他实例或服务重启后，只能从持久化历史恢复已保存的结果。多实例部署若需要继续接收同一轮增量，应将重连路由到原实例。上线时先更新使用 WebSocket 框架的服务，再更新博客前端。请求关联信息复用页面消息的 JSON 字段。跨请求审批依赖本页说明的会话迁移。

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

1. 受信主机在 Maven `settings.xml` 中配置可读的 Nexus 聚合仓库 `maven-public` 或包含 0.5.0 的正式版仓库。局域网构建脚本读取构建机的 `cache/maven/lan-settings.xml`。凭证不进入 POM。
2. 托管 CI 的仓库变量已从 `SUIYI_SNAPSHOT_URL` 改为 `SUIYI_RELEASE_URL`。将新变量设为运行器可访问且允许向 PR 提供制品的只读 HTTPS 地址。原地址若只提供快照，请换成正式版或聚合仓库地址。[CI 配置](../.github/suiyi-releases.xml) 仅解析正式版并严格验证文件摘要。未设置新变量时沿用原 Maven 配置，全新运行器仍需有可用的制品来源。
3. 仅限内网访问的 Nexus 需要另行提供受信构建通道。不要在地址中放密钥，也不要把内网写权限、发布令牌或私有凭证传给不受信的 PR。
