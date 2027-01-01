# AI 共创从计划到送审的联调

这条用例验证[写作画布和工具审批](article-workspaces.md)能否把同一份计划变成一篇待审核的文章。使用独立的测试库和账号，保持后台待审核状态。全程通过博客前端操作，最后用管理端和只读查询核对。

## 准备

- 启动博客前端、网关、用户、聊天、Agent 和文章服务，确认登录和 WebSocket 连接可用。测试账号需要能够创作和送审，核对审核列表的账号需要审核权限。
- 在模型管理中配置可实际生成内容的渠道，验证对话、首稿、审稿和摘要涉及的模型。模型目录查询成功后还要试一次生成。若生成接口返回 HTTP 402，先检查渠道余额或计费状态。
- 从 `/creative/agent` 进入空工作区，选择「由我确认」，新开对话，暂不选用已有文章。记录会话 ID，核对模型请求日志或调用记录。从菜单选择工具可跳过判断意图的模型调用。确认后的自动续答单独记录模型用量。

## 操作与验收

在聊天框中发送以下请求。

> 为后端初学者写一篇约 350 字短文《HTTP 重试预算》。以总时限 800 ms、首次请求 300 ms、退避 100 ms 为假设例子，分三节解释预算、计算和幂等性。请先创建并保存 Markdown 写作计划，等我确认，再生成首稿。

| 操作 | 检查点 |
| --- | --- |
| 核对计划卡，确认保存 | 确认前没有已保存计划。确认后在大纲看到计划 v1，尚未创建文章。输入框出现可修改的首稿建议 |
| 发送首稿请求，确认生成，中途停止 | 已保存计划仍在，没有创建文章或工作稿。再次确认时，作者另外输入的文字不会被清除 |
| 完成首稿 | 只有一篇文章，工作稿的来源是当前会话和已确认的计划。画布显示 v1 |
| 要求精确替换首句，附上实际原句和新句 | 核对差异，确认前正文不变。采纳后仅首句改变，版本为 v2 |
| 在画布修正计算示例，保留三节标题 | 剩余预算应为 800 − 300 − 100 = 400 ms。等待自动保存后手动保存，内容相同应保持 v3 |
| 在空输入框用工具菜单发起审稿，确认执行 | 报告标出 v3，结果与本轮工具回执一致。空问题清单仍需人工核实，不能引用已删除的旧算例作为当前正文 |
| 在未填写作者标签时发起「提交发布」 | 只读核对面板禁止确认送审。通过「在画布中编辑发布信息」添加标签、分类和创作声明，使用「AI 提取摘要」，返回画布 |
| 等待保存，重新核对当前版本 | v3 的确认卡无法提交新版。点「重新核对」后需要重新确认，检查版本、摘要、标签和声明，再点「确认送审」 |
| 刷新对话，核对管理端待审核列表与正文 | 文章为待审核，只能读取计划和稿件。待审核列表只出现一次，预览包含改后的首句和 400 ms 算例，未公开 |

连续修改发布信息时，自动保存可能产生多个版本。下列检查以画布最终保存的版本为准。

## 核对审批后续答与恢复

用另一份可丢弃的测试稿，在「由我确认」模式下操作。

1. 发送「把开头改短，再检查标题」。待确认时刷新页面，核对卡片仍指向原版本，当前会话不能发送新任务或新建分支，其他会话可正常使用。
2. 确认改稿。检查稿件只增加一个版本，助手继续检查标题。若提议修改标题，必须再出现一张卡。取消该卡后应能继续聊天，标题保持不变。
3. 再次发起一次修改，等业务操作成功后中断续答。重新打开原会话，点击「操作已完成，继续回复」。核对回复接续原任务，已成功的修改没有再次执行。

## 单独核对完全访问

使用另一份可丢弃的测试稿，避免改变上面送审的版本。记录初始权限，测试后切回原选择。联调不需要真实发布、下架或删除。

1. 在「由我确认」下发送「把第一段的‘重试三次’改成‘最多重试三次’」。核对卡片中的原文与基准版本，先保持待确认。测试稿中这处原文应当唯一。
2. 在输入框下方选择「完全访问」，先取消风险提示并核对权限未变，再次选择并确认。切换对话、刷新、重新登录，同一账号仍显示完全访问。旧卡仍等待决定，拒绝旧卡后稿件版本不变。
3. 重发同一句改稿请求。核对活动从进行中变为完成，稿件只新增一个版本，画布与回执版本相同，未出现新卡。切换回「由我确认」后，再次改稿会要求确认。
4. 重新开启「完全访问」。用「＋」添加测试资料并请求按资料改稿。核对聊天帧仅携带一次性引用，下一条消息不附带资料。未添加文件时再请求按项目资料改稿，应提示补充，稿件版本不变。
5. 两个窗口使用同一账号。在一个窗口切回「由我确认」，另一个窗口恢复焦点后应同步显示。若旧窗口赶在同步前带着完全访问发出请求，服务端应拒绝，文章版本不变。

## 核对 Responses 渠道的思考摘要

以 GPT-6 Luna 为例，在 Agent 服务临时设置 `logging.level.com.putl.agentservice.client.engine.provider.OpenAiModelProvider=DEBUG`，观察一条正常的高档思考对话即可。按实例、线程、渠道和公开模型 ID 对照同一次调用的两条日志。一个会话可能调用多次模型。核对后恢复原日志级别。这两条日志不记录提示词、正文、思考文本或摘要原文。

- `Responses stream request` 中的 `requestSummary=true` 表示发出了 `reasoning.summary=auto`。若为 `false`，检查思考是否关闭、调用方是否订阅摘要，以及渠道是否曾明确拒绝摘要参数。拒绝记录按渠道和上游模型缓存 10 分钟。
- `Responses stream completed` 中的 `summarySources` 列出携带非空公开摘要的事件类型，`summaryParts` 是去重后的摘要段数。只有 `response.completed` 时，摘要会在回复结束时出现。展开消息活动，再刷新会话，核对摘要没有重复且正文独立。
- `reasoningTextSeen=true` 只说明收到了 `response.reasoning_text.delta` 事件。当前仅本地小砚在开启思考时展示该内容。其他模型使用公开摘要。即使请求了摘要，模型也可能返回空数组或不返回推理项，详见 [OpenAI 思考摘要说明](https://developers.openai.com/api/docs/guides/reasoning#reasoning-summaries)。

## 从两端核对

在管理端核对 `POST /api/article/adminArticlePage` 的列表和 `GET /api/article/admin/review/{articleId}/content` 的正文。仅在两个测试库位于同一个 MySQL 实例时使用下面的跨库查询，替换示例会话 ID。

```sql
SET @session_id = 2;
SELECT s.id AS session_id, s.model, p.version AS plan_version,
       a.id AS article_id, d.id AS draft_id, d.current_version_no,
       a.status, a.first_published_at, r.version_no AS submitted_version,
       r.result_status, COUNT(r.approval_id) AS receipts
FROM chat_book_agent.agent_session s
JOIN chat_book_article.article_draft d
  ON d.id = s.target_draft_id AND d.source_session_id = s.id
JOIN chat_book_agent.agent_plan_document p
  ON p.session_id = s.id AND p.version = d.source_plan_version
JOIN chat_book_article.article a
  ON a.id = s.target_article_id AND a.workspace_draft_id = d.id
LEFT JOIN chat_book_article.article_publication_approval r
  ON r.article_id = a.id AND r.draft_id = d.id
WHERE s.id = @session_id
GROUP BY s.id, s.model, p.version, a.id, d.id, d.current_version_no,
         a.status, a.first_published_at, r.version_no, r.result_status;
```

本次本地实测使用 `qwen3-4b-instruct-2507`。会话 2 的计划 v1 生成了文章 1，最终查询仅返回一行。工作稿和送审版本都是 v4，`status = 1`，`result_status = PENDING_REVIEW`，`receipts = 1`，`first_published_at` 为空。未执行审核通过或公开发布。
