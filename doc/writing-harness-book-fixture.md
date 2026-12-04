# 三章样稿的版本和依赖验收

样稿《消息队列实践》复用三篇已采用的草稿。表中的版本是测试用版本，实操时请使用工作台显示的草稿 ID 与当前版本。

| 顺序 | 章节 ID | 标题与正文 | 已采用版本 | 声明的依赖 |
| --- | --- | --- | --- | --- |
| 1 | `overview` | 消息概览。说明消息生产、投递和消费。 | v1 | 无 |
| 2 | `consumer` | 消费幂等。消费者按 `orderId` 去重。 | v2 | 术语 `idempotency-key` |
| 3 | `retry` | 重试。重试沿用原 `orderId`。 | v3 | 术语 `idempotency-key`、`consumer` 的草稿 ID 与 v2 |

术语 `idempotency-key` 的名称为「幂等键」，初始定义为「按 orderId 去重。」。用书稿检查接口得到该定义的指纹，将指纹填入第 2、3 章的术语引用。章节依赖同时记录草稿 ID 和版本，避免换成另一篇恰好同版号的草稿后仍视为有效。

## 验收步骤

1. 将三章按表中顺序检查并冻结，记录返回的 `editionId` 和 `sha256`。下载 Markdown，确认三章顺序、正文和术语表。以 UTF-8 文件执行 `sha256sum`，结果应与回执一致。
2. 将共享变量改为 `eventId`，保留章节中的旧术语指纹。检查应给第 2、3 章报告 `TERM_CHANGED`，第 1 章保持通过。此时重新冻结应失败。作者复查后再记录新指纹。
3. 通过现有草稿流程采用第 2 章的新版本，并把书稿清单中的该章版本更新到新值。第 3 章若仍引用旧版第 2 章，应收到 `CHAPTER_CHANGED`。只有审阅确认后才更新第 3 章的前置引用。
4. 用第 1 步的 `editionId` 再下载，确认文件的 SHA-256 和字节与旧版本一致。第 2、3 步的最新状态仅影响新版本冻结。

## 未声明和停用词形

将规范词形设为 `eventId`，停用词形设为 `orderId`。第 1 章正文加入「示例按eventId去重」，依然省略术语引用，期望报告 `UNDECLARED_TERM`。第 2、3 章暂保留 `orderId`，更新它们声明中的术语指纹，期望报告 `DEPRECATED_TERM_FORM`。将第 1 章的 `eventId` 换成 `eventIdCache` 后，该章应无术语发现。对照报告给出的草稿版本与 UTF-16 区间，可以从原章稿取回对应原文。

真实数据库测试将第 1 章扩为含中英文和表情符号的长样稿，冻结超过 1 MiB 的 Markdown。重启服务后重放旧版本，比较下载字节和原冻结回执中的术语发现。

自动化验证覆盖三章样稿、同一术语影响两个章节、前置版本变化以及重启服务后重放旧稿。 [三章检查测试](../chat-book-cloud-article/src/test/java/com/putl/articleservice/service/BookManuscriptServiceTest.java) · [MySQL 持久化测试](../chat-book-cloud-article/src/test/java/com/putl/articleservice/service/impl/WritingPersistenceMysqlTest.java)

## 共享来源修订与历史追溯

1. 为消费章和重试章的定点复验提交共享来源 `benchmark` 的 `v1` 摘录，并采用通过复验的候选。概览章保留原草稿。用采用后的版本建立清单，在 `sources` 登记 `benchmark@v1`。
2. 检查 `chapterEvidence`，确认消费章和重试章的记录指向已采用版本、具体断言区间和原始引文。冻结后保存 `editionId` 和下载文件的 SHA-256。
3. 将同一清单的共享来源登记为 `benchmark@v2`，检查应为引用旧版的章稿报告 `SOURCE_CHANGED`。通过旧 `editionId` 读取回执和 Markdown，确认仍能回查 `v1` 的引文，下载内容对应原 SHA-256。
4. 在当前章稿上用 `benchmark@v2` 独立审稿并勾选「存为书稿依据」。确认成功保存后，章稿版本应仍为原版，新检查使用 `origin: REVIEW` 和新引文。旧版回执仍可回查之前冻结的引文。

## 章稿改版后的证据复查

1. 冻结含审稿依据的章稿，再创建一份含其他来源版本的修复候选，暂不采用。采用一份仅改标题的普通候选。清单应只报告已审稿章的 `EVIDENCE_REVIEW_REQUIRED`，跳过未采用的修复候选。
2. 将章稿恢复为上次审稿时的标题、摘要和正文。新冻结回执应指向当前采用版和原审稿版。将共享资料登记为较新版本后，应继续报告 `SOURCE_CHANGED`。
3. 保留原句并更改其后的适用条件，再采用一次内容相同的候选。复查状态应跨版本保留并阻止冻结。用新版资料重新审稿并归档后，可以冻结。若作者删除了可核实的陈述，可归档返回空断言清单的新版复查。
4. 重启服务后读取第一步保存的清单，核对原审稿引文和来源版本。

## 跨章数值事实冲突

用实验、汇总和突发负载三章检查同一观测的多处表述。表中的口径是调用方在清单中统一的标识。

| 章 ID | 原句 | 事实 ID | 口径 | 单位 | 标注值 |
| --- | --- | --- | --- | --- | --- |
| `experiment` | 固定负载下 P95 延迟为 40 ms。 | `p95-latency` | `trial-1-fixed` | `ms` | `40` |
| `summary` | 同次测试测得 P95 延迟为 45 ms。 | `p95-latency` | `trial-1-fixed` | `ms` | `45` |
| `burst` | 突发负载下 P95 延迟为 60 ms。 | `p95-latency` | `trial-1-burst` | `ms` | `60` |

1. 为三章分别在 `facts` 传入表中的字段、当前 `versionNo`、原句 `quote` 及其 UTF-16 起止位置。检查产生一组冲突，定位实验和汇总章，拒绝冻结。
2. 将汇总章的 `45` 改为 `40.0` 并采用。更新章节版本但保留旧标注时，应返回 `FACT_VERSION_CHANGED`。用新版本、原句和数值更新标注后允许冻结。
3. 再次改稿后读回前一步冻结的清单，应仍包含当时的原句、数值及位置。

## 章稿事实提议评测

[数值提议标注样本](../chat-book-cloud-agent/src/test/resources/writing/chapter-numeric-facts.json) 给出共享事实目录、四种 Markdown 输入与预期标注。样本覆盖直接陈述、等值改写、冲突数值，以及目标值和不同负载的负例。用真实模型复验时，为每个样本建立已采用草稿，按相同目录请求提议。保存每个样本的完整 API 响应，将其作为以样本 ID 为键的 JSON 对象传入脚本。响应缺失或 API 调用失败时，评测以退出码 2 结束。

在仓库根目录重放已提交的模拟响应。

```sh
python3 chat-book-cloud-agent/tools/evaluate_numeric_facts.py \
  chat-book-cloud-agent/src/test/resources/writing/chapter-numeric-facts.json \
  chat-book-cloud-agent/src/test/resources/writing/chapter-numeric-facts-synthetic-responses.json
```

脚本输出 JSON，逐条列出命中、误提、漏提及其在原输入数组中的下标。人工标注的 `quote` 在原文重复时，需要指定 `startOffset` 和 `endOffset`。扩展引语须完整覆盖标注区间，提议与标注分别最多使用一次。模拟响应包含一个错误口径、一次重复提议和一个漏提，预期结果为正确 2、误提 2、漏提 1。用量汇总包含实际提供各项用量的样本数，缺失值保留为未知。

将人工核实的标注复制到整书清单，实验稿分别与等值汇总和冲突汇总配对。前者应通过，后者应定位到两个原句。模拟响应只用于验证评测流程，真实模型和授权语料的准确率、耗时及成本需独立测量。

## 工作台确认章稿数值标注

1. 在写作状态下打开「审稿与修改草稿」中的「书稿数值标注」。填写共享事实目录，点击「提议数值标注」。
2. 对照当前版本、原句行号及口径，逐条勾选要采用的标注。复制已确认的 JSON 数组到书稿清单对应章节的 `facts` 字段。剪贴板不可用时，可在只读文本框中手动复制。
3. 编辑口径时，界面应隐藏之前的导出。采用新草稿版或切换会话后应重新提议。用现有书稿检查接口校验填入的章节标注。

## 整书检查和原句回查

1. 从创作中心打开「书稿检查」，或在复制标注后打开工作台的「前往书稿检查导入」。粘贴现有书稿清单 JSON。
2. 在「导入已确认的章节标注」选择对应章稿和版本，将复制的 `facts` 数组并入该章。重复导入同一数组应提示这些标注已在清单中。若章稿已采用新版，旧版标注应被拒绝。
3. 并入相同口径的实验章和汇总章标注，点击「检查书稿」。若分别写 `40 ms` 和 `45 ms`，报告应显示两处原句、草稿及版本和原始 Markdown 区间。
4. 修改清单后，旧报告应消失。更新章稿及其标注后再次检查，再在工作台冻结通过的清单。

## 工作台冻结和历史回查

1. 打开「书稿检查」并提交对齐的章稿清单。检查通过后，点击「冻结书稿」保存该次清单，打开返回的冻结回执。修改清单后须重新检查，冻结期间服务端仍会校验章稿版本。
2. 展开历史回执中的章节，核对当时的草稿版本、标注原句和审稿依据。复制版本 ID，可在「回查历史版本」再次打开回执。
3. 下载 Markdown，对文件运行 `sha256sum` 并核对回执的 SHA-256。采用新版章稿后，以旧版本 ID 再下载一次，核对字节和引文。

## 从书级计划到三章首稿

以投递、重试、案例作为三章，向 `POST /api/agent/book/plan/preview` 提交以下书级计划。

```json
{
  "bookId": "delivery-guide",
  "title": "消息可靠性指南",
  "goal": "解释应用怎样发现、恢复和验证投递失败",
  "audience": "后端开发者",
  "materials": ["案例约定。每次重试继续使用原事件 ID。"],
  "styleRules": ["区分项目约定与普遍结论。"],
  "chapters": [
    {"chapterId": "send", "title": "投递", "goal": "说明投递和失败信号", "outline": ["区分收到请求与完成投递"]},
    {"chapterId": "retry", "title": "重试", "goal": "说明恢复策略", "outline": ["解释重试时机", "解释沿用事件 ID 的作用"], "prerequisites": ["send"]},
    {"chapterId": "case", "title": "案例", "goal": "用统一案例串起完整流程", "outline": ["按事件时间线复盘失败和恢复"], "prerequisites": ["send", "retry"]}
  ]
}
```

1. 为三章各建一个 Agent 会话。取预览返回的各章 `plan`，分别提交到 `POST /api/agent/session/plan`，再通过 `POST /api/agent/session/plan/confirm` 确认保存后的版本。
2. 按目录顺序调用 `POST /api/agent/book/draft/generate`。请求体含 `book`、`chapterId`、`sessionId`、`planVersion`。其中 `book` 是上述同一输入。先用第一章会话请求第二章，应返回章计划不匹配。
3. 模拟第二章第二节中断。以原参数重新请求第二章，检查首节复用和第二节补写。再次提交第一章，核对 `draftId` 不变。若作者已经采用新版本，回执显示当前版本。
4. 把三章回执中的 `chapterId`、`title`、`draftId`、`versionNo` 按顺序放入整书检查清单。用 `prerequisiteChapterIds` 在该批回执中查找前置章节的草稿 ID 和版本，填写清单 `prerequisites`。再按整书检查流程验证版本和引用。
