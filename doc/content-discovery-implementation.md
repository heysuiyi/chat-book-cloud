# ChatBook 内容发现功能实现

## 迭代流程

每轮先读[产品方向](content-discovery-product.md)和本文件，选一个可独立验收的任务，标明范围与验收条件。联网查对应平台的公开做法，阅读代码正常入口，按《代码整洁之道》的意图命名、单一职责和已有逻辑复用来实现。测试通过后更新两份文档，确认当前分支为 `master`，再直接提交本轮改动。 [《代码整洁之道》目录](https://www.pearson.de/media/muster/toc/toc_9780136083221.pdf)

## 第 1 轮 · 首页公开推荐

使用现有 `/article/systemRecommendPage`。从最近创建的最多 150 篇公开、无治理限制文章生成推荐页。每个分类的第一篇先于各分类的第二篇，同轮维持时间和 ID 倒序。先排序后分页，只补齐当页作者和标签信息。

在首页现有排序控件加入「推荐」，以 `sort=recommend` 保留分页和浏览器导航状态。搜索词、标签与分类进入现有筛选路径。

2026-12-06 本地验收通过。前端全量 150 项测试和生产构建通过。新增首页交互测试覆盖推荐切换、分页和关键词／标签路径，后端 11 项定向测试覆盖分类交错、公开条件与边界分页。MySQL 治理集成测试因未配置测试连接跳过。功能尚未部署。

候选在每次分页请求时重新计算。相同候选下顺序稳定，发布或下架发生在两次请求之间时可能造成跨页移动。需要固定会话内的曝光归因时，再引入推荐批次或游标。

## 第 2 轮 · 首页推荐曝光与点击归因

延用 `POST /article/systemRecommendPage` 的 `list` 和 `total`，给有结果的响应新增 `recommendationId`。Article 一次批量写入已返回的文章、页码和页内位置。归因数据保存在同一服务，浏览器提交批次、文章 ID 和事件，服务端只更新已存在的推荐项。每种事件只保留首次收到的时间，重复上报、事件乱序和跨页读取各自独立。记录不包含账号 ID，也不影响文章阅读量和热榜。

前端用 `IntersectionObserver` 测卡片面积，用页面可见性事件中止前台计时。首页推荐标题点击沿相同批次上报，使用 `keepalive` 减少导航时丢包。计时器在翻页或离开推荐时清理。若浏览器不支持观测，点击仍可归因。服务端无法登记候选时保留推荐列表，本次没有可追踪批次。 [MDN 可见性计时](https://developer.mozilla.org/en-US/docs/Web/API/Intersection_Observer_API/Timing_element_visibility)

既有环境上线前执行 [Article 迁移脚本](../chat-book-cloud-article/src/main/resources/db/migrate-article-home-recommendation.sql)。新库通过 `create.sql` 创建同一张表。用以下查询核对最近七天的三种信号，数据按返回时间归组。

```sql
SELECT article_id,
       COUNT(*) AS returned_items,
       COUNT(impression_at) AS visible_items,
       COUNT(clicked_at) AS clicked_items,
       COUNT(CASE WHEN impression_at IS NOT NULL AND clicked_at IS NOT NULL THEN 1 END) AS visible_and_clicked
FROM article_home_recommendation_item
WHERE returned_at >= CURRENT_TIMESTAMP - INTERVAL 7 DAY
GROUP BY article_id;
```

2026-12-06 本地验收通过。前端 151 项测试和生产构建通过。后端 17 项定向测试通过，其中 MySQL 8.0 实库验证了迁移可重复执行、已返回项与曝光分开、快速点击、跨批次隔离和重复上报去重。尚未部署。

## 第 3 轮 · 推荐有效阅读

从首页推荐在同一标签页打开文章时，把批次 ID 放入浏览器导航状态，分享链接保持原样。文章正文加载后才开始观测。浏览器在正文进入前台视口时累计时间，达到 10 秒且正文阅读进度达到 50% 时发送一次 `QUALIFIED_READ`。打开新标签页的点击仍可归因，后续阅读因缺少该标签页的导航状态而不计入。

延用第 2 轮归因接口与批次和文章主键。本轮只写首次有效阅读时间 `qualified_read_at`。点击与有效阅读可以乱序到达。按推荐曝光统计有效阅读时，分子是曝光、点击和有效阅读都已记录的推荐项。上线前先执行第 2 轮建表迁移，再执行[有效阅读迁移脚本](../chat-book-cloud-article/src/main/resources/db/migrate-article-home-recommendation-read.sql)。

2026-12-06 本地验收通过。前端 152 项测试及生产构建通过，覆盖同页导航归因、后台暂停、正文离开视口和时长与进度联合门槛。后端 17 项定向测试通过，含 MySQL 8.0 实库的可重复迁移、乱序事件及去重验证。修正了合并后写作持久化测试中的过时构造参数，恢复测试编译。尚未部署。

## 下一轮候选

- 下轮优先处理新作发现。基于真实曝光识别少曝光作品，再验证探索比例与读者体验。
- 内容与用户模型。接入有出处的内容特征和用户明确的关注信号，为后续视频保留共同的匹配维度。
