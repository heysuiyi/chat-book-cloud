# Writing Harness 设计调研 从提示词到整本书

建议以现有文章共创流程为基础，从已有草稿的审稿、定点修复和复验开始。一次写作运行交付候选稿、修改差异和校验报告。提示词负责把当前任务交给模型。Writing Harness 负责冻结基准稿、资料和验收条件，调度模型与工具，记录证据，并在预算内推进返工。扩展到整本书时，章节复用文章闭环，全书负责共享事实、术语、章节承诺和变更影响。实施顺序和每轮验收见 [迭代目标与记录](writing-harness-iterations.md)。

## 产品设计 创作输入区的模型与思考强度

创作输入区用一个入口显示当前模型及思考档位。点击后先打开思考面板。闪电按钮切到普通档，重置按钮回到默认档。拖动滑杆时预览当前档位，松开后保存，取消拖动恢复原值。没有可调档位时仍可点击模型名切换模型。

点击模型名称后进入第二层，列表显示「自动选择」和已发布的模型。上下方向键、Home 和 End 移动焦点，选中后返回思考面板并保留兼容的档位。Escape 逐层返回，关闭后焦点回到输入区的模型入口。

「自动选择」默认中等，提供普通、中等、高三档。向 Agent 提交 `mode=AUTO` 和 `effort=low|medium|high`，不指定厂商或模型。服务端先按任务、名额和上下文预算选路，再根据实际模型转换档位。缺少匹配档位或思考预算不足时沿用任务默认值。固定模型仅提交目录支持的厂商档位。部署时先更新 Agent 服务，再更新博客端，旧客户端的无档位自动请求仍然可用。

两层弹层都跟随站点主题。暖纸阅读使用暖色强调色，冷色现代沿用冷色强调色，深色主题使用深色面板和主题紫。背景、正文、边框和焦点环取自站点主题，即使弹层挂在页面根部也能随主题更新。验收时在三套主题下分别打开两层面板，检查滑杆、选中项和焦点状态。 [模型选择器](../chat-book-ui-blog/src/views/creator/components/agent/ModelPicker.vue) · [主题定义](../chat-book-ui-blog/src/composables/useSiteTheme.js)

## 仓库现状

以下实现基于 `master` 的 `59ca4ea`。

| 环节 | 已有实现 | 对长文的影响 |
| --- | --- | --- |
| 从对话到计划 | `NotebookSummary` 记录主题、读者、素材和待确认问题。作者可以主动生成大纲，编辑并确认 `planVersion`，会话随后进入 `WRITING`。 | 保留作者确认这一关。当前 `outline` 和 `materials` 是字符串列表，下一步需要稳定的节 ID、每节目标和可引用的素材 ID。 [WritingPlan](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/model/vo/WritingPlan.java) · [WritingPlanService](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/notebook/WritingPlanService.java#L109) |
| 从计划到首稿 | `FirstDraftTask` 将已确认计划序列化为模型输入，一次返回标题、摘要和完整正文。会话通过 `targetDraftId` 关联一个草稿，文章服务按来源会话和计划版本防止重复建稿。 | 可以复用模型执行器、流式预览和成稿保存。按节流程需要独立的节产物和检查点，同一计划可以派生多个节。 [FirstDraftTask](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/client/task/FirstDraftTask.java) · [FirstDraftService](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/FirstDraftService.java) · [草稿表](../chat-book-cloud-article/src/main/resources/db/create.sql#L150) |
| 从草稿到修订 | 复杂改写已有有界循环，检查候选后才返回。Article 服务保存候选版本，采用时核验 `baseVersionNo`。 | 可以沿用候选、校验和采用的语义。跨章节修订还需要记录候选写作时使用的依赖版本，并让审查结果指向具体段落。 [DraftRewriteLoop](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRewriteLoop.java) · [DraftServiceImpl](../chat-book-cloud-article/src/main/java/com/putl/articleservice/service/impl/DraftServiceImpl.java#L148) |

现有运行时文档已提出预览和最终产物分离。书稿可以延续这条边界。流式事件显示当前进度，持久化检查点记录任务完成到哪里，已采纳的稿件版本负责编辑与导出。 [Agent Run Refactor V1](agent-run-refactor-v1.md)

## 公开研究与可迁移的设计

| 研究 | 对 Chat Book Cloud 的设计启发 |
| --- | --- |
| LongWriter 的 AgentWrite 先分解长文任务，再逐段生成。 | 首稿可按节生成和拼装。论文中的生成长度结果支持尝试分解方案，整本书的连贯性仍需单独验证。 [LongWriter](https://arxiv.org/abs/2408.07055) |
| Re3 在生成各段时重新注入整体计划和故事现状。DOC 进一步用分层细纲约束各段生成，并在它的长故事实验中改善情节连贯性和大纲遵循。 | 书级计划应逐级细化为章和节的任务。每节同时读取全书约束与局部材料。小说还可以复用同一机制记录人物状态、时间线和伏笔。 [Re3](https://aclanthology.org/2022.emnlp-main.296/) · [DOC](https://aclanthology.org/2023.acl-long.190/) |
| STORM 把多视角调研、来源收集和大纲组织放进写前阶段。 | 技术文章或非虚构书稿应先为各节明确待回答的问题，再关联可回查的来源。文献覆盖、断言与来源对应可以形成不同的检查项。 [STORM](https://aclanthology.org/2024.naacl-long.347/) |
| Lost in the Middle 的检索与问答实验发现，相关信息在长上下文中的位置会影响表现。 | 每节优先给模型可定位的相关原文和已批准的约束。摘要适合帮助定位材料，引用仍应回到原文。 [Lost in the Middle](https://aclanthology.org/2024.tacl-1.9/) |
| Anthropic 的长程开发实验使用跨会话的结构化交接产物，并在后续实验中尝试让生成与评估分工。OpenAI 的 Codex 工程实践强调让 Agent 可以读取和验证有关状态。 | 把计划、稿件和检查结果持久化。让下一次运行能按版本读取这些产物并继续工作。这里迁移的是工程方法，写作质量要用写作样本验证。 [Anthropic](https://www.anthropic.com/research/effective-harnesses-for-long-running-agents) · [OpenAI](https://openai.com/index/harness-engineering/) |

Codex App Server 的线程、轮次、事件和审批为客户端提供了可追踪的执行过程。Writing Harness 可以采用项目、运行和步骤记录审稿进度，并给生成、检查、作者采用各自的状态。DeepSeek Harness 将模型适配器、工具、会话日志和执行循环作为组件，并区分实时流和持久状态。项目可用现有 Spring 组件保持这些边界。以后加入工具调用时，由 `ModelProvider` 负责厂商协议。例如 DeepSeek 思考模式的工具调用需要在后续请求按文档传回相应推理字段，业务层使用统一的调用与结果。 [Codex App Server](https://developers.openai.com/blog/codex-as-a-platform) · [DeepSeek Harness 架构](https://github.com/deepseek-ai/deepseek-harness/blob/master/docs/architecture.md) · [DeepSeek Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/)

## 已有草稿的审稿和修复

运行输入应绑定操作、基准稿版本、计划版本、修改范围、证据版本及验收规则。审稿报告至少记录正文位置、违反的规则、判断依据和修复范围。程序检查格式、引用标识、版本和受保护内容。模型评审核对论点、证据支持程度和语义偏移。证据缺失时记录待补证，超过返工预算时保留候选差异和未决项供作者查看。

例如草稿声称“方案 A 将延迟降低 40%”，实际来源只给出一次 P95 测试。报告需要附上该来源的段落和测试条件，指出正文扩大了结论范围。定点修复时核对本段，并检查摘要或结论是否传播了同一说法。候选通过复验后，作者仍通过现有版本采用逻辑决定是否接收。

### 草稿证据审查接口

向 `POST /api/agent/draft/review` 提交 `sessionId`、`draftId`、`baseVersionNo` 和可选的 `evidence`。每条资料包含唯一的 `sourceId`、`version`、原文 `excerpt` 和可选的 `locator`。直接访问 Agent 服务时，路径去掉网关的 `/api` 前缀。接口检查会话归属、草稿关联和当前版本，并以读取到的 Markdown 正文和提供的资料快照审稿。

报告返回稿件 ID、基准版本、规则版本和按正文顺序排列的审稿条目。每条包含正文原句、UTF-16 左闭右开区间 `[startOffset, endOffset)`、解释及带来源版本的逐字引文。

| 状态 | 含义 |
| --- | --- |
| `SUPPORTED` | 引用的摘录支持完整断言。 |
| `INSUFFICIENT` | 有相关摘录，但存在适用范围、数据口径或其他证据缺口，也可报告证据与断言冲突。 |
| `MISSING` | 本次输入缺少相关证据，引文列表为空。 |

服务端从基准正文计算位置，从原始资料补齐版本和定位信息。断言原句无法唯一定位、引用未知资料或引文无法逐字匹配时，整份报告返回错误，避免把无效坐标交给定点修复。空 `findings` 表示本次模型未报告断言。报告是基准版本的只读结果，可用于后续编辑，编辑前须核对版本。 [审稿入口](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/api/http/DraftWorkflowController.java) · [报告校验](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftEvidenceReview.java)

### 定点修复和复验接口

向 `POST /api/agent/draft/review/repair` 提交 `sessionId`、`draftId`、`baseVersionNo`、选定的 `target` 审稿条目、作者提供的非空 `replacement`、原有 `evidence` 及审稿报告的 `evidenceFingerprint`。服务端核对版本、位置和原句，并按来源 ID 排序后重新计算资料指纹。原资料发生变化时，先用新资料取得审稿报告。

候选正文由基准正文前缀、替换文本和基准正文后缀直接拼接。响应中的 `change` 给出替换前后的文字、共同起点和各自的结束下标。复验读取完整候选正文、原问题和同一份资料，审查替换后的完整断言及正文中复用同一结论或数据口径的文字。复验报告的下标对应响应中的候选正文，普通审稿报告则对应基准正文。

| 复验状态 | 返回结果 |
| --- | --- |
| `VERIFIED` | 报告覆盖了完整替换内容，返回的相关条目均获得支持。保存一版待采用候选并返回 `candidateVersionNo`，由作者通过已有采用接口确认。 |
| `UNRESOLVED` | 替换后的目标或报告中的相关断言仍缺依据。返回预览、差异和应处理的问题。 |
| `TARGET_NOT_CHECKED` | 报告遗漏了完整替换内容。返回预览和已有报告供作者检查。 |

标题、摘要和选区外正文保持基准稿内容。候选保存仍使用 Article 服务的版本检查，基准稿在复验期间变化时会拒绝保存。当前接口处理正文中的一处替换。 [稿件修复服务](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/DraftRevisionService.java)

### 修复运行持久化和重试

修复请求可带标准 UUID 格式的 `operationId`，响应也会返回该值。省略时由服务端根据请求快照生成稳定 ID。重新提交相同输入和 ID 会恢复未完成的运行，或直接返回已提交的差异、复验报告与候选版本。相同草稿下的操作 ID 绑定原始输入。作者要用新输入或重新运行模型时，可提交新的 UUID。重试仍需要通过当前会话的草稿访问检查。

Article 服务在 `article_draft_repair_run` 保存操作 ID、基准版本及输入快照。开始与完成各自使用短事务，模型复验在事务外执行。完成事务锁定草稿和运行记录，核对基准版本，只在复验通过时创建候选，并把结果与候选版本一起提交。并发重试可能各自复验，只有首先提交的结果会被采用为该运行的持久化结果。重放已完成运行读取历史结果，后续采用仍由 Article 的基准版本检查约束。

已有 Article 数据库先执行修复运行迁移，再更新服务。新库按项目 `create.sql` 初始化。当前恢复通过重发原请求触发。 [数据库迁移](../chat-book-cloud-article/src/main/resources/db/migrate-draft-repair-run.sql) · [事务实现](../chat-book-cloud-article/src/main/java/com/putl/articleservice/service/impl/DraftServiceImpl.java)

### 创作工作台中的审稿和采用

已有草稿在 AI 创作会话的「审稿与修改草稿」中展示。作者可添加资料名称、版本、原文与来源位置，或直接审查正文以定位待补证断言。界面展示基准版本、正文行号、原句、结论和证据引文。审稿后编辑资料会停用原报告的修复按钮，重新审稿后可选择断言及提交替换内容。

复验沿用原报告的资料快照与指纹，展示替换前后、相关断言及待补证问题。只有持有可采用版本号的通过结果才进入已有候选采用流程。采用后显示当前版本，旧基准报告随即退出可编辑状态。切换会话会清空这些工作台状态，后台持久化的修复结果可由相同 API 请求重放。 [证据审稿面板](../chat-book-ui-blog/src/views/creator/components/agent/DraftEvidenceReviewPanel.vue) · [标注样例](writing-harness-review-fixture.md)

## 提示词 文章与整本书的执行粒度

| 写作规模 | 模型收到什么 | 流程保存什么 | 完成条件 |
| --- | --- | --- | --- |
| 一条提示词 | 作者意图、写作范围、风格样例和输出格式。编辑时附带选区及当前版本。 | 模板版本、输入快照、模型配置、候选文本。 | 格式与编辑范围通过检查，候选可供作者查看。 |
| 一篇文章 | 已确认的写作计划、目标小节、对应素材、相邻段落需要承接的内容。 | 节计划、节候选、素材引用和检查结果。装配后保存现有文章草稿。 | 各节回答了自己的问题，文章结构完整，引用可回查，作者能只重写某一节。 |
| 一本书 | 全书定位、当前章和节的任务、已批准的术语或事实、相邻章交接、相关原文。 | 书级计划版本、章与节的依赖、已采用正文、共享记录、审查问题和发布快照。 | 章节连贯，术语与案例一致，全书检查通过，可以按冻结的章节版本重现同一次导出。 |

同一个 `ModelTask` 可以按需渲染风格与输出要求，但单元的目标和引用范围应来自持久化计划。对每次生成记录模板版本与产物引用，可以用同一计划和来源对照不同模板的表现。

## 文章闭环的最小设计

```mermaid
flowchart LR
    A[作者确认计划] --> B[读取当前小节和素材]
    B --> C[生成小节候选]
    C --> D[检查结构和依据]
    D -->|有可修复问题| C
    D -->|通过| E[保存小节版本]
    E --> F[装配与通读]
    F -->|指定小节返修| B
    F -->|通过| G[写入文章草稿]
```

1. **生成计划。** 继续使用现有确认入口。将文章大纲投影为有稳定 ID 的节。每节包含顺序、要回答的问题、要使用的素材 ID 和应达到的完成条件。作者重排章节时保留 ID。旧文章继续按现有 `WritingPlan` 读取，转换时保留原始顺序与文本。
2. **按节组装上下文。** 优先注入本节目标、作者确认的约束和必要原文，再按预算补入前后节的交接信息及风格样例。把素材存为有 ID 的记录，保留来源链接或文件引用、页码或段落位置、摘录、核实状态。正文候选记录实际使用的素材，方便检查及后续追踪。
3. **校验与返修。** 程序检查 schema、必含小节和引用 ID。模型按编辑标准检查问题是否回答、证据是否支撑对应句子、段落是否偏题。问题记录严重性、单元 ID、段落位置和建议动作。自动重试有次数与成本上限，超限保留候选与问题，交给作者处理。
4. **装配与采用。** 按节版本装配现有的文章标题、摘要与正文。装配后的通读重点检查重复、转场、论证顺序与漏答问题，优先回到有问题的小节修改。作者确认文章稿件时沿用已有的版本冲突保护。

## 整本书的状态与恢复

书稿采用 `Book → Chapter → Section`。书层保存定位、目标读者和术语规范。章层保存本章问题、前置知识和交接项。节层保存候选、已采用正文及检查结果。跨章有效的记录单独带版本和来源，例如技术书里的术语定义、贯穿案例参数和关键断言。作者或审核步骤采用新记录后，后续章节才能把它当作约束。

| 需要持久化的对象 | 最低信息 |
| --- | --- |
| 计划版本 | 书稿 ID、版本、有序章节树、稳定单元 ID、单元之间的显式依赖、作者确认状态。 |
| 写作单元版本 | 单元 ID、正文基准版本、采用的计划及依赖版本、引用的资料版本、候选正文和审查结果。 |
| 运行检查点 | 单元与任务类型、所需输入版本、运行和尝试 ID、步骤状态、已生成产物、错误、token 与耗时。 |
| 导出清单 | 已确认计划、按顺序采用的章节版本、资料引用版本、审查通过的书稿版本。 |

**恢复与重试。** 运行步骤以单元和输入快照为粒度。一次逻辑任务的幂等键可包含项目、单元、任务类型、输入版本与生成意图 ID。调度重试沿用同一键，作者明确要求重新生成时建立新的生成意图。模型调用在事务外执行。保存候选时核对快照和运行归属，再提交候选与步骤完成记录。界面刷新时从持久化状态恢复。进程中断后重领未完成步骤，并保留已提交结果。

**修改影响。** 当作者更新共享术语、来源或上游正文时，沿已声明的引用关系标记受影响单元，保留已采用版本。普通文字润色若未改变对外约定，可以保留后续章节的审查结果。改动了共享约定时，重新检查直接依赖，再根据它们的变更向下游传播。并行只用于依赖已满足、相互独立的节点。采用候选前再次核对正文基准与依赖版本，以防旧结果覆盖新编辑。

例如写一本《面向后端开发者的消息队列实践》。全书约定贯穿案例使用订单事件，第 2 章给出事件字段，第 3 章用该字段讲消费者幂等，第 4 章在同一案例上讲重试。若作者把幂等标识从 `orderId` 改为 `eventId`，系统应列出引用该术语或示例的具体小节供复查。第 1 章只介绍消息队列的使用场景，可以继续沿用。导出时固定各章采用的版本及引用，以便复现同一稿件。

### 书稿清单校验与冻结

作者通过 Article 服务提交一份有序的书稿清单。每章固定 `draftId` 和 `versionNo`，使用已有草稿审阅与采用流程维护正文。共享术语以 `termId` 标识，名称与定义计算稳定指纹。已声明的引用携带审阅时的 `revision`。前置章节引用同时携带章节 ID、草稿 ID 和版本，并须在依赖章节之前出现。

| 请求 | 行为 |
| --- | --- |
| `POST /api/article/book/check` | 接收 `bookId`、`title`、`glossary` 和有序的 `chapters`。返回 `ready`、当前 `termRevisions`、分章问题及术语发现，指出哪些草稿或引用需复查。 |
| `POST /api/article/book/editions` | 校验同一份清单，读取作者当前采用版本与正文。通过后保存清单、渲染格式、SHA-256 与 UTF-8 Markdown，返回唯一的 `editionId`。 |
| `GET /api/article/book/editions/{editionId}` | 由版本所有者读取已冻结的清单和指纹。 |
| `GET /api/article/book/editions/{editionId}/markdown` | 下载该版本保存的 Markdown 字节。重复下载使用先前保存的内容。 |

`glossary` 项包括 `termId`、`name` 和 `definition`。章节项包含 `chapterId`、`title`、`draftId`、`versionNo`，以及可选的 `terms` 和 `prerequisites`。`terms` 项使用 `termId` 和 `revision`，`prerequisites` 项使用 `chapterId`、`draftId` 和 `versionNo`。首次可先检查草稿 ID 与版本，读取 `termRevisions` 后声明已经审阅的引用。术语变化使直接引用旧指纹的章节进入待复查状态。采用新的前置章节版本后，引用旧版的后续章节进入待复查状态。

已有 Article 数据库先执行书稿版本迁移。当前每次冻结形成一份作者私有的 Markdown 版本，并保存实际导出内容。清单由 API 调用方维护，章节状态依赖显式声明的引用和当前已采用正文。 [三章样稿](writing-harness-book-fixture.md) · [数据库迁移](../chat-book-cloud-article/src/main/resources/db/migrate-book-edition.sql) · [书稿接口](../chat-book-cloud-article/src/main/java/com/putl/articleservice/controller/BookManuscriptController.java)

### 整书术语复查

术语可配置 `canonicalForms` 和 `deprecatedForms`。术语名称本身也是规范词形，服务端排序、去重后计算术语指纹，兼容没有额外词形的旧术语。正文扫描使用与清单匹配的已采用章稿。草稿缺失或版本变化时仍检查声明的依赖。

| `terminologyFindings` 中的类型 | 触发条件 |
| --- | --- |
| `UNDECLARED_TERM` | 当前正文出现术语名称或规范词形，但章节未声明对该术语的依赖。 |
| `DEPRECATED_TERM_FORM` | 当前正文出现已登记的停用词形，章节声明了术语依赖时也会报告。 |

每章对同一术语的同一词形只报告首次出现，返回章节、草稿 ID、版本、命中文本及原始 Markdown 的 UTF-16 区间。匹配区分大小写，识别中英文相邻的标识符，并避免把 `orderIdCache` 中的 `orderId` 当作独立命中。检查覆盖原始正文，包括代码片段和引用，所以这些发现供作者复查。`ready` 取决于草稿版本和声明的依赖问题。冻结回执随原清单保存术语发现，作者凭版本 ID 读取冻结时保存的回执与 Markdown。 [术语检查实现](../chat-book-cloud-article/src/main/java/com/putl/articleservice/service/BookTerminologyCheck.java)

### 跨章证据追溯

书稿检查和冻结回执中的 `chapterEvidence` 绑定当前已采用章稿版本。优先读取作者保存的独立审稿（`origin: REVIEW`），其次读取和章稿版本精确匹配的成功修复（`origin: REPAIR`）。每条记录保存章稿版本、审稿归档或修复操作 ID、规则版本和证据指纹，以及可逐字回查的断言、UTF-16 原稿区间、解释和引文。服务端核对原文范围与已采用章稿，确认引文来自当时的资料摘录。

作者可在创作界面勾选「存为书稿依据」，或在审稿请求中传入 `archiveForBook: true`。报告包含可追溯引文，或本次审稿返回空的断言清单时，服务端锁定当前草稿，核对作者和版本，再保存并返回 `archiveId`。没有断言的报告可用于记录移除可核实陈述后的复查。同版后续归档供下一次书稿检查使用。现有 Article 数据库需已执行 [独立审稿迁移](../chat-book-cloud-article/src/main/resources/db/migrate-draft-review.sql)。

缺少当版报告时，沿已采用稿件的 `baseVersionNo` 查找上一次证据。标题、摘要与原始 Markdown 逐字相同才沿用该报告。追溯中 `versionNo` 是本次章稿版本，`reviewedVersionNo` 是原审稿对应的章稿版本。旧冻结回执缺少该字段时按自身章稿版本读取。已审稿的上下文变化时，清单以 `EVIDENCE_REVIEW_REQUIRED` 标出章号、原审稿版及当前版，暂停冻结直至新版复查存档。审稿规则 `evidence-support-v2` 将标题和摘要作为理解正文断言的上下文，问题区间仍指向 Markdown 正文。

清单可通过 `sources: [{"sourceId":"benchmark","version":"v2"}]` 登记共享来源当前版本。已追溯的引文仍使用旧版时，检查在引用章节报告 `SOURCE_CHANGED`，指出旧版和登记版本并阻止新冻结。来源 ID 由调用方跨章统一使用。已冻结版本保存原回执、引文和 Markdown，可按原 `editionId` 回查。 [证据追溯实现](../chat-book-cloud-article/src/main/java/com/putl/articleservice/service/BookEvidenceTrace.java) · [验收样稿](writing-harness-book-fixture.md#共享来源修订与历史追溯)

### 跨章数值事实

作者可在书稿清单的章节项中增加 `facts`。每条标注包含 `factId`、`scope`、`unit`、`value`、`versionNo`、`startOffset`、`endOffset` 和 `quote`。调用方使用一致的事实 ID、口径和单位，口径应区分实验、适用条件和时间。数值以字符串提交，支持带符号的十进制。区间以当前已采用章稿的原始 Markdown 为准，使用 UTF-16 左闭右开下标。书稿检查会核对审阅版号、逐字引语及其中的完整数值。过期或无效标注通过 `issues` 返回。

相同事实 ID、口径及单位的标注才参与同一组比较。不同章稿的值发生分歧时，`factConflicts` 返回该组的章节 ID、草稿 ID、版本、原句区间及数值，`ready` 设为 false 并阻止冻结。数值按十进制比较，`40` 与 `40.0` 等值。单位需由作者统一。成功冻结的清单保存原标注，早期没有 `facts` 的清单按空列表读取。 [W3C Data Cube](https://www.w3.org/TR/vocab-data-cube/) · [事实冲突验收样稿](writing-harness-book-fixture.md#跨章数值事实冲突)

#### 章稿事实标注提议

`POST /api/agent/draft/facts/propose` 接收关联的 `sessionId`、`draftId`、`baseVersionNo` 及事实目录 `catalogue`。目录声明唯一的 `factId`、`scope`、`unit` 组合，`description` 指明测量对象、适用条件和应排除的陈述。模型按目录从正文提议原句与数值。

服务端核对事实组合、原句的唯一位置和完整十进制数值，用原始 Markdown 计算区间。被拒绝的模型条目在 `rejected` 给出下标及原因。返回 `proposals` 可在作者核实口径、单位与原句后复制到对应章稿的 `facts`。提议接口只读，调用前后核对关联关系与章稿版本。报告还包含规则版本及模型返回的用量与时延，供后续评测。 [提议评测样稿](writing-harness-book-fixture.md#章稿事实提议评测)

创作工作台的「书稿数值标注」显示当前章稿的提议、原句行号和被拒绝原因。提议默认待确认，作者逐条勾选后可复制章节 `facts` 数组。目录改动会清空勾选，切换会话或采用新版本会清除旧结果。章节标注由作者带入书稿清单后随冻结版保存。 [工作台验收](writing-harness-book-fixture.md#工作台确认章稿数值标注)

创作中心的「书稿检查」接收现有清单 JSON。选择目标章稿后可将工作台复制的 `facts` 数组并入清单，客户端核对该章稿版本并跳过重复标注。提交检查时，Article 用作者当前已采用的正文复核引语。检查页显示冲突各端的章节标题、草稿版本、数值、原句及 UTF-16 位置。任何清单编辑都会使前一次报告失效。 [整书检查验收](writing-harness-book-fixture.md#整书检查和原句回查)

在检查页通过后，作者可冻结刚检查的那份清单。冻结仍由 Article 复核章稿版本和依赖，并返回独立的版本 ID。历史版本页面可从成功回执打开或按版本 ID 回查，显示冻结章稿、标注、审稿引文与 SHA-256，并按同一版本 ID 下载原始 Markdown。 [冻结验收](writing-harness-book-fixture.md#工作台冻结和历史回查)

离线评测接受按样本 ID 保存的接口响应。一个正确提议需要匹配作者标注的事实 ID、口径、单位及十进制值，并覆盖原句区间。提议和标注一对一匹配，提议的重复项计入误提。报告保留每个样本的命中、误提、漏提、服务端拒绝原因、模型用量及两份输入的 SHA-256。服务端拒绝单独计数，准确率统计以作者实际收到的提议为准。 [离线评测命令](writing-harness-book-fixture.md#章稿事实提议评测)

## 按节首稿接入与评估

确认计划后，作者可在工作台选择「按节生成首稿」。HTTP 首稿请求与 WebSocket 的 `artifact.generate` 均接受 `generationMode: SECTIONAL`，省略时使用原先的一次生成流程。按节路径依照确认版 `outline` 的顺序为每个条目生成节任务，节 ID 在本计划版本内按位置确定。使用固定计划、本节目标及上一节简短摘要来组装上下文。文章标题取自计划目标，整篇摘要由已有摘要任务生成。

节规则 `sectional-v2` 通过 CommonMark 结构检查确认单行纯文本标题、非空正文、节内顶层标题和装配边界。可独立解析的三级小标题、代码块与引语可保留。初次候选有问题时，将候选和带原文行号的问题传入一次返修，再按同一规则复验。节未通过时结束运行，WebSocket 失败事件带节 ID 和问题列表。 [结构检查](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionDraftQuality.java)

节复验在结构通过后用独立审稿调用核对该节目标和正文断言。确认版材料按原顺序编号，当前计划版本随引文记录。服务端逐字校对模型返回的断言和引文。目标漏答、材料不足或缺失、无法核对的报告均进入同一个单次返修流程。模型负责识别断言及证据是否支持其口径。合并两条曾各自使用 `sectional-v3` 的开发线后，使用 `sectional-v4` 写入检查点，使两类旧检查点均需经过当前规则后才能沿用。 [节内容复验](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionContentReview.java)

每节通过结构和内容检查后，先写入 Agent 库，再发预览。检查点按会话 ID、确认版计划、节规则版本和节序唯一定位。并发写入保留首份已提交结果，后续节统一读取该结果的摘要。重试时先重放已有节，模型从首个缺失节继续。旧规则的检查点从首节起连续复查，仍通过且与当前结果相同的节可以沿用。分歧之后使用新前序摘要生成。摘要仍在整篇装配后重新生成。整篇完成后沿用首稿提交事务，核对计划版本并复用已关联的草稿。失败或取消只留下通过检查的节产物，完整稿件才有 Article 草稿版本。缺少检查点表的 Agent 库需执行现有迁移。 [按节首稿实现](../chat-book-cloud-agent/src/main/java/com/putl/agentservice/draft/SectionalFirstDraft.java) · [Agent 数据库迁移](../chat-book-cloud-agent/src/main/resources/db/migrate-first-draft-section.sql)

1. 单节复验已覆盖结构、目标及计划材料。流式阶段事件包含节 ID、节序和是否恢复该节，重试通过已有首稿入口触发。书级计划可投影为待确认的章计划，再按章生成草稿。
2. 用一份带来源的技术文章先验证闭环，再用共享同一案例的三章样稿验证书级计划、术语和依赖。正文版本与导出清单跑通后，再用完整书长验证审查覆盖、断点恢复和成本。
3. 固定模型、资料和请求，对照三组方案。A 使用现有一次性首稿，B 使用已确认计划按节生成，C 在 B 上增加共享记录、来源核验与返修。先记录计划完成率、可核验断言的来源覆盖率、跨节或跨章冲突数、作者修改时间、总 token 和耗时。盲评结构、连贯性和语言质量，观察成本增加是否换来更少的人工编辑。
4. 加入三个故障场景。生成中断并重启时，已经提交的节不重复入库。重复投递同一次任务时，只留下一个候选。作者更新基准版本或共享约定后，旧候选无法覆盖新稿，界面列出需要复查的单元。

### 书级计划投影和逐章生成

`POST /api/agent/book/plan/preview` 接受书级计划，返回目录顺序下各章的 `WritingPlan`。书名和书级目标用于约束章稿，章节标题仍是稿件标题。共享及章级资料进入材料，前置章标题与职责用于划清讲解范围。先导章节必须出现在引用它的章节之前。作者可通过现有会话 API 保存并确认各章计划。

`POST /api/agent/book/draft/generate` 每次接收同一份书级计划、目标章节 ID、章计划会话 ID 和确认版本。服务端按当前请求重新投影并与确认内容比较，匹配时沿用 `SECTIONAL` 生成。章级提交及节检查点归属该会话和版本。中断后调用方可以继续请求同一章，已有草稿时读取当前已采用版本。返回章节、草稿及版本标识，以及前置章节 ID。作者可在章计划的 `prerequisiteVersions` 中提交完整的前置章版本列表，每项包含 `chapterId`、`draftId` 和 `versionNo`。这些引用进入章计划的写作约束，且在确认后固定。生成前核对前置稿归属、来源章计划及当前采用版本。成功回执的 `prerequisites` 可直接带入书稿清单。省略版本列表的计划仍由作者手工组装引用。

整书检查从同一数据库快照比较前置引用、清单和当前采用版本。直接过期的边返回 `CHAPTER_CHANGED`，通过有效前置边间接受影响的章节返回 `CHAPTER_RECHECK_REQUIRED`，并指向需先复验的前置章。两类问题均阻止冻结。版号是依赖约束。内容复验使用从前置章采用版本选出的有定位的摘录。

#### 前置章内容复验

`POST /api/agent/book/draft/recheck` 使用生成时的书级计划、目标章 ID、会话 ID 和确认计划版本，再提交当前待审的 `draftId`、`baseVersionNo`。通过 `excerpts` 选择一个或多个直接前置章的 `chapterId`、`draftId`、`versionNo`、`startOffset` 和 `endOffset`。每章可选一个非空摘录，所有摘录最多 24,000 个 UTF-16 代码单元。区间以已采用的原始 Markdown 为准，左闭右开。

服务端从指定章稿读取原文，逐字校对审稿引文。复验前后核对目标稿和引用稿的采用版号，报告带章稿原句位置、引用范围、资料指纹和规则版本。前置稿可使用同一草稿的新版供复验，章计划仍保留生成时的约定。返回值供作者判断和采用，书稿清单仍需单独更新和检查。间接受影响的章可按目录顺序等待前置章复验，再用实际前置内容重查。

书稿检查页为同一前置草稿的直接版号变化提供复验入口。作者提供原来的 `book`、目标章 `sessionId` 和确认的 `planVersion`，界面从检查结果和清单带入双方草稿及版号。`POST /api/agent/book/draft/recheck/source` 接收复验请求的章稿与计划字段，再带入单个 `source`（`chapterId`、`draftId`、`versionNo`）。服务端核对归属、直接依赖、确认计划与采用版后，返回供选择的 Markdown。界面将选区映射到原始 UTF-16 范围，提交同一来源，展示下游断言和前置引文。编辑清单或切换选区会使相应的界面结果失效。 [页面验收](writing-harness-book-fixture.md#从书稿检查页启动复验)

整书阶段首先验证跨章改动的影响范围能否准确定位，再用完整书稿核对一致性、恢复和导出。文章首轮交付与后续验收见 [迭代目标与记录](writing-harness-iterations.md)。
