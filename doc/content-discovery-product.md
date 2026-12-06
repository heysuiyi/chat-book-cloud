# ChatBook 内容发现产品方向

## 已确认的方向

ChatBook 支持作者把笔记、截图和录屏整理成公开的图文和视频。素材保留原有授权，作品承担阅读、观看与互动，合集组织阅读顺序。知识库承担长期维护和跨合集查阅，是否引入取决于真实使用需求。

内容模型描述作品主题、读者任务、难度、前置知识和适用版本。用户模型积累主动关注、长期兴趣与近期意图。推荐结合两个模型和入口场景选择作品，读者行为帮助校正匹配。Harness 可以从已授权内容中提取有出处的特征。

首页提供「推荐」「最新」「热门」。推荐用于发现，最新用于追踪更新，热门展示现有互动热榜。关键词检索沿独立入口演进，Elasticsearch 容器由用户部署。

## 第 1 轮 · 首页推荐入口

首轮已实现分类交错的公开文章流，访客和登录用户都能使用，首页默认打开「最新」。在候选中存在多个分类时轮流展示各分类的近期文章。候选范围按创建时间截取，首轮验证的是列表行为。个性化与实际曝光验证由后续迭代提供。

YouTube 把首页推荐和详情页的下一条视为不同场景。TikTok 公开说明会混入多样内容。YouTube Hype 为符合条件的创作者提供限时的新作发现入口。ChatBook 采用独立推荐入口和分类交错，平台资料未给出适用于 ChatBook 的排序参数。 [YouTube 推荐说明](https://support.google.com/youtube/answer/16089387) · [TikTok 多样化说明](https://newsroom.tiktok.com/an-update-on-our-work-to-safeguard-and-diversify-recommendations?lang=en) · [YouTube Hype](https://support.google.com/youtube/answer/15509925)

后续验证新作首次曝光时间、零曝光作品占比和每百次曝光带来的有效消费。阅读与观看采用适合各自媒介的口径。

## 第 2 轮 · 首页推荐曝光与点击

接口返回衡量摆在列表里的候选，曝光衡量实际进入前台视口的卡片。首版以卡片至少 50% 可见且连续满 1 秒记曝光。快速点开允许单独归因为点击，点击不会补记曝光。用有曝光且有点击的推荐项除以曝光项数计算曝光点击率，另外保留未达到曝光门槛的点击。

YouTube 对缩略图设置了可视面积和停留门槛，并排除了后台标签页。Google Analytics 的列表示例给展示和点击保留同一列表及位置。本轮采用自己的卡片口径，把返回、曝光和点击关联到同一推荐批次，为后续计算新作曝光覆盖和有效阅读提供基线。 [YouTube 曝光定义](https://support.google.com/youtube/answer/9314486) · [Google Analytics 列表与选择事件](https://developers.google.com/analytics/devguides/collection/ga4/ecommerce#select_list_items)

## 第 3 轮 · 推荐有效阅读

首版把有效阅读定义为正文在前台视口内累计至少 10 秒，同时正文阅读进度达到 50%。短文章若完整出现在视口，仍需满足停留门槛。点击后很快退出、只在后台打开以及很快滚过正文都不会单独满足条件。这是推荐效果的代理指标，先用于观察每百次曝光带来的有效阅读。

Google Analytics 把前台参与时长与滚动深度分别采集。YouTube 用视频观看时长和留存观察点击之后的消费。ChatBook 将时间和进度同时作为图文首版门槛，视频后续采用独立口径。 [Google Analytics 参与度](https://support.google.com/analytics/answer/11109416) · [Google Analytics 滚动深度](https://support.google.com/analytics/answer/9216061) · [YouTube 观看留存](https://support.google.com/youtube/answer/9314415)

## 第 4 轮 · 新作发现

首页推荐给少曝光文章留出页内发现位置，默认每页 15 篇时使用第 2、7、12 位。候选来自该页现有的公开文章，须在最近七天创建且首页实际曝光少于 10 次。曝光越少越优先，曝光数相同时延用分类交错顺序。达门槛的文章仍可按常规顺序展示。

Instagram Trial Reels 允许先给非关注者展示，YouTube Hype 给符合条件的新作品限时入口，推荐系统研究还把初始曝光作为独立额度分配。ChatBook 先试固定位置和实际曝光门槛，首版额度是本地规则。上线后观测新作零曝光占比、首次曝光时间和每百次曝光的有效阅读，再判断是否扩大发现范围。 [Instagram Trial Reels](https://about.fb.com/news/2024/12/trial-reels-try-content-non-followers-first-see-what-perfoms-best/) · [YouTube Hype](https://support.google.com/youtube/answer/15509925) · [新内容探索额度研究](https://arxiv.org/abs/2505.09033)

## 第 5 轮 · 关注作者信号

登录用户打开首页推荐时，优先召回少量已关注作者的近期公开作品。每位作者最多一篇，一次最多三篇，补入推荐候选后仍分配新作发现位。每次请求重新读取关注关系，取消关注后该作者失去这项优先权。访客和没有可用关注信号的用户继续看到公共发现。

YouTube 将频道订阅作为首页混合推荐的一项信号。Instagram 同时提供混合首页和按时间查看关注更新的独立入口。ChatBook 首轮只把关注加入首页候选，验证它能否带来更多有意义的阅读。 [YouTube 推荐说明](https://support.google.com/youtube/answer/16089387) · [Instagram 首页、关注和收藏](https://about.fb.com/news/2022/03/two-new-ways-to-control-your-instagram-feed/)

## 第 6 轮 · 可回查的共同主题

详情页的相关推荐以双方绑定的启用系统标签判断匹配。同一目录 ID 才是同一个标签，名称相同的两条记录各有自己的身份。只有主题维度的共同标签会显示为「共同主题」，读者能看到这组推荐共享的具体主题。作者标签和其他系统维度仍提供原有匹配信号。

Reddit 将帖子分类标签作为多种内容信号之一，并向读者解释部分推荐原因。YouTube 明确把标签作为辅助发现信息。ChatBook 先拿目录关系验证可解释的主题匹配，再单独验证主题覆盖和读者任务特征。 [Reddit 推荐说明](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations) · [YouTube 标签说明](https://support.google.com/youtube/answer/146402)

## 第 7 轮 · 主题覆盖与可匹配性

主题覆盖率统计有至少一个启用主题的公开文章，可匹配率则统计至少还有另一篇公开文章共享该主题的文章。两者都按文章计数。分别看全站、分类和首页公共基线最近 150 篇，可判断标签缺失集中在旧内容还是仍影响近期候选。

Google Search Console 将结构化数据的有效项数量与具体排查入口放在一起。Reddit 的分类标签也可以表达主题、内容形式等不同含义。ChatBook 按这两点同时提供总体计数和缺口样本，主题信号先解决内容可归类和可关联的问题。对于主题相同但读者目的不同的问题，再评估是否需要独立的读者任务信号。 [Google 结构化数据监控](https://developers.google.com/search/docs/appearance/structured-data/dataset#monitor-rich-results-with-search-console) · [Reddit 帖子分类标签](https://support.reddithelp.com/hc/en-us/articles/15484545678996-Post-Flair)

## 第 8 轮 · 读者任务

主题描述作品讲什么，读者任务描述读者希望从这份作品完成什么。同为 Kubernetes 应用发布，跟着演练、执行线上变更和查命令参数各有不同的使用方式。Diátaxis 按用户需求区分教程、操作指南、参考和解释。YouTube 的教育视频设置也区分概念概览、操作指导和问题演练。ChatBook 采用可同时标注图文和视频的五种任务。 [Diátaxis 需求分类](https://diataxis.fr/map/) · [YouTube 教育视频设置](https://support.google.com/youtube/answer/57404)

| 读者任务 | 标注依据 | Kubernetes 公开样例 |
| --- | --- | --- |
| 动手学习 | 有引导练习和可验证的学习结果 | [滚动更新演练](https://kubernetes.io/docs/tutorials/kubernetes-basics/update/update-intro/) |
| 完成操作 | 有明确操作目标、前置条件和验收步骤 | [无停机更新 Deployment](https://kubernetes.io/docs/tasks/run-application/update-deployment-rolling/) |
| 排查故障 | 从异常现象进入，提供定位或恢复办法 | [应用故障排查](https://kubernetes.io/docs/tasks/debug/debug-application/) |
| 查阅参考 | 便于查找命令、参数、适用范围或返回值 | [kubectl rollout 命令参考](https://kubernetes.io/docs/reference/kubectl/generated/kubectl_rollout/) |
| 理解原理 | 主要讲清概念、机制或取舍 | [Deployment 概念说明](https://kubernetes.io/docs/concepts/workloads/controllers/deployment/) |

任务标签需能在作品中找到对应依据。现有文章类型、历史写作目的标签与新任务目录分别保留。首轮仅在已有共同主题的相关推荐里返回双方都绑定的任务。比如，同为「完成操作」的 Redis 和 Kubernetes 文章不会因此成为相关推荐。

## 第 9 轮 · 在相关推荐中显示用途

在详情页的推荐卡片上分别展示「共同主题」和「共同用途」。例如「共同主题 · Redis」告诉读者联系在哪，「共同用途 · 排查故障」帮助读者判断下一篇能不能继续解决眼前的问题。只显示双方已有记录的用途。只有主题证据的卡片照常显示主题。

Reddit 在推荐内容旁提供匹配依据，TikTok 把技术信号转换为读者可以理解的说明。ChatBook 用直接可核对的目录标签呈现两条短说明。下一步可比较不同说明覆盖下的点击行为，并通过样本访谈确认读者是否区分了主题和用途。 [Reddit 推荐说明](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations) · [TikTok 推荐说明](https://newsroom.tiktok.com/learn-why-a-video-is-recommended-for-you?lang=en)

## 第 10 轮 · 相关推荐的展示与点击

详情页单独统计相关推荐的已返回、实际曝光和点击，按「无说明」「共同主题」「主题和用途」分组。快速点击单独留痕。用曝光后的点击率观察用户选择，并同时检查各组的曝光规模。说明分组随内容和位置变化，组间差异只能作为观察线索，因果验证需要后续实验。

YouTube 在首页和接下来播放位置使用可见性门槛，Google Analytics 分开记录列表展示与选择，同时保留列表及位置。ChatBook 沿用首页的可见性口径，给详情页的每个批次增加来源文章和说明级别。 [YouTube 曝光](https://support.google.com/youtube/answer/9314486) · [Google Analytics 列表与选择](https://developers.google.com/analytics/devguides/collection/ga4/ecommerce#select_list_items)

## 第 11 轮 · 相关推荐的有效阅读

读者在同一标签页从相关推荐打开文章后，正文在前台视口内累计达到 10 秒且进度达到 50% 时，记为一次有效阅读。按说明级别同时查看每百次点击和每百次曝光带来的有效阅读。前者观察点击后的阅读，后者需要同一次推荐同时有曝光、点击和有效阅读。快速点击后认真阅读可以进入点击口径。

YouTube 把建议视频列为单独来源，并追踪曝光如何转化为观看时长。Google Analytics 在页面处于前台时统计参与时长。ChatBook 保留首页与相关推荐各自的归因，沿用图文的时长和进度门槛。说明级别只用于观察转化差异，调整排序前还需要比较相同位置和相近内容的样本。 [YouTube 覆盖与来源报告](https://support.google.com/youtube/answer/9314355) · [Google Analytics 参与时长](https://support.google.com/analytics/answer/11109416)

## 第 12 轮 · 首页新作的首曝与覆盖

以近七天创建且当前公开的文章为分母，同时看尚未被首页推荐接口返回、已返回但零曝光、已有曝光三种情况。首曝耗时按已有曝光的文章计算平均值，另看拥有完整 24 小时观察期的文章中，有多少在首日仍未被看到。把两项放在一起，避免少数较快被看到的文章掩盖零曝光缺口。

YouTube Hype 为发布后首七天的作品提供发现机会，YouTube Analytics 以可见缩略图记录曝光。Instagram Trial Reels 在约 24 小时后提供初期互动数据，并使用前 72 小时的观看表现辅助分发。ChatBook 延用首页的实际曝光口径，用七天划定观察范围，另设满 24 小时的首日比较口径。当前沿用创建时间，旧草稿刚发表时可能落在观察范围之外。 [YouTube Hype](https://support.google.com/youtube/answer/15509925) · [YouTube 缩略图曝光](https://support.google.com/youtube/answer/9314486) · [Instagram Trial Reels](https://about.fb.com/news/2024/12/trial-reels-try-content-non-followers-first-see-what-perfoms-best/)

## 第 13 轮 · 回查首日零曝光的文章

从首日覆盖汇总进一步查看具体文章。报告列出首日是否被首页推荐返回、首次返回在哪一页和第几位，以及文章现在是否还在公共候选范围。这样可以分别抽查首日没有返回记录、返回后没有实际曝光的文章。当前候选范围只是查询时的快照，首日当时的候选范围没有留档。

Google Search Console 将站点汇总与单页排查结合，Google Analytics 的列表事件保留位置。ChatBook 按汇总口径抽取文章样本，使用实际返回时记录的位置核对曝光缺口。仅凭样本无法区分用户没滚动到该位置、停留不足或事件采集缺失。 [Google Search Console 报表与单页排查](https://developers.google.com/search/docs/monitor-debug/search-console-start) · [Google Analytics 列表位置](https://developers.google.com/analytics/devguides/collection/ga4/ecommerce#select_list_items)

## 第 14 轮 · 文章首发时间

首发时间记录作品第一次对读者公开的时刻。需要审核的文章在通过审核并公开时开始计时。作者撤回、编辑后重发或再次审核通过时，沿用已有首发时间。这样，长期未公开的旧草稿在首次发布后仍可成为新作，重发也不会重复获得新作资格。历史作品优先使用最早的通过审核记录，确认曾公开但缺少审核记录的作品以创建时间估算。

Google 的文章结构化数据将首次发布时间和最近修改时间分别建模。YouTube 的视频数据接口也区分素材上传和公开发布，Hype 从发布开始计算新作窗口。ChatBook 先存储文章首发时间，下一轮再将它接入首页新作发现和首曝诊断。 [Google 文章结构化数据](https://developers.google.com/search/docs/appearance/structured-data/article) · [YouTube 发布字段](https://developers.google.com/youtube/data/reference/rest/v3/videos#snippet.publishedAt) · [YouTube Hype](https://support.google.com/youtube/answer/15509925)

## 第 15 轮 · 首页按首发识别新作

首页推荐按首次公开时间召回公共候选，并用同一时间判断作品是否处于七天新作窗口。旧草稿首次公开后可以进入候选，撤回重发沿用原首发时间。首曝耗时与首日零曝光也从首发开始计算。缺少首发记录的历史文章继续使用创建时间。

YouTube 的发布接口将公开时间与上传时间区分开，Hype 在作品发布后的短期窗口提供发现机会。ChatBook 将时间口径用于首页公共候选和现有探索位，保留每页的位置和曝光门槛。 [YouTube Data API 修订记录](https://developers.google.com/youtube/data/revision_history) · [YouTube Hype](https://support.google.com/youtube/answer/15509925)

## 第 16 轮 · 读者主动关注主题

登录读者可以关注、取消关注和查看自己已关注的系统主题。关系按目录 ID 保存，主题改名后仍保留关注。被停用或改为其他维度的主题暂时从有效关注中隐藏，恢复为启用主题后重新出现。删除主题时同步删除对应关系。

Medium 允许读者管理主动关注的主题、作者和出版物。Reddit 的首页同时使用用户订阅与其他推荐信号。ChatBook 将主题关注作为读者主动声明的兴趣，复用内容模型的主题目录 ID。先提供关系与接口，读者界面和首页匹配随后接入。 [Medium 推荐偏好](https://help.medium.com/hc/en-us/articles/224488047-Refine-recommendations) · [Reddit 推荐信号](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations)

## 第 17 轮 · 在博客端管理主题关注

登录读者可从个人主页打开「主题关注」，在一张列表中查看启用的主题、主题说明和自己的关注状态。每个主题都能直接关注或取消关注，刷新后按服务端保存的状态显示。

Medium 将发现可关注主题与管理已有关注放在同一入口，Reddit 允许读者从社区页面主动加入和退出。ChatBook 的主题目录由平台统一管理，当前在个人主页提供集中入口，便于读者随时调整选择。后续首页推荐可使用同一个主题目录 ID 匹配作品。 [Medium 推荐偏好](https://help.medium.com/hc/en-us/articles/224488047-Refine-recommendations) · [Reddit 加入和退出社区](https://support.reddithelp.com/hc/en-us/articles/28621027395220-How-to-join-or-leave-a-community)

## 第 18 轮 · 首页使用已关注主题

登录读者打开首页「推荐」时，平台按已关注的系统主题补入最多三篇近期公开文章。匹配使用作品绑定的主题目录 ID。相同文章只出现一次，作者关注候选仍优先，公共内容和新作探索继续参与。取消关注后，下一次请求即停止使用该主题带来的优先权。作品仍可能通过公共候选、其他关注主题或作者关注出现。

Medium 把主动关注的主题与作者用作首页推荐信号，Reddit 将订阅内容与其他候选混合并维持多样性。ChatBook 先以少量主题候选验证主动兴趣信号，再按候选来源观察读者是否真正看到、点击或读完。 [Medium 推荐偏好](https://help.medium.com/hc/en-us/articles/224488047-Refine-recommendations) · [Reddit 候选生成和多样性](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations)

## 第 19 轮 · 按入选来源衡量首页推荐

首页每条推荐在返回时记录促成入选的来源。作品同时入选多个候选集时，依次使用已关注作者、已关注主题、公共候选的优先级。新作探索位调整展示位置，来源随同一篇作品保留。报表按来源看接口返回、实际曝光、点击和有效阅读，旧批次保留为来源未记录。

YouTube 的覆盖报告区分流量来源，并查看曝光如何转化为观看时长。Google Analytics 的列表事件保留列表和项目位置。ChatBook 将来源与实际返回位置保存在同一条归因记录中。不同来源的作品和位置可能不同，报表可以发现差异，评估因果效果还需要控制位置和样本。 [YouTube 覆盖与来源报告](https://support.google.com/youtube/answer/9314355) · [Google Analytics 列表事件](https://developers.google.com/analytics/devguides/collection/ga4/reference/events#view_item_list)

## 第 20 轮 · 首页显示主动关注带来的推荐

首页推荐卡片根据作品的最终入选来源显示「来自你关注的作者」或「来自你关注的主题」。如果作者和主题都促成入选，展示实际合并时优先采用的作者来源。公共推荐沿用原卡片样式。

TikTok 把已关注账号等技术信号转为读者可理解的推荐原因，Reddit 在首页推荐旁解释为什么会看到具体帖子。ChatBook 对主动关注提供简短提示，直接使用本次推荐已经识别的来源。 [TikTok 推荐原因](https://newsroom.tiktok.com/learn-why-a-video-is-recommended-for-you?lang=en) · [Reddit 首页推荐说明](https://support.reddithelp.com/hc/en-us/articles/4402284777364-What-are-home-feed-recommendations)

## 第 21 轮 · 显示实际命中的关注主题

首页卡片可显示「来自你关注的主题 · Redis、缓存」一类说明，最多展示两个与作品关联、读者当前关注且目录仍启用的主题名称。显示顺序沿用目录排序。主题改名后，下一次请求会读取新名称。查不到可核实的名称时，保留通用的关注主题提示。

Medium 公开说明会利用作品主题与读者兴趣匹配，并在作品统计中显示读者实际关注的主题。Reddit 会在推荐帖旁展示具体原因。ChatBook 把作品与读者共同使用的主题目录作为可核对依据，作者优先入选的作品继续显示作者来源。 [Medium 作品与读者关注主题](https://help.medium.com/hc/en-us/articles/34831991136151-Story-s-detailed-stats-page) · [Reddit 推荐说明](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations)

## 第 22 轮 · 单篇文章的「不感兴趣」

读者可以针对一篇公开文章保存或撤销「不感兴趣」。这是一项个人推荐偏好，按读者与文章分别保存。下一轮将根据这项偏好过滤该读者的首页推荐，再提供对应的卡片操作。

YouTube 分开处理作品「不感兴趣」和「不推荐频道」，并提供清除反馈的入口。TikTok 允许读者从单条内容表达不感兴趣。ChatBook 先支持可撤销的单篇反馈，保留以后增加作者或主题级偏好的空间。 [YouTube 管理推荐反馈](https://support.google.com/youtube/answer/6342839) · [TikTok 推荐信号](https://newsroom.tiktok.com/how-tik-tok-recommends-video-for-you?lang=en)

## 第 23 轮 · 首页落实单篇推荐偏好

登录读者标记「不感兴趣」后，该文章从下一次首页推荐请求的公共候选、关注作者候选和关注主题候选中排除。撤销后，作品恢复参选资格。过滤只作用于该读者的首页推荐，同一篇文章仍可被其他读者推荐。

YouTube 将「不感兴趣」作为未来推荐的负反馈，Reddit 在候选生成后过滤用户已屏蔽的内容。ChatBook 先将明确的单篇偏好落实为候选资格，剩余文章继续参与原有排序与新作探索。 [YouTube 推荐信号](https://support.google.com/youtube/answer/16089387) · [Reddit 候选过滤](https://support.reddithelp.com/hc/en-us/articles/23511859482388-Reddit-s-Approach-to-Content-Recommendations)

## 第 24 轮 · 在推荐卡片表达「不感兴趣」

登录读者可在首页推荐卡片上点击带斜线的眼睛图标，标记「不感兴趣」。保存成功后卡片原地变为「已从推荐中隐藏」，并保留「撤销」。撤销后会重新读取推荐，作品恢复正常参选。离开或刷新当前页面后，列表按已保存的偏好加载。

YouTube 在首页视频操作菜单提供「不感兴趣」。Reddit 曾在首页测试隐藏后立即撤销，让误操作的读者可以恢复帖子。ChatBook 把单篇操作放在卡片旁，撤销保留在原位置，方便读者发现并恢复。 [YouTube 推荐反馈](https://support.google.com/youtube/answer/6342839) · [Reddit 隐藏与撤销实验](https://support.reddithelp.com/hc/en-us/articles/52393330268436-Changelog-August-12-2026)

## 第 25 轮 · 查询自己的「不感兴趣」记录

个人反馈记录按标记时间从新到旧展示，为读者离开首页之后仍能撤销提供基础。仍公开的文章可以显示标题。已经撤回或下架的文章只保留可撤销的反馈条目，后续页面使用统一的「文章已不可用」占位。

YouTube 将长期管理反馈集中到 Google 活动记录，Reddit 允许在账号设置查看和调整已隐藏的社区。ChatBook 先提供个人单篇反馈的分页查询，沿用每条记录各自撤销的操作。 [YouTube 管理历史反馈](https://support.google.com/youtube/answer/6342839#clear-not-interested) · [Reddit 管理已隐藏社区](https://support.reddithelp.com/hc/en-us/articles/9810475384084-What-is-community-muting)

## 第 26 轮 · 个人主页管理「不感兴趣」

登录读者可从个人主页进入「推荐反馈」，按标记时间倒序分页查看自己隐藏的文章并逐条撤销。公开文章可打开详情。已下架或撤回的记录显示「文章已不可用」，仍可撤销。撤销末页最后一条记录后回到仍有记录的最近一页。下一次加载首页推荐时，已撤销反馈的文章在符合公开状态等候选条件时可重新参选。

Medium 在推荐偏好页集中查看和移除已静音的作者与出版物，Reddit 在账号设置集中管理已静音的社区，YouTube 可在 Google 活动记录里清除「不感兴趣」反馈。ChatBook 将长期管理入口放在个人主页，延用单篇反馈的粒度，让读者撤销一项时保留其他选择。 [Medium 推荐偏好](https://help.medium.com/hc/en-us/articles/224488047-Refine-recommendations) · [Reddit 账号内管理静音](https://support.reddithelp.com/hc/en-us/articles/9810475384084-What-is-community-muting) · [YouTube 管理推荐反馈](https://support.google.com/youtube/answer/6342839)
