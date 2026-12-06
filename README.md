# Chat Book Cloud 【蹬麻了，断更ing】

[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.4-green)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2023.0.1-blue)](https://spring.io/projects/spring-cloud)
[![Spring Cloud Alibaba](https://img.shields.io/badge/Spring%20Cloud%20Alibaba-2023.0.1.0-orange)](https://github.com/alibaba/spring-cloud-alibaba)
[![Vue](https://img.shields.io/badge/Vue-3.5-brightgreen)](https://vuejs.org/)

Chat Book Cloud 是一个面向技术内容社区的微服务平台，包含博客、创作工作台和运营后台。作者可以在 Agent 对话中梳理选题和提纲，生成首稿后进入编辑器继续修改，最后提交发布。

[界面速览](#界面速览) · [Agent 创作流程](#agent-创作流程) · [技术架构](#技术架构) · [安装与配置](#安装与配置) · [快速开始](#快速开始) · [API 文档](#api-文档)

## 界面速览

以下截图来自本地运行的新版前端，会话、稿件和模型配置均来自模拟接口。

### Agent 创作会话

左侧可以新建和搜索会话。在对话中讨论选题、梳理提纲，并从输入栏选择模型。

![Agent 创作会话与文章提纲](doc/images/agent-studio.png)

### 编辑器内的 AI 助手

选中文章段落后发起编辑请求，预览候选内容并决定是否应用到选区。

![文章编辑器、当前选区与 AI 候选修改](doc/images/agent-editor.png)

### 管理后台的模型渠道

在「系统接入 → Agent 模型管理」中查看厂商、渠道和模型。渠道页集中展示连接配置、上游目录和模型绑定。

![管理后台中的 Agent 渠道与模型绑定](doc/images/agent-model-channels.png)

## Agent 创作流程

1. **讨论和计划**。在「创作会话」通过流式对话说明主题、读者和目标。Agent 可以按需读取当前稿件，通过工具保存或更新 Markdown 写作计划。会话列表支持搜索，未发送的输入随会话在本地保留。
2. **生成首稿**。在对话中请求写正文。需要作者确认时，工作台展示待执行的工具操作。确认后，Agent 按对应的计划版本创建文章草稿，并衔接到编辑器。
3. **编辑和预览**。编辑器的 AI 助手支持针对整篇草稿或当前选区提问和改写。结果先以候选内容呈现，作者可以应用到选区或替换整篇正文。已有稿件可继续走候选版本、事实补充和审稿流程。
4. **选择模型**。作者可以从输入栏选择厂商、模型及该模型支持的思考档位。管理员可以按聊天、笔记与计划、首稿生成、改写与审稿设置默认模型。渠道目录支持凭证、上游模型发现、模型绑定、调用测试和上下架。部署步骤见 [渠道与模型管理](#渠道与模型管理)。

## 技术架构

### 总体架构

```text
chat-book-ui-blog (Vue 3)         chat-book-ui-admin (Vue 3 + TS)
          |                                   |
          +----------- Gateway 统一入口 -----------+
                              |
    +---------+---------+---------+---------+---------+
    |         |         |         |         |         |
  User     Article  Interaction  Chat      Agent
    |         |         |         |         |         |
    +--------- MySQL / Redis / RabbitMQ / MinIO / Nacos+
```

- Gateway 负责统一入口、路由转发与认证透传
- Agent、Article、User、Interaction、Chat 按领域拆分，避免单体堆叠
- 博客前台与管理端独立构建、独立部署，但共享同一套服务体系
- Redis、RabbitMQ、MinIO、Nacos 组成基础设施层，为缓存、消息、对象存储与配置治理提供支撑

### 后端技术栈

| 类别 | 技术 |
| --- | --- |
| 语言与运行时 | Java 17 |
| 微服务框架 | Spring Boot 3.2.4、Spring Cloud 2023.0.1、Spring Cloud Alibaba 2023.0.1.0 |
| 服务治理 | Nacos（配置中心 + 服务发现） |
| 网关 | Spring Cloud Gateway |
| 持久层 | MyBatis-Plus 3.5.7、MySQL 8 |
| 缓存 | Redis |
| 消息队列 | RabbitMQ |
| 对象存储 | MinIO |
| 文档解析 | Apache Tika |
| 文档接口 | Knife4j / OpenAPI 3 |
| 容错能力 | OpenFeign、LoadBalancer、Resilience4j |
| AI 集成 | Anthropic Java SDK |

### 前端技术栈

| 应用 | 技术 |
| --- | --- |
| 博客前台 | Vue 3、Vite 5、Pinia、Vue Router、Axios、Tiptap、Vitest |
| 管理端 | Vue 3、Vite 6、TypeScript、Pinia、Vue Router、Tailwind CSS 4 |

## 核心功能

### 1. 内容平台与社区互动

- 首页、分类页、标签页、搜索页、文章详情页
- 最新、热门、今日热门、分类筛选、标签筛选、相关推荐
- 用户浏览历史、收藏列表、个人文章、草稿文章查询
- 点赞、收藏、评论、通知、未读消息统计
- 关注 / 取关、好友列表、好友详情列表
- 私聊消息列表、会话最后一条消息、已读状态更新

### 2. 创作中心

- 基于 Tiptap 的富文本编辑器与图文内容编辑能力
- 草稿保存、草稿箱、文章发布、旧接口兼容的新增 / 更新文章接口
- 作者标签搜索、热门标签、后台作者标签分页
- 系统标签分页、创建、更新、删除、文章标签人工修正
- 标签映射分页、单条更新、批量回刷文章系统标签
- 封面与文件上传、头像上传

### 3. 后台运营治理

- 管理员账号登录与 JWT/Refresh Token 会话续期
- 仪表盘统计：用户数、文章数、待审核数、评论治理指标
- 用户分页、角色变更、禁用 / 启用、操作日志分页
- 文章审核通过 / 驳回 / 批量审核
- 全站内容分页、上架 / 下架 / 删除 / 恢复 / 批量治理
- 评论分页、统计、隐藏、恢复、删除
- 主题系统与后台风格配置

## 仓库结构

```text
chat-book-cloud/
├── chat-book-cloud-dependencies         # Maven BOM
├── chat-book-cloud-framework            # 公共基础能力
│   ├── chat-book-cloud-common
│   ├── chat-book-cloud-excel
│   ├── chat-book-cloud-minio
│   ├── chat-book-cloud-mybatis
│   ├── chat-book-cloud-parsing
│   ├── chat-book-cloud-rabbitmq
│   ├── chat-book-cloud-redis
│   ├── chat-book-cloud-security-mvc
│   └── chat-book-cloud-websocket
├── chat-book-cloud-api                  # OpenFeign API 聚合
│   ├── chat-book-cloud-api-article
│   ├── chat-book-cloud-api-chat
│   ├── chat-book-cloud-api-interaction
│   └── chat-book-cloud-api-user
├── chat-book-cloud-gateway              # 网关服务，默认 8080
├── chat-book-cloud-article              # 文章服务，默认 8082
├── chat-book-cloud-user                 # 用户服务，默认 8083
├── chat-book-cloud-interaction          # 互动服务，默认 8084
├── chat-book-cloud-chat                 # 聊天服务，默认 8085
├── chat-book-cloud-agent                # AI Agent 服务，默认 8087
├── chat-book-ui-blog                    # 博客前台，Vite 开发端口 5173
├── chat-book-ui-admin                   # 管理端，Vite 开发端口 3001
├── chat-book-mcp-server                 # Chat Book MCP 服务
├── doc/                                 # 设计说明与界面截图
├── docker-compose.yml
├── docker-compose.dev.yml
└── README.md
```

## 服务与端口

| 模块 | 默认端口 | 说明 |
| --- | --- | --- |
| Gateway | `8080` | 统一网关入口 |
| Article | `8082` | 文章、标签、草稿、文件、后台内容治理 |
| User | `8083` | 注册、登录、验证码、会话续期、用户资料、关注好友和后台用户治理 |
| Interaction | `8084` | 点赞、收藏、评论、通知、评论治理 |
| Chat | `8085` | 私聊消息与未读统计 |
| Agent | `8087` | AI 会话、SSE、草稿生成、编辑器辅助 |
| Blog UI | `5173` | 前台开发服务 |
| Admin UI | `3001` | 管理端开发服务 |

容器模式下：

- 博客前台暴露 `80`
- 管理端默认暴露 `3000`
- MinIO 暴露 `9000`，控制台暴露 `9001`
- Nacos 暴露 `8848`
- RabbitMQ 管理台暴露 `15672`

## 安装与配置

### 环境要求

- JDK 17+
- Maven 3.8+
- Node.js 24（与 CI 一致）
- MySQL 8
- Redis 7
- Nacos 2.x
- RabbitMQ 3.x
- MinIO

### 关键环境变量

| 变量 | 用途 | 是否必需 |
| --- | --- | --- |
| `GOOGLE_CLIENT_ID` | Google OAuth2 登录 | 启用 Google 登录时必需 |
| `GOOGLE_CLIENT_SECRET` | Google OAuth2 登录 | 启用 Google 登录时必需 |
| `OAUTH2_PUBLIC_BASE_URL` | 对外访问 OAuth 网关的地址，如 `https://putl.online` | 自定义部署域名时配置 |
| `OAUTH2_SUCCESS_REDIRECT_URL` | OAuth2 完成后返回的博客登录页，成功和失败共用 | 推荐配置 |
| `QQ_SMTP` | 邮箱验证码的 SMTP 授权码 | 发送验证码时必需 |
| `ANTHROPIC_API_KEY` / `DEEPSEEK_API_KEY` / `OPENAI_API_KEY` / `MINIMAX_API_KEY` | 供一次性导入尚未录入后台的旧凭证 | 仅迁移旧环境时使用 |
| `AGENT_MODEL_REDIS_SCOPE` | 共享厂商许可和取消标记的 Redis 范围 | 共用厂商配额的 Agent 实例设置相同值 |
| `SYSTEM_CONFIG_ACTIVE_KEY_ID` / `SYSTEM_CONFIG_KEY_DIRECTORY` | Agent 配置加密使用的密钥 ID 和目录 | 保存后台模型凭证时配置 |
| `CHAT_BOOK_JWT_SECRET` | 网关和后端服务共享的 JWT 签名密钥 | 部署时配置，至少 32 字节 |
| `MYSQL_HOST` / `MYSQL_PORT` | 各服务数据库连接 | 本地或 Docker 运行时需要 |
| `REDIS_HOST` / `REDIS_PORT` | Redis 连接 | 相关服务需要 |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` | RabbitMQ 连接 | Article / User / Interaction 需要 |
| `MINIO_ENDPOINT` / `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` | 文件与头像存储 | Article / User / Interaction 需要 |
| `MINIO_PUBLIC_URL` | 前端可访问的对象存储地址 | 推荐配置 |

根目录提供了最基础的环境变量模板：

```bash
cp .env.example .env
```

`.env.example` 提供 OAuth2、模型接入与部署安全相关变量的模板。使用 Docker Compose 时，按部署环境填写签名密钥，并配置所需的模型凭证和对象存储连接。完整 Compose 编排还要求设置 `CHAT_BOOK_MCP_TOKEN` 和 `CHAT_BOOK_MCP_SERVER_AUTH_TOKEN`。

### 数据库初始化

在 MySQL 中创建业务库，再将各服务的 `src/main/resources/db/create.sql` 导入对应数据库。

```sql
CREATE DATABASE IF NOT EXISTS chat_book_user;
CREATE DATABASE IF NOT EXISTS chat_book_article;
CREATE DATABASE IF NOT EXISTS chat_book_interaction;
CREATE DATABASE IF NOT EXISTS chat_book_chat;
CREATE DATABASE IF NOT EXISTS chat_book_agent;
```

### 启用文章全文搜索

在已有 Article 库先应用当前版本所需的迁移，再执行 [文章搜索迁移](chat-book-cloud-article/src/main/resources/db/migrate-article-search.sql)。新环境在初始化 Article 库后执行该迁移。脚本为现有公开文章排队，并记录以后提交的正文和公开状态变更。

给 Article 服务设置 `CHAT_BOOK_ARTICLE_SEARCH_ENABLED=true`、`CHAT_BOOK_ARTICLE_SEARCH_URL`、`CHAT_BOOK_ARTICLE_SEARCH_USERNAME` 和 `CHAT_BOOK_ARTICLE_SEARCH_PASSWORD_FILE`。密码通过只读文件挂载。ES 账号仅需要对 `chat-book-articles-v1` 索引的 `read`、`index`、`delete`、`create_index` 和 `view_index_metadata` 权限。

Article 服务会自动创建索引并消费队列。待处理条目可在 `article_search_pending` 表检查。重新执行搜索迁移会重新排队所有公开文章。ES 暂时不可用时，搜索回退到 MySQL 的标题和摘要匹配。

### 迁移已有关注与好友关系

已有独立 Social 数据库的环境，先暂停旧 Social 服务写入，再在同一 MySQL 实例执行 [关系迁移脚本](chat-book-cloud-user/src/main/resources/db/migrate-social.sql)，最后切换到新版本。脚本复制 `chat_book_social.user_follow` 中的关系状态、时间和删除标记，并按关注双方去重。重复执行会跳过已存在的关系，源表保留。全新环境直接使用 User 的建表脚本。

已有 Interaction 库在升级前执行 [浏览时间迁移](chat-book-cloud-interaction/src/main/resources/db/migrate-interaction-last-read-time.sql)。历史足迹以迁移前的活动时间估算旧记录的最后浏览时间，新浏览会记录独立时间。全新环境使用 Interaction 的建表脚本。

## 快速开始

### 方式一：本地分模块启动

1. 启动基础设施：Nacos、MySQL、Redis、RabbitMQ、MinIO
2. 启动后端服务：

```bash
mvn clean install -DskipTests
```

按推荐顺序启动服务：

1. `chat-book-cloud-gateway`
2. `chat-book-cloud-user`
3. `chat-book-cloud-agent`
4. `chat-book-cloud-article`
5. `chat-book-cloud-interaction`
6. `chat-book-cloud-chat`

单模块打包：

```bash
mvn clean install -pl chat-book-cloud-gateway -am -DskipTests
```

在服务目录运行单个 Spring Boot 应用：

```bash
mvn spring-boot:run
```

3. 启动前端：

博客前台：

```bash
cd chat-book-ui-blog
npm ci
npm run dev
```

管理端：

```bash
cd chat-book-ui-admin
npm ci
npm run dev
```

如前端需要连接本地网关，可在博客前台的 `.env.development.local` 设置 `VITE_APP_BASE_URL=http://localhost:8080`，在管理端的同名文件设置 `VITE_API_BASE_URL=http://localhost:8080`，然后重启 Vite。

访问地址：

- 博客前台：[http://localhost:5173](http://localhost:5173)
- 管理端：[http://localhost:3001](http://localhost:3001)
- 网关：[http://localhost:8080](http://localhost:8080)

### 方式二：Docker Compose 一键运行

完整本地编排：

```bash
cp .env.example .env
docker compose --env-file .env -f docker-compose.yml up -d --build
```

开发环境编排：

```bash
docker compose --env-file .env -f docker-compose.dev.yml up -d --build
```

## 使用示例

### 1. 密码登录

```bash
curl -X POST "http://localhost:8080/api/user/account/login/password" \
  -H "Content-Type: application/json" \
  -d "{\"username\":\"admin\",\"password\":\"123456\"}"
```

### 2. 获取最新文章列表

```bash
curl -X POST "http://localhost:8080/api/article/latest" \
  -H "Content-Type: application/json" \
  -d "{\"pageNo\":1,\"pageSize\":10}"
```

### 3. 创建 Agent 会话

```bash
curl -X POST "http://localhost:8080/api/agent/session/create" \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d "{\"title\":\"Spring Cloud 实战写作\",\"sceneType\":\"DISCUSS\"}"
```

### 4. Agent 流式聊天

```bash
curl -N -X POST "http://localhost:8080/api/agent/session/chat/stream" \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d "{\"sessionId\":1,\"content\":\"帮我整理一篇关于 Spring Cloud Gateway 的文章大纲\"}"
```

### 5. 管理员审核文章

```bash
curl -X POST "http://localhost:8080/api/article/admin/review/approve" \
  -H "Authorization: Bearer <admin-token>" \
  -H "Content-Type: application/json" \
  -d "{\"articleId\":1001}"
```

## API 文档

### 在线文档入口

各后端服务均集成了 Knife4j / OpenAPI 3，通常可通过各服务自身的 `doc.html` 查看接口文档，例如：

- Gateway: [http://localhost:8080/doc.html](http://localhost:8080/doc.html)
- Article: [http://localhost:8082/doc.html](http://localhost:8082/doc.html)
- User: [http://localhost:8083/doc.html](http://localhost:8083/doc.html)
- Interaction: [http://localhost:8084/doc.html](http://localhost:8084/doc.html)
- Chat: [http://localhost:8085/doc.html](http://localhost:8085/doc.html)
- Agent: [http://localhost:8087/doc.html](http://localhost:8087/doc.html)

### 主要接口分组

#### User 账户

- `POST /user/account/login`
- `POST /user/account/login/password`
- `POST /user/account/login/captcha`
- `POST /user/account/register`
- `GET /user/account/captcha`
- `POST /user/account/refresh`
- `POST /user/account/logout`

#### Article / Tag / Draft

- `POST /article/saveDraft`
- `POST /article/publish`
- `POST /article/queryPage`
- `GET /article/query`
- `DELETE /article/delete`
- `POST /article/latest`
- `POST /article/hotPage`
- `POST /article/todayHotPage`
- `POST /article/multiFilterPage`
- `POST /article/relatedPage`
- `GET /article/author-tag/search`
- `GET /article/author-tag/hot`
- `POST /article/system-tag/page`
- `GET /article/system-tag/list`
- `POST /article/tag-map/batch-apply`
- `POST /draft/internal/create`

#### Interaction / User / Chat

- `POST /interaction/foot/praise`
- `POST /interaction/foot/collection`
- `POST /interaction/review/save`
- `GET /interaction/review/getByArticleId`
- `POST /user/follow/{followId}`
- `DELETE /user/follow/{followId}`
- `GET /user/relation/{targetUserId}`
- `GET /user/friends`
- `GET /user/friends/detailed`
- `POST /chat/messages/previews`
- `GET /chat/messages`
- `GET /chat/unread/count`
- `PUT /chat/messages/read`

#### Admin

- `GET /user/admin/count`
- `GET /user/admin/user`
- `PUT /user/admin/{userId}/role`
- `GET /user/admin/operation-log/page`
- `POST /article/admin/review/approve`
- `POST /article/admin/review/reject`
- `GET /article/admin/page`
- `PUT /article/admin/{articleId}/publish`
- `GET /interaction/admin/review/page`
- `GET /interaction/admin/review/stats`

#### Agent

- `POST /agent/session/create`
- `POST /agent/session/chat`
- `POST /agent/session/chat/stream`
- `GET /agent/session/detail`
- `GET /agent/session/page`
- `GET /agent/models/providers`
- `GET /agent/models?providerId=<id>`
- `GET /agent/tools/available`
- `POST /agent/tools/decision`
- `POST /agent/draft/optimize`
- `POST /agent/draft/summary`
- `POST /agent/draft/version/adopt`
- `GET /agent/editor/conversation`
- `POST /agent/editor/assist`
- `GET /agent/admin/model-config/directory`（管理员）

## 构建、测试与质量保障

### 后端

```bash
mvn test -Dtest=ArticlePageServiceApplicationTests
mvn package -DskipTests
```

### 前端

博客前台：

```bash
cd chat-book-ui-blog
npm run build
```

管理端：

```bash
cd chat-book-ui-admin
npm run build
```

### CI / CD

主要 GitHub Actions 工作流包括：

- `ci.yml`
  - PR 到 `master` 时执行
  - 启动 MySQL / Redis / RabbitMQ / MinIO
  - 创建测试数据库
  - 执行 `mvn test`
  - 分别构建 `chat-book-ui-blog` 与 `chat-book-ui-admin`
  - 测试并构建 `chat-book-mcp-server`
- `deploy-dev.yml`
  - `master` 分支推送或手动触发
  - 自动分析改动范围，仅构建受影响服务
  - 使用 `docker-compose.dev.yml` 在自托管环境增量部署

## 开发说明

### 认证链路

- User 提供注册、登录、验证码和会话管理。前端通过网关访问 `/api/user/account/**`。
- 首次部署合并后的 User 服务时，旧的刷新令牌会失效，已有会话在下次需要续期时重新登录。
- 博客通过 `/api/user/account/oauth2/providers` 查询已配置的登录提供方，再显示 Google 登录入口。Google OAuth 客户端需登记实际访问域名下的 `/api/user/oauth2/callback/google`。Vite 本地开发默认使用 `http://localhost:8080/api/user/oauth2/callback/google`。Compose 从 `OAUTH2_PUBLIC_BASE_URL` 读取公开地址。将 `OAUTH2_SUCCESS_REDIRECT_URL` 指向用户发起登录的博客站点的 `/login`，以便返回原页面。

- Gateway 负责校验 JWT 并透传用户信息 Header
- 业务服务通过 `UserContextFilter` 建立当前用户上下文
- 前台与管理端都实现了 Access Token + Refresh Token 自动续期

### Agent 服务说明

Agent 的公开模型目录和模型调用统一使用已发布的渠道目录，管理员在「系统接入 → Agent 模型管理」配置厂商、渠道和模型。
升级创作工作台时，在 Article 库执行一次 [文章身份迁移](chat-book-cloud-article/src/main/resources/db/migrate-workspace-article-identity.sql)，在 Agent 库执行 [Markdown 计划文档迁移](chat-book-cloud-agent/src/main/resources/db/migrate-agent-plan-document.sql)，再部署新版本服务。

部署支持对话分支的版本前，在 Agent 库依次执行[会话分支迁移](chat-book-cloud-agent/src/main/resources/db/migrate-agent-session-branch.sql)和[消息编辑迁移](chat-book-cloud-agent/src/main/resources/db/migrate-agent-message-edit.sql)。
各后端服务使用同一份部署专用 `CHAT_BOOK_JWT_SECRET`，至少 32 字节。切换签名密钥后，原登录令牌需要重新签发。

模型凭证使用 AES-256-GCM 加密后持久化到 MySQL。为 Agent 配置 `SYSTEM_CONFIG_ACTIVE_KEY_ID`
和 `SYSTEM_CONFIG_KEY_DIRECTORY`。目录内的 `<key-id>.key` 文件保存 32 字节随机密钥的 Base64 表示。
Compose 从 `deploy/secrets/system-config` 只读挂载，密钥文件由部署侧提供。
轮换时先部署新密钥文件，再切换 active ID，然后按渠道验证并重新保存凭证。
密钥 ID 对应的文件内容保持固定，旧密钥保留到相关记录和备份不再需要解密。

旧配置只在后台导入时读取。导入以数据库中的旧记录为准，数据库没有该厂商记录时才读取旧部署变量。清空或停用的旧凭证不会被环境变量重新启用。

#### 渠道与模型管理

生产目录已发布时，部署新版会直接沿用该目录。尚未迁移的环境，建议先在上一版本发布渠道目录，再排空仍使用本机厂商许可的实例，并统一升级；不同调度版本同时运行时不会共用许可。这里的 SQL 需要由部署方应用。

1. 已有库如果尚未建立渠道目录，先准备 [系统配置表](chat-book-cloud-agent/src/main/resources/db/migrate-system-config.sql) 和 [厂商、渠道与模型建表](chat-book-cloud-agent/src/main/resources/db/migrate-agent-model-management.sql)。已有库在升级 Agent 前应用 [渠道 Base URL 增量 SQL](chat-book-cloud-agent/src/main/resources/db/migrate-agent-channel-base-url.sql)。依次应用 [模型上下文大小迁移](chat-book-cloud-agent/src/main/resources/db/migrate-agent-model-context-window.sql) 和 [上游模型上下文迁移](chat-book-cloud-agent/src/main/resources/db/migrate-agent-upstream-context-window.sql)。新库的 Agent 初始化脚本已包含这些字段。
2. 为全部 Agent 实例保留有效的系统配置加密密钥，并配置同一 Redis 范围。如果直接部署新版而目录还未发布，创作端模型接口会返回 503，管理入口仍可完成导入和验证。
3. 在「设置 → 模型管理」点「导入旧配置」。导入在应用内重新加密凭证，为每家厂商建立一条 `legacy-default` 渠道。重复导入不会覆盖已导入的配置。新环境也可以直接在后台建立渠道、模型和默认项。
4. 在启用中的旧渠道获取上游目录，核对四个任务默认项。需要保留全部原有动态目录选项时，点「迁入旧目录的可选模型」。手工模型逐个做调用测试。浏览器私有的手工模型需在后台登记并发布。已发布的同名模型继续匹配原有选择。
5. 核对后台可用模型与默认项后，点「发布目录」。已有 Web 接口和模型选择格式保持兼容。

新渠道从停用状态开始。在渠道表单中设置 API Key 和上游 Base URL。可以使用厂商默认地址，也可以直接填写自定义 HTTP 或 HTTPS 基础地址。已有别名渠道继续从 `agent.model-management.endpoints.<引用名>` 读取地址，并可以在表单中改用自定义 URL。先升级所有 Agent 实例，再为渠道设置自定义地址。

在「渠道 → 上游目录」的「上下文大小（tokens）」列按渠道和上游模型设置容量。留空使用厂商提供或目录已知的容量，两者均缺失时默认 262,144 tokens。「模型」页显示首选渠道生效的值。已有模型级配置迁入原首选渠道的绑定。多个对外模型共用同一上游时取已有配置中的较小值。

登记对外模型 ID 后，在渠道中保存模型绑定。模型目录验证或调用测试通过后，启用渠道、选择首选渠道并上架模型。更换地址或凭证后，重新验证模型绑定。替换在用渠道的连接设置前，可以先验证新渠道并切换首选渠道，或停用当前渠道。

已有渠道目录通过 [Gemini 厂商增量 SQL](chat-book-cloud-agent/src/main/resources/db/migrate-agent-gemini-provider.sql) 注册 Gemini。使用 Gemini 兼容网关时，例如 AnyRouter，在 Gemini 渠道填写 Base URL `https://anyrouter.top` 和网关 API Key，再绑定上游模型 ID `gemini-4-carbon`。如果网关未返回模型列表，可手动填写模型 ID 并运行调用测试。上架后为所需任务设置 Gemini 默认模型，即可纳入自动选模。

Agent 通过 MySQL 版本对账刷新目录，每次模型调用前也会核对版本。下架后不再准入新的调用，已准入的调用可以结束。回滚到旧版前，先核对停用状态、默认项和凭证，再统一回滚应用版本。使用多渠道时为每家厂商选择一条旧配置可表达的渠道。

#### 模型执行与排队

每个 Agent 实例默认同时执行 16 次模型调用。每家厂商默认有 4 个共享许可，同一 Redis 范围内的所有 Agent 实例和该厂商的所有渠道共用。单实例最多保留 48 个排队项，指定厂商队列上限 16、自动选择队列上限 16、单用户等待上限 4，单次模型调用最长等待 10 秒。排队期间不占模型执行线程。流式调用在上游退出后归还名额，实例退出异常时通过租约到期回收。

启用渠道目录后，创作端模型选择器提供「自动选择」。候选来自管理员为各厂商配置的对应任务默认模型。Redis 在同一次操作中选择剩余许可最多的厂商并领取许可，同等条件优先服务端默认厂商。用户也可以指定模型并在对应厂商等待，省略选择仍走服务端默认配置。聊天和首稿排队时可以停止。同步 HTTP 容量不足或排队超时返回 429，Redis 不可用时返回 503。

使用 `AGENT_MODEL_WORKERS`、`AGENT_MODEL_PROVIDER_CONCURRENCY`、`AGENT_MODEL_QUEUE_CAPACITY`、`AGENT_MODEL_PROVIDER_QUEUE_CAPACITY`、`AGENT_MODEL_AUTO_QUEUE_CAPACITY`、`AGENT_MODEL_USER_QUEUE_CAPACITY` 和 `AGENT_MODEL_QUEUE_WAIT_MS` 调整默认值。单家厂商可通过服务端 `agent.model-dispatch.provider-limits.<厂商 ID>` 覆盖并发。共享厂商账户的实例使用同一 Redis 和同一 `AGENT_MODEL_REDIS_SCOPE`，并配置相同的厂商限额。Redis 会拒绝与已登记限额不一致的配置。修改现有范围的限额时，先排空并停掉该范围的所有 Agent，再统一切换到新范围。

许可默认每 5 秒续租，租期 30 秒。续租失败时 Agent 尝试中止上游流，并停止分发新的调用，直到 Redis 可用。实例崩溃后的回收取决于租约，到期回收只恢复 Agent 侧许可。Redis 主节点丢失许可数据或上游没有及时中止时，许可数与厂商侧在途连接可能短暂不一致。

WebSocket 停止指令带请求 ID。任一 Agent 接收停止指令后写入 Redis，原实例据此取消队列或中止在途流。Redis 在发放许可时也检查停止标记，防止原实例还没收到停止消息时派发已取消的排队请求。旧客户端省略请求 ID 时仍支持同一实例内停止。

双实例集成测试连接本机隔离的 Redis。运行 Agent 测试时用 `AGENT_TEST_REDIS_PORT` 指定其端口，测试会为每个用例创建独立的 Redis 范围。


- Agent 服务使用独立数据库 `chat_book_agent`
- Prompt 模板位于 `chat-book-cloud-agent/src/main/resources/prompts/`
- 流式聊天接口使用 `text/event-stream`
- 默认 WebSocket 路径为 `/agent/ws`

### MCP 服务说明

- MCP 服务目录为 `chat-book-mcp-server`
- 本地 stdio 模式默认读取 `CHAT_BOOK_API_BASE_URL` 与 `CHAT_BOOK_MCP_TOKEN`
- Docker Compose 使用 HTTP 模式启动，Caddy 将 `https://putl.online/mcp` 转发到 `mcp-server:3001`
- Compose 部署需要配置 `CHAT_BOOK_MCP_TOKEN` 和 `CHAT_BOOK_MCP_SERVER_AUTH_TOKEN`

### 管理端说明

- 管理端使用 Vue 3 和 TypeScript
- 默认读取 `VITE_API_BASE_URL`，未配置时走相对路径 `/api`
- 本地开发端口固定为 `3001`

## 参考文档

- [前端维护指南](doc/frontend-maintenance.md)
- [Agent 运行时重构说明](doc/agent-run-refactor-v1.md)
- [创作 Harness 对话与动作设计](doc/creation-harness-conversation-design.md)
- [创作 Harness 实现与设计](doc/creation-harness-v1.md)
- [写作 Harness 调研与迭代记录](doc/writing-harness.md)
