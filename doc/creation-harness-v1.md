# 创作 Harness 首版设计

运行路径和两仓校验见[接入说明](suiyi-harness.md)。历史验收见[产品板块评分与验证记录](product-area-scorecard.md)。

## 产品目标

以数据驱动的创作为核心。数据、文字、文件和媒体都可作为素材，由 Harness 将意图和素材转为候选作品，交由作者审阅。文章是首个完整业务。用同一批资料生成结构化演示大纲，验证第二种表达形式。内核稳定后，再分批接入视频、完整 PPT 导出与发布。

通用运行时由 suiyi-harness 提供，Agent 模块负责创作流程、用户授权和存储。 [写作 Harness 设计](writing-harness-design.md) · [既有迭代记录](writing-harness-iterations.md)

## 内核与业务的边界

- **Loop** 根据证据选择查询、执行或结束，支持调用预算、取消、检查点恢复与重复请求。恢复和重放保留基准版本，避免重复提交副作用。
- **工具** 返回结构化结果。读取时记录资源地址、类型、版本或指纹、摘录与位置。持久化可追溯引用，按需加载正文。
- **上下文解析** 按资源所在项目与路径查找适用的 `AGENTS.md`、`CLAUDE.md` 等已配置约定，明确作用域和优先级，并按资源类型和任务匹配能力。Vue 文件应取得适用的前端约定。文件内容和外部工具输出作为数据处理，不能扩大权限。
- **业务适配** 定义工具、产物格式、校验、审阅、采用与导出。文章沿用草稿版本与采用流程。演示大纲通过轻量适配验证 Loop、资源引用与恢复。
- **用户界面** 每页以一个主要任务组织内容。参考 ChatGPT 和 Claude Code 的输入、过程反馈与审阅节奏，用留白、字重和色阶建立层次，减少分隔线和表单式堆叠。流式水墨动效仅在能说明生成状态时引入，并遵循减少动态效果的设置。

## 当前对话与创作流程

`ChatConversation` 校验会话，`ChatTranscript` 保存消息。[写作工作区](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/harness/WritingWorkspace.java) 将状态、读稿能力和业务工具注册到 suiyi-harness。每轮只向模型提供当前可见的工具。普通回答结束本轮，追问通过 `Decision.Ask` 等待作者。模型发出结构化 `tool_call` 时，Harness 检查授权并派发工具，`ToolExecutor` 绑定服务端读取的对象、版本和参数，工具通过 `Tool.Result.pause` 交回审批引用。宿主核对提案后，沿用 `tool_approval` 结构化回复协议。 [聊天入口](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/ChatDelivery.java) · [接入与验证](suiyi-harness.md)

工作台在输入框上方内联展示 `ToolApprovalPanel`。客户端通过 `GET /api/agent/tools/available` 检查当前审批，并通过 `POST /api/agent/tools/decision` 提交同一会话与 `approvalId` 的决定。Redis 审批记录有效期为 30 分钟。审批绑定当前作者和会话，执行前重新校验资源状态与基准版本。普通工具使用原子状态转换取得执行权，并在记录有效期内复用已完成结果。 工具动作返回后，回执成功写入才向调用方返回完成结果。回执写入失败或审批已过期时，返回「回执暂未确认」。已保存的回执可重放。仍在执行态时，只有支持恢复的工具能通过原审批核对或续做。审批过期后不能再次执行。成功执行后，客户端用 `toolResultApprovalId` 发起后续对话，服务端从已存回执重建工具结果并按系统数据记入历史。 [审批服务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/ToolApprovalService.java) · [工作台审批面板](../chat-book-ui-blog/src/views/creator/components/agent/ToolApprovalPanel.vue)

审批集成测试通过 `AGENT_TEST_REDIS_PORT` 连接本机 Redis。两个独立连接竞争同一审批，检查执行次数、回执和原有过期时间。动作执行期间审批过期时，迟到的完成回执无法重建该记录。

每次进入 `RUNNING` 都生成新的执行 ID。写回或回退审批时，Redis 比较包含该 ID 的原记录，旧执行的回执无法覆盖同一审批的新执行。

工作台可通过 `GET /api/agent/tools/status` 读取同一会话的 `sessionId` 与 `approvalId` 对应的审批。结果包含保存的 `status`、是否支持发送停止信号的 `canRequestStop`，以及是否支持核对回执的 `canCheckReceipt`。`RUNNING` 只表示曾取得执行权，实例退出且没有写下结果时也会保留。查询不会续做工具。通过原审批入口明确重试时，计划和稿件两个只读工具可重新读取同一有效版本，写工具按各自业务事务的条件核对或续做。

### Markdown 计划与首稿

- `read_writing_plan` 读取当前计划，包含版本和完整 Markdown。`save_writing_plan` 创建计划，`update_writing_plan` 以模型实际读到的版本更新完整文档。作者批准后，`PlanDocumentService` 在会话行锁内核对版本并追加文档。首稿关联后锁定计划。
- 创建或修改计划时，MySQL 在同一事务内记录审批 ID、基准和返回的版本。审批仍在执行态时，重试同一审批会在会话行锁内先检查原回执。已提交时返回原版号，即使计划后来更新或锁定。未提交时，只有原基准仍有效且会话尚未关联稿件，才以冻结正文续做。正文相同的更新也留下该次审批的结果。升级已有数据库时，部署 Agent 前重新执行可重复运行的计划文档迁移。 [计划文档迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-agent-plan-document.sql)
- `start_article_draft` 优先冻结当前 Markdown 计划。会话尚无计划时，可用工具参数提供足以写作的 Markdown，审批记录以来源版本 `0` 标识。作者批准后，工作台用 `approvalId` 走首稿 WebSocket。生成完毕在会话行锁内校验来源计划版本，再创建和绑定稿件。工作台展示进度与结果，作者可打开编辑器。
- 历史会话的结构化计划兼容逻辑仍供内部路径读取。当前工作台使用工具审批办理计划读取、保存与首稿。部署已有库时，按仓库说明应用 Markdown 计划与文章身份迁移。 [计划文档服务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/notebook/PlanDocumentService.java) · [首稿服务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) · [Markdown 计划迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-agent-plan-document.sql) · [文章身份迁移](../chat-book-cloud-article/src/main/resources/db/migrate-workspace-article-identity.sql)

### 编辑器、审稿与作者操作

创作对话和右侧画布共享[文章工作区](article-workspaces.md)。工作台工具覆盖整篇改写、精确句段替换、审稿、事实标注、定点修复和项目资料改稿。精确修改绑定唯一匹配的原文和作者批准的替换文本。会话中的[草稿工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DraftTools.java)经审批后可保存并采用候选，Article 负责核对基准版本、发布和下架状态。删除草稿需要二次确认。

工作台选择归档审稿时，Article 在同一事务记录审批 ID 和实际采用的审稿归档 ID。只要同一报告仍登记在当前稿件版本上，就可用原审批恢复报告。后续归档替换报告时，旧审批无法恢复。已有数据库需在部署 Article 前重新执行审稿依据迁移，再更新 Agent。 [审稿依据迁移](../chat-book-cloud-article/src/main/resources/db/migrate-draft-review.sql)

工作台提交发布、下架或两次确认后删除草稿时，Article 在同一事务保存状态变更与审批回执。回执绑定作者、文章、稿件和提交版本，恢复时还核对审批所绑定的动作。同一审批可查询原操作结果，文章后来通过审核或重新发布时也不会重复执行。送审仍在执行态时，作者可用同一审批重试。若稿件仍是已确认版本且当前状态允许送审，Article 在同一组行锁内去重并按需提交。版本或状态已变化时只核对历史回执。下架和删除在执行态只核对对应的回执。已有数据库需在部署 Article 前执行状态回执迁移。 [状态回执迁移](../chat-book-cloud-article/src/main/resources/db/migrate-workspace-publication-approval.sql)

精确改稿用审批 ID 保存候选。采用失败且基准仍有效时，重试复用该候选。若采用已经生效但响应丢失，Article 核对当前版本、作者、审批 ID 和基准后，Agent 可恢复该版本的回执。作者另存新版后，旧审批仍受版本检查约束。

实例退出后，仍有效且处于执行态的精确改稿也可通过原审批接口核对。Article 能确认采用时，Agent 原子保存回执并保留原过期时间。若暂时无法确认，审批继续保留执行状态，用户可以在有效期内再次核对。

工作台定点修复以审批 ID 关联 Article 的修复记录。复验已完成且没有候选时，可恢复原报告。候选已经采用且仍是当前版本时，可恢复原回执。若候选已保存但还未采用，重试同一有效审批可在原基准仍为当前版本时续做采用。Article 在草稿行锁内核对并采用，避免并发重试重复更新。旧修复运行若没有关联审批 ID，无法凭该审批恢复。 [修复运行服务](../chat-book-cloud-article/src/main/java/com/putl/articleservice/service/impl/DraftServiceImpl.java)

同步定点修复在发起复验、提交结果和采用候选前检查取消信号。工作台可用 `POST /api/agent/tools/stop` 提交 `sessionId` 和 `approvalId`。返回 `true` 表示已发出当前执行的停止信号。已完成、未在执行态和其他工具返回 `false`。Redis 信号按单次执行隔离，取消后可在审批有效期内重试，旧信号不会取消新执行。若请求已进入 Article 的事务，以持久化结果为准。工作台按钮与实例突然退出且没有提交凭据的恢复仍待验证。

## 工具反馈与效率

读取返回来源、版本、命中范围和适用规则，区分缺失、受限、部分返回及来源变化。并行执行互不依赖的只读操作，合并相同查询，按资源版本与权限复用结果。同一批任务保留基线和原始结果，比较证据命中率、错误或过期引用、重复调用、工具耗时和获得有效证据的端到端耗时。

- 从非官方 sourcemap 重建版本梳理工具结果、权限与上下文分工。 [Claude Code Sourcemap](https://github.com/ChinaSiro/claude-code-sourcemap)
- 研究结构化读取、跨来源读取接口及由版本或锚点保护的编辑。 [oh-my-pi](https://github.com/can1357/oh-my-pi)
- 参考开发预览中的插件式核心，结合已有写作模块验证最小适配面。 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)

### 对话按需读取稿件

已关联稿件时，资源预检先确认稿件状态。通常由 `WorkspaceToolActions.preflight` 调用 Article 的草稿详情接口，首条模型请求获得资源状态，正文按需注入。需要据稿回答时，模型可发出一次内部 `read_current_draft`。预检取得的详情通过稿件归属、版本与可读状态校验后，在本轮内复用。模型主动读稿时才注入版本、UTF-16 正文范围及读取状态。如果预检没有可用快照，模型读稿时向 Article 再查询一次。工具提议和审批继续独立查询所需的基准版本。摘录最多为正文前 12,000 个 UTF-16 代码单元。显式的 `read_article_draft` 则走工作台审批。

首稿工具结果续答先校验审批及会话，读取一次当前稿件详情。结果中的标题和版本由服务端组装，资源预检可复用同一份详情。复用校验作者、会话所绑稿件、版本号和可读状态，生命周期限于当前聊天回合。普通已完成工具从审批记录重放结果。后续提议和审批按各自边界读取稿件。

服务端 [ChatMetrics](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/chat/ChatMetrics.java) 在日志的 `articleDraftDetails` 中记录本轮 Article 草稿详情客户端调用总次数、累计耗时及四个阶段。流式完成事件的 `telemetry` 仅包含 `previewFallbackApplied`。审批执行前的版本校验单独记录。一次 Feign 客户端方法调用记为一次，连接层重试和其他接口的流量需要另外测量。[资源判定](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/WorkspaceToolActions.java) · [稿件读取回执](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/model/vo/DraftReadObservation.java)

| 阶段 | 计量范围 |
| --- | --- |
| `preflight` | 为模型判定已关联稿件上的工具可用性。 |
| `modelRead` | 模型发出 `read_current_draft` 后读取正文。 |
| `proposal` | 绑定工具提议涉及的稿件版本与文章对象。 |
| `toolResult` | 首稿工具执行完毕后，读取结果供模型继续对话。 |

各阶段提供 `calls` 和 `latencyMs`。当模型读取复用预检结果时，`modelReadReusedPreflight` 为 `true`，`modelRead.calls` 为零。首稿工具结果复用于预检时，`preflightReusedToolResult` 为 `true`，`preflight.calls` 为零。有调用时成功和失败都计入，跳过时耗时为 `null`。总耗时在纳秒精度下相加后换算为毫秒，避免阶段内取整误差。

### 共享模型调度与停止

已发布模型目录提供厂商、渠道、公开模型 ID 和按任务的默认配置，包含 Gemini 渠道支持。请求可自动选择或指定模型。调度器在 Redis 范围内共享厂商许可，维护等待预算及租约。聊天与首稿 WebSocket 请求按请求 ID 跨实例传递停止信号，许可在上游退出后归还，异常实例由租约到期回收。首稿章节检查点、修复运行、审批和模型许可分别保存在各自的业务层。通用 Loop 的断点恢复与跨业务重放仍是首版目标。 [模型选择与排队](../README.md#模型选择与排队)

### 项目资料快照读取

`POST /api/agent/resources/read` 接收 `projectId`、文本快照 `files`（每项含 `path` 和 `text`）及目标 `path`。可带 `expectedVersion` 和 UTF-16 半开区间 `startOffset`、`endOffset`。路径以项目为根，使用斜杠分隔。资料来源仅限本次提交的文本快照。

结果包含项目、路径、类型和内容 SHA-256。完整读取返回 `FOUND`，指定片段返回 `PARTIAL`。路径缺失返回 `MISSING`。指纹变化返回 `CHANGED` 和新指纹，调用方需明确选择是否重读。

适用约定从目标目录向项目根查找，同级先 `AGENTS.md` 再 `CLAUDE.md`。返回路径、目录作用域及版本，最近的适用约定优先。可通过同一工具按版本另读约定全文。Vue 文件标记为 `VUE`，由所属前端目录提供约定。

### 按任务读取证据

`POST /api/agent/resources/collect` 接收 `projectId`、`files` 和取证要求 `instruction`。服务端一次索引并冻结输入。模型先取得路径目录，再选择读取、结束或报告证据不足。每次读取后的真实状态、版本、摘录和约定引用回传给模型。模型可根据 `MISSING` 或 `CHANGED` 调整读取。

每次取证最多调用模型四轮，累计最多读取四处。模型可在一轮内选择最多三处互不依赖的资料，服务端最多并行读取两处，按请求顺序返回。每处最多返回 4,000 个 UTF-16 代码单元，并在字符边界截断。依赖上轮指纹或摘录终点的续读放到下一轮。读取额度用完时仍可在剩余轮次中结束取证。

同一批内或跨轮重复的选区返回 `REPEATED_REQUEST`。当批次超出单轮或剩余读取额度，或模型用完决策轮次仍未结束时，返回 `BUDGET_EXHAUSTED`。重复和超额批次均整批拦截，保留此前的观察。没有非空摘录时，模型请求结束也只返回 `INSUFFICIENT`。完成取证后仍需独立审稿。

### 基于证据的文章候选

`POST /api/agent/draft/project/candidate` 接收 `projectId`、文本快照 `files` 和 `plan`。适配器根据文章目标和提纲取证。取证结束且有可用摘录时，把同一批证据交给候选生成和独立审稿。每条证据包含项目相对路径、资料指纹及原文区间，审稿回执给出候选断言的位置和出处。候选与审稿报告均供预览，尚无已保存的稿件版本。

证据不足、重复请求或预算耗尽时，预览接口返回取证状态和空证据列表，不生成或保存候选。工作台的项目改稿工具向聊天返回 `collection.status`、`saved=false` 和原因，不把取证原文写入审批回执。工作台提示未保存的原因，保留当前画布。取证、生成和审稿耗时仅供服务端使用。

#### 作者确认与版本保存

已有草稿可调用 `POST /api/agent/draft/project/candidate/prepare`，提交 `sessionId`、`draftId`、`baseVersionNo` 和之前预览接口的请求体 `project`。准备前后都检查作者、会话和采用版本，成功候选返回有效期 30 分钟的 `confirmationId`。预览与审稿报告由作者审阅，证据不足以形成候选时没有确认 ID。

作者确认后调用 `POST /api/agent/draft/project/candidate/confirm`，只传 `sessionId` 和 `confirmationId`。请求正文以服务端暂存为准。确认在 Article 的版本事务中写入待采用版本，重复确认返回同一版号。首次保存遇到过期基准时需重新准备。正式采用继续走草稿版本采用入口。已部署的 Article 库先执行 `migrate-project-candidate-confirmation.sql`。

工作台中的当前路径是 `revise_with_project_files` 审批。作者在审批面板选定本次资料，工具复用项目候选准备与确认服务。具备可保存的候选时，审批执行会保存并尝试采用该版本，同时返回审稿结果。候选的独立预览、确认和采用接口仍用于显式分步流程。 [项目候选接口](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/http/ProjectArticleCandidateController.java) · [项目改稿工具](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/tool/DraftTools.java)

### 书稿与表达形式

`BookDraftService` 已提供书稿计划预览、章节生成和前置章节证据复验。`BookManuscriptService` 支持按固定章节版本检查、冻结与导出书稿。演示大纲仍是下一种表达形式的验证目标，待用同一批资料对照文章与演示大纲的工具反馈和恢复行为。 [Agent 章节入口](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/http/BookDraftController.java) · [Article 书稿入口](../chat-book-cloud-article/src/main/java/com/putl/articleservice/controller/BookManuscriptController.java)

### 阅读页答疑

阅读页答疑以评论中的显式提及为入口，模型只读公开文章与当前问题所需的评论，回答由评论服务发到触发它的消息下。阅读侧使用独立的工具范围。 [文章评论区的阅读 Harness](article-discussion-harness.md)

## 首版验收

1. 同一组带版本的素材分别产出文章候选与演示大纲，复用同一套 Loop、工具反馈和运行状态。
2. 工具结果可追溯到资料及位置。用同一批任务测量证据覆盖、准确性和调用成本，覆盖项目级与子目录约定、无约定及不同资源类型。
3. 测试调用失败、取消、恢复和重复请求。恢复不会重复创建候选，过期运行无法覆盖新稿。
4. 文章候选可审阅、复验并由作者采用。既有 Agent API、流式事件及相关前端行为通过回归验证。
5. 从输入框直接请求大纲或文章，模型可追问或选工具。需要作者决策时出现输入框旁确认窗口，确认、取消与重复提交通过测试。对话路径覆盖既有阶段按钮的功能。

首版验收之后，再按评分推进内容结构与分类标签、基于 MinIO 的多媒体、推荐及健康体系。健康体系的业务范围待明确。

## 定时迭代

平台迭代按 Asia/Shanghai 每 30 分钟触发，在整点和半点运行。上一轮仍在运行时跳过，发现遗留工作时先核对并续做。后续从 `creation-harness/next` 的最新提交接续。

1. 读评分表，核对分支、提交、工作区和上一轮验收。先处理阻塞或未完成切片，再选依赖已具备的低分事项。同分时优先影响首版验收且能在一轮验证的事项。
2. 阅读生产入口、调用方、数据、事件契约及测试，记录层级、职责、依赖和需保留的行为。
3. 查阅相关一手资料，记录发现、采用的做法和具体访问失败，继续可独立验证的工作。
4. 先写本轮方案和验收，再按《代码简洁之道》实施小切片。复用现成逻辑，给不明显的约束、取舍和副作用补充注释。
5. 后端优先。先补齐工具调用度量与重复读取验证，再验证审批、版本校验、取消、重试与恢复。前端问题先记入评分表。后端稳定性验收及接口契约验证通过后，再调整创作工作台和编辑器，覆盖桌面、窄屏和键盘操作。
6. 通过正常入口测试，区分通过、失败与未运行项。更新评分表，记录日期、基准、模块、来源、验证、分数及下一入口。验收后提交 Git。 [产品板块评分](product-area-scorecard.md)

## 对话消息修改

已发送消息的编辑、历史路径与上下文重放见 [对话消息修改设计](conversation-message-edit-design.md)。
