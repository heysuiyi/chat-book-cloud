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
