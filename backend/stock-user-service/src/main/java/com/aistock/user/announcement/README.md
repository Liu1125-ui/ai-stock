# 站内公告管理（H 批 37）

作用：管理员创建、编辑、发布、下线站内系统公告并查看操作历史；已登录用户读取已发布公告。仅使用用户库，不接外部数据源、不调用模型、不跨库读取；不恢复已删除的股票公告导入/公告摘要/公告问答/事件跟踪。

## 接口（均返回 `{code,message,data,traceId}`；严格 JSON、未知字段/重复键/尾随内容/类型不符 400）

- `GET /api/v1/announcements`：已登录用户读取已发布公告，置顶优先、`publishedAt` 倒序，最多 50 条，返回 `{items:[{announcementId,title,body,category,pinned,publishedAt,createdAt,updatedAt}]}`；不接受任何 query；不返回草稿/下线公告、状态、版本与操作者。
- `GET /api/v1/admin/announcements`：管理员查看最近 100 条（按 `updatedAt` 倒序），可选 `?status=DRAFT|PUBLISHED|OFFLINE` 精确过滤；仅支持单个 `status` 参数，其余参数/重复值/非法值 400。
- `GET /api/v1/admin/announcements/{announcementId}`：返回 `{announcement, actions}`；`actions` 按时间正序，含 `actionId,announcementId,actorId,action,fromStatus,toStatus,traceId,requestId,createdAt`（不返回内部请求摘要）。
- `POST /api/v1/admin/announcements`：`{requestId,title,body,category,pinned}` → 创建 `DRAFT`（`revision=1`），返回详情（含 CREATE 动作）。
- `PUT /api/v1/admin/announcements/{announcementId}`：`{requestId,title,body,category,pinned,expectedRevision}` → 编辑任意状态（状态与 `publishedAt` 不变、`revision+1`），返回详情。
- `POST /api/v1/admin/announcements/{announcementId}/actions`：`{requestId,action,expectedRevision}`，`action` 仅 `PUBLISH`/`OFFLINE`，返回详情。

路径参数 `announcementId` 与 `requestId` 只接受规范小写 UUID。只提供 GET/POST/PUT；`DELETE`、`PATCH`、集合 PUT、条目 POST、actions GET/PUT/PATCH/DELETE 显式返回 405 `METHOD_NOT_ALLOWED`；不提供物理删除，下线用 `OFFLINE`，可重新 `PUBLISH`。

## 状态机与错误码

- 状态：`DRAFT`（草稿）/`PUBLISHED`（已发布）/`OFFLINE`（已下线）。创建为 `DRAFT`；编辑不改变状态；`PUBLISH` 仅 `DRAFT`/`OFFLINE` → `PUBLISHED`（首次或重新发布把 `publishedAt` 设为本次发布时间）；`OFFLINE` 仅 `PUBLISHED` → `OFFLINE`（保留最近发布时间）。
- 非法转换/未知动作（含把 `UPDATE`/`CREATE`/`DELETE` 传到 actions）：422 `ANNOUNCEMENT_STATUS_INVALID`。
- 版本不符：409 `ANNOUNCEMENT_REVISION_CONFLICT`；公告不存在：404 `ANNOUNCEMENT_NOT_FOUND`；字段校验：422 `ANNOUNCEMENT_INPUT_INVALID`（标题 1–120 码点且禁控制字符/换行；正文 1–4000 码点允许 `\n`；分类 `NOTICE|MAINTENANCE|UPDATE|OTHER`；置顶必须布尔）；请求体格式/query/路径错误 400 `VALIDATION_FAILED`；请求体 >32 KiB 413 `PAYLOAD_TOO_LARGE`。
- 同操作者重复 `requestId` 且动作/内容一致：幂等返回当前详情，不重复写公告/动作/审计；同号不同动作/内容（含不同公告、不同 `expectedRevision`、不同标题/正文/分类/置顶）：409 `ANNOUNCEMENT_REQUEST_CONFLICT`。`(actor_id, request_id)` 唯一，`requestId` 按操作者隔离。
- 未登录 401 `AUTH_REQUIRED`；普通用户访问管理员接口 403 `ACCESS_DENIED`（控制器先校验会话角色，服务层再校验数据库内 `role_code='ADMIN' AND status='ENABLED'`）。

## 幂等、并发与审计

- `announcement_action(actor_id, request_id)` 唯一；`request_hash` 为规范化请求内容（动作/公告编号/字段/`expectedRevision`）的 SHA-256 摘要，仅用于识别“同号不同内容”，不保存请求原文、不进入响应。
- 事务先锁操作者账号行（`user_account ... FOR UPDATE`）再锁公告行，`READ_COMMITTED` 下读取幂等动作与当前版本；相同 `requestId` 并发重放只写一次，不同 `requestId` 争用同一 `expectedRevision` 恰好一个成功、一个 409。
- 创建/编辑/发布/下线成功后在同事务写 `user_audit`：`ANNOUNCEMENT_CREATE/UPDATE/PUBLISH/OFFLINE`，`operator_id=管理员`、`target_id=公告编号`、`trace_id=合法 X-Trace-Id（[A-Za-z0-9_-]{8,64}）或回退 requestId`、`result=SUCCESS`；POST 响应 `traceId` 与记录 trace 一致。审计失败则整笔回滚。
- 既有 40 审计页按 `traceId` 精确过滤可查到上述记录，`targetId` 列为公告编号。未修改 G 批 `AdminAuditQuery`/`AuditRepository`/审计页契约。

## 迁移与兼容性变更（`V22__announcements.sql`）

- 新增 `announcement`（12 列；索引 `ix_announcement_status_updated`、`ix_announcement_status_pinned_published`、`ix_announcement_pinned_published`；`title/body/category/status/pinned/revision/published_at` 一致性检查；`created_by/updated_by` 外键指向 `user_account`）与 `announcement_action`（10 列，含 `request_hash`；`(actor_id,request_id)` 唯一；动作/前后状态/转换形状/trace 长度/摘要长度检查；公告与操作者外键）。
- **兼容性变更**：`user_audit.target_id` 在 V1 中带有指向 `user_account(user_id)` 的外键，而公告审计要求 `target_id=公告编号`，V22 仅移除该外键（保留 `target_id` 列、既有审计数据与 `ix_audit_target` 索引；`operator_id` 外键不变），并用 `information_schema` 动态定位约束名，空库初始化/旧库升级/重复启动均可执行。回滚注意：旧镜像 + 旧库需先恢复迁移前备份；移除外键后数据库不再校验 `user_audit.target_id` 必须是用户账号。
- 只追加，不修改既有业务表的数据与结构（上述外键移除除外）；无行情/预测/通知迁移。

## 文件

- `AnnouncementRecords.java`：管理员公告视图、用户已发布视图、操作历史与请求输入。
- `AnnouncementPolicy.java`：状态机、字段校验、请求摘要与 trace 规则（纯逻辑）。
- `AnnouncementService.java`：JDBC 持久化、事务、幂等/冲突、版本并发、审计与列表查询。
- `AnnouncementController.java` / `AdminAnnouncementController.java`：`/api/v1/announcements`、`/api/v1/admin/announcements`。
- `AnnouncementHttp.java`：严格 JSON、query、身份/角色与字段解析辅助。
- 迁移：`src/main/resources/db/migration/V22__announcements.sql`。
- 测试：`AnnouncementPolicyTest`、`AnnouncementControllersTest`（无数据库）；`AnnouncementMysqlTest`、`AnnouncementMigrationMysqlTest`（`@Tag("mysql")`，仅隔离库 127.0.0.1:13316/`stock_user_test`）。

## 测试命令

无数据库：`mvn -B -pl stock-user-service -am test -Dtest=AnnouncementPolicyTest,AnnouncementControllersTest -Dsurefire.failIfNoSpecifiedTests=false`。
隔离 MySQL：启动 `scripts/start-auth-test-db.ps1` 对应隔离库后，设置 `AUTH_TEST_DB_URL=jdbc:mysql://127.0.0.1:13316/stock_user_test?serverTimezone=UTC` 与 `AUTH_TEST_DB_PASSWORD`（`runtime/auth-test-db-secret.txt`），执行 `mvn -B -pl stock-user-service -am -Pauth-integration test -Dtest=AnnouncementMysqlTest,AnnouncementMigrationMysqlTest -Dsurefire.failIfNoSpecifiedTests=false`。共享该隔离库时须串行运行，`AuthDatabaseFixture` 会互删测试数据。

## 集成（lead）

- 用户服务 `SecurityConfiguration` 已将 `/api/v1/announcements` 加入 `authenticated()` 放行；`/api/v1/admin/**` 沿用 `hasRole("ADMIN")`。
- 网关需精确放行：GET `/api/v1/announcements`、GET `/api/v1/admin/announcements`、GET `/api/v1/admin/announcements/{uuid}`、POST `/api/v1/admin/announcements`、PUT `/api/v1/admin/announcements/{uuid}`、POST `/api/v1/admin/announcements/{uuid}/actions`；`UserApiProxyController` 增加 `/api/v1/announcements`、`/api/v1/announcements/**` 映射；query 仅 `status`（现有 `UserApiProxyController` 已透传 `status`）。
- 前端路由/导航与既有 README 更新由 lead 接入，见 `frontend/src/pages/announcements/README.md`。
