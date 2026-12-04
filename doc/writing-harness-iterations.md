# Writing Harness 迭代目标与记录

调研基线见 [Writing Harness 设计调研](writing-harness-design.md)。先在已有文章草稿上实现审稿、定点修复和复验。一次运行绑定写作计划与基准稿，产出候选稿、修改差异和可定位的校验报告。再把文章闭环复用到章节，用共享案例的三章样稿验证术语一致性、章节依赖和版本化导出，最后扩展到完整书稿。

## 每轮执行

1. 核对工作分支、最近提交与本文件。根据上一轮的验收条件重新检查结果。还有遗留项时优先补齐，记录尚未验证的部分。
2. 从下列目标选一个可验证的切片，按需阅读现有实现和相关一手资料，将设计结论和取舍写入本轮记录。
3. 实现并验证本轮版本。记录测试命令、结果和后续任务，提交本轮代码及文档。运行重叠时只继续已有迭代，避免同时修改同一工作树。
4. 全部目标通过后，记录最终验证结果并结束定时迭代。若遇到阻塞，记录具体原因与可继续的范围。

## 实施顺序

| 轮次 | 交付 | 验收 |
| --- | --- | --- |
| 1 | 由服务端推进现有草稿改写 | 保留基准版本与作者采用流程。模型只生成候选和独立评审，失败意见进入返工，达到预算后不返回未经校验的候选。 |
| 2 | 可定位的审稿与证据报告 | 对已有稿件先审稿，为问题绑定位置、规则、证据版本和支持状态。覆盖原文存在但结论超出来源，以及来源暂时缺失的场景。 |
| 3 | 定点修复、候选差异与复验 | 修改指定范围，确定性检查受保护内容，展示候选差异，复验检查原问题及其相关表述。 |
| 4 | 持久化与文章闭环验收 | 中断后恢复，重复投递复用候选，旧运行无法覆盖新稿。显示候选、校验、不足证据和作者采用状态。用人工标注样本对比漏报、误报、新问题、耗时与成本。 |
| 5 | 三章样稿与书级依赖 | 维护共享约定、检查变更影响范围，并用版本清单重现导出。 |
| 6 | 完整书稿验收 | 验证书长样稿的章节连贯、来源和术语一致、断点恢复与导出，并记录质量和成本。 |

## 第 1 轮 服务端改写与复验

上一轮已完成仓库拉取和架构调研。检查现有版本化改写后，发现旧循环将 `READ_DRAFT`、`VALIDATE`、`FINISH` 这些唯一合法动作也交给模型确认。根据用户给出的已有草稿优先方案，本轮复用现有改写和采用接口，由服务端读取授权原稿、编排候选生成和评审、判断是否通过。

Claude Code 的工作循环将上下文、执行和验证作为不同阶段。Anthropic 的长任务实验也采用生成和评估分工。对应到现有实现，服务端先做标题与正文格式检查，然后仅为可用候选运行独立评审。评审拒绝时，把候选和问题一起交给下一次生成。预算定为一次生成加一次返工，第一次通过需要两次模型调用，两次候选均进入评审时最多四次。 [Claude Code 工作原理](https://code.claude.com/docs/en/how-claude-code-works) · [Anthropic 长任务设计](https://www.anthropic.com/research/harness-design-long-running-apps)

**验收结果。** 在 JDK 17 下运行 `mvn -pl chat-book-cloud-agent -am test`，Agent 模块 62 项测试、上游模块 1 项测试共 63 项通过。改写测试验证首次通过只调用模型两次、修订收到上一版候选和问题、无效候选跳过评审，以及预算耗尽时拒绝返回未通过的稿件。现有草稿基准版本和采用测试通过。本轮使用测试替身验证模型交互，实际审稿质量留待人工标注样本验证。

**下轮入口。** 先复跑 Agent 测试，再实现针对已有草稿的可定位审稿报告。优先验证「提供了来源但缺少结论依据」和「来源缺失」两种情形，报告需带稿件版本、正文位置和证据引用。

## 第 2 轮 草稿证据审查报告

在独立目录复跑 `51a1fe3` 的 Agent reactor，JDK 17 下共 63 项测试通过。本轮接入 [只读审稿接口](writing-harness-design.md#草稿证据审查接口)，复用写作会话的草稿归属与基准版本检查。作者或客户端提供已有资料摘录，调用返回后由客户端持有报告。

FActScore 将长文本拆为可以单独核实的断言。FEVER 将有证据的判定与信息不足分开。ALCE 单独评估引用质量。对应到审稿接口，逐条记录 `SUPPORTED`、`INSUFFICIENT` 或 `MISSING`，并要求存在相关资料时返回实际引文。对断言和引文做逐字匹配能验证位置与来源归属，语义支持程度由评审模型判断。 [FActScore](https://aclanthology.org/2023.emnlp-main.741/) · [FEVER](https://aclanthology.org/N18-1074/) · [ALCE](https://aclanthology.org/2023.emnlp-main.398/)

**验收结果。** 在 JDK 17 下运行 `mvn -pl chat-book-cloud-agent -am test`，Agent 模块 66 项、上游模块 1 项共 67 项测试通过。测试覆盖审稿接口、范围过宽的断言、缺失来源、过期版本、未关联草稿和无法定位的断言或引文，并通过模拟模型响应验证真实的审稿请求编码与结果解析。

**下轮入口。** 先复跑 Agent 测试，再用报告中的基准版本和正文区间限定补丁。优先验证作者能查看差异、受保护内容保持一致、原批注可以用同一资料复验。资料检索、报告持久化和真实语料评估仍在后续范围。

## 第 3 轮 定点修复和复验

复跑 `fa9d8b0` 的 Agent reactor，JDK 17 下共 67 项测试通过。RARR 的修订实验把纠正证据不足的表述和保留原文字风格作为两个目标。RFC 6902 的 `test` 操作和 RFC 9110 的条件请求提供了应用前校验的设计参考。这里采用已有的 `baseVersionNo`，额外要求选区仍逐字匹配报告原句、资料指纹仍相同。 [RARR](https://aclanthology.org/2023.acl-long.910/) · [RFC 6902](https://www.rfc-editor.org/rfc/rfc6902.html#section-4.6) · [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html#name-if-match)

[定点修复接口](writing-harness-design.md#定点修复和复验接口) 接受作者提供的替换文本，服务端负责应用一次定点替换并给出差异。模型使用原报告的资料快照复验完整替换及正文相关断言。服务端要求完整替换获得明确的复验条目后才允许创建候选。未通过时返回未保存的预览和报告，作者可以调整替换文字或补证后再审。

**验收结果。** 在 JDK 17 下运行 `mvn -pl chat-book-cloud-agent -am test`，Agent 模块 71 项、上游模块 1 项共 72 项通过。新增测试覆盖 UTF-16 区间、受保护标题摘要与正文、多处复用的相关断言、复验遗漏目标、资料变更和保存时的版本冲突。模型判断使用测试替身，真实资料上的复验覆盖率尚待评估。

**下轮入口。** 先核验审稿与修复接口，然后持久化一次写作运行的输入快照、预览、校验状态和候选引用，优先验证中断可恢复、重复请求复用候选、基准过期拒绝写回。当前定点修复的候选版本沿用现有保存接口，运行结果仍随响应返回。

## 第 4 轮 修复运行持久化

复跑 `fc4ac2f` 的 Agent reactor，JDK 17 下共 72 项通过。本轮选择定点修复的持久化切片。AWS Builders’ Library 建议把调用方操作 ID 与原输入绑定，并将资源写入与幂等记录置于同一事务。MySQL 的锁定读可以在事务内序列化对同一行的检查和写入。对应到本项目，运行表与草稿版本表共用 Article 数据源，Agent 仅调度事务外的复验。 [AWS 幂等 API](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/) · [MySQL 锁定读](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking-reads.html)

重复提交同一个修复操作时，已保存的候选及报告可直接重放。未完成的操作沿既有基准和资料重新复验，复验期间基准更新会拒绝写回。实现与迁移见 [修复运行持久化和重试](writing-harness-design.md#修复运行持久化和重试)。

**验收结果。** 在 JDK 17 下运行 `mvn -pl chat-book-cloud-agent,chat-book-cloud-article -am test`，共 103 项通过。临时 MySQL 8.0 库从上一轮 Article 表结构迁移，并执行了两次迁移验证可重试。真实数据库测试通过注入检查点写入失败验证候选回滚，重建服务后从未完成的运行恢复，并发完成时只保存一个候选。采用后仍可重放已保存的历史结果。MySQL 测试可通过 `WRITING_REPAIR_MYSQL_URL`、`WRITING_REPAIR_MYSQL_USER` 和 `WRITING_REPAIR_MYSQL_PASSWORD` 在独立的 Article 测试库启用。

**下轮入口。** 继续文章闭环验收。将审稿、修复差异、待补证与作者采用状态接入现有创作界面，并准备人工标注样本评估审稿和复验质量。通过后开始三章样稿和书级依赖验证。

## 第 4 轮续 文章审稿界面

在 `ba02a08` 上复跑后端测试，共 103 项通过，包含独立 MySQL 8.0 库中的中断恢复、并发去重与事务回滚。本次在原有草稿修改面板内接入证据审稿、定点替换、复验差异和作者采用。前端使用以 UTF-16 编码单元计数的字符串区间校验原句，和审稿接口约定一致。异步进度用 `role="status"` 宣告，错误与复验状态可直接阅读。 [MDN 字符串编码](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Guide/Numbers_and_strings#strings) · [W3C 状态消息](https://www.w3.org/WAI/WCAG22/Techniques/aria/ARIA22.html)

[人工标注样例](writing-harness-review-fixture.md) 包含证据充分、证据不足、来源缺失，以及相关结论仍待修复时保留预览的预期结果。测试样例为合成数据，不能据此推断真实语料上的漏报率和误报率。

**验收结果。** 前端 `npm exec -- vitest run` 的 82 项测试通过，`npm run build` 成功。使用模拟 API 在无头 Chromium 的桌面和手机视口走完工作台实际路由上的审稿、修复、差异和采用。测试还覆盖了资料编辑后要求重新审稿、复验未通过时只显示预览，以及切换会话后忽略迟到的审稿响应。

**下轮入口。** 复跑文章闭环测试，开始三章样稿的术语约定、章节依赖和版本化导出。具备实际模型与真实资料时，按标注样例的记录方式补测审稿覆盖率、复验准确性与成本。

## 第 5 轮 三章书稿与版本化导出

复跑 `4cf4c44` 的 82 项前端和 103 项后端测试，全部通过，包含 MySQL 8.0 的修复运行集成测试。DOC 的分层大纲与局部控制为章级计划提供参考。GNU make 把过期判断限定到声明过的前置条件。Reproducible Builds 将相同输入能产生相同字节作为可复现的定义。本轮用术语定义指纹和前置章的草稿版本明确影响范围，冻结时存档实际 UTF-8 导出结果。 [DOC](https://aclanthology.org/2023.acl-long.190/) · [GNU make](https://www.gnu.org/software/make/manual/html_node/Prerequisite-Types.html) · [Reproducible Builds](https://reproducible-builds.org/docs/definition/)

[三章样稿](writing-harness-book-fixture.md) 验证共享变量改名后只标出引用旧术语的章节，采用新的前置章版本后标出仍引用旧版的后续章节，以及之后下载旧书稿仍能重现原始字节。书稿校验和冻结复用 Article 当前已采用的章稿，未采用的修订候选留给已有作者审阅流程。

**验收结果。** 在 JDK 17 下运行 `mvn -pl chat-book-cloud-gateway,chat-book-cloud-agent,chat-book-cloud-article -am test`，共 108 项通过。MySQL 8.0 验证了旧库迁移、新库初始化、账户隔离、候选采用前后的依赖状态，以及重启服务后的逐字节重放。接口测试核对了鉴权、Markdown 内容类型和下载字节的 SHA-256。

**下轮入口。** 复跑三章样稿、权限和重放测试，再做整书验收的首个切片，优先检查未声明的共享术语冲突、跨章来源可追溯性及较长书稿的导出。真实模型与人工标注语料上的准确率评估仍待执行。

## 第 6 轮 整书术语复查和长稿重放

复跑 `8e2f656` 的 82 项前端和 108 项后端测试，全部通过，包含 MySQL 8.0 的旧书稿重放与权限隔离。术语一致性研究区分精确术语命中与语境判断。Java 的字面正则和 UTF-16 索引可定位原稿。本轮登记规范、停用词形，报告未声明的使用和停用形式的复用。代码或引文中的旧词也可能需要保留，因此这些命中作为作者复查线索。 [TermJudge](https://aclanthology.org/2026.wmt-main.6/) · [Java Pattern](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/regex/Pattern.html) · [Java String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)

冻结版本保存同一草稿快照中的术语发现，下载读取 Markdown 字节，清单读取仅查询保存的回执。新增旧清单读回、标识符边界和含非 BMP 字符的长书稿验收。 [术语验收样稿](writing-harness-book-fixture.md#未声明和停用词形)

**验收结果。** 在 JDK 17 和独立 MySQL 8.0 上运行 `mvn -pl chat-book-cloud-gateway,chat-book-cloud-agent,chat-book-cloud-article -am test`，共 113 项通过。覆盖旧指纹兼容、词形去重与重排、声明前后的发现、草稿不可见或版本不匹配，以及超过 1 MiB 的 Markdown 与冻结回执在服务重启后的重放。本轮沿用 Article 已有书稿表。

**下轮入口。** 复跑术语发现和长书稿重放测试，再接入跨章来源追溯。优先验证章节证据与冻结版本对应、共享来源修订能定位受影响章节、旧版导出及审稿依据仍可回查。语义冲突和真实语料质量需要用独立人工标注与模型复核评估。

## 第 6 轮续 跨章来源追溯

复跑 `3d24d5f` 的 82 项前端和 113 项后端测试，包含 MySQL 8.0 的长稿重放。W3C PROV 将衍生物、来源与生成活动分别建模。对应到书稿，将采用的候选版、定点修复运行和当时的资料版本绑定，冻结时保存已校验的引文及章稿区间。书稿可登记共享来源版本，旧版引文按引用章定位并阻止新冻结。 [W3C PROV-DM](https://www.w3.org/TR/prov-dm/) · [追溯验收样稿](writing-harness-book-fixture.md#共享来源修订与历史追溯)

**验收结果。** 在 JDK 17 和独立 MySQL 8.0 上运行 `mvn -pl chat-book-cloud-gateway,chat-book-cloud-agent,chat-book-cloud-article -am test`，共 117 项通过。覆盖候选采用前后、草稿隔离、错版记录与引文校验、共享来源修订、历史引文和 Markdown 在服务重启后读回。追溯使用已有 Article 修复运行和书稿表。

**下轮入口。** 复跑跨章来源追溯与历史重放测试，继续验证语义冲突和人工标注语料上的准确率、耗时与成本。当前追溯覆盖已有已采用修复，独立审稿以及普通改稿后的证据沿用需要单独设计。

## 第 6 轮续 独立审稿依据归档

上一轮的追溯以定点修复为入口。本轮补齐原稿已获得新版资料支持时的归档路径。条件写入的设计借鉴 RFC 9110 的版本前置校验，Article 在同一事务内锁定稿件、核对作者与版号并存档。书稿以同版归档作为当前证据来源，到冻结时复制经核对的原句和引文。 [RFC 9110](https://www.rfc-editor.org/rfc/rfc9110.html#name-if-match) · [独立审稿验收样稿](writing-harness-book-fixture.md#共享来源修订与历史追溯)

**验收结果。** JDK 17 和独立 MySQL 8.0 上的 Gateway、Agent 与 Article Maven 测试共 119 项通过，其中 4 项为 MySQL 集成测试。覆盖上一轮的跨章来源失效和长稿重放，以及本轮的归档重试、作者与版号校验、同版稿件补存新版引文和冻结旧版引文在服务重启后读回。前端 83 项 Vitest 测试通过，生产构建成功。无头 Chromium 使用模拟 API，在实际工作台路由的桌面和手机视口验证了归档选项和回执。已有 Article 数据库需要执行 [迁移脚本](../chat-book-cloud-article/src/main/resources/db/migrate-draft-review.sql)。

**下轮入口。** 验证普通改稿后证据沿用的规则，并继续准备语义冲突和真实样本评测。证据沿用应核对断言与上下文，历史回执继续使用当时的快照。
