# 用户反馈（G 批 36）

作用：用户提交反馈、追加回复、关闭与重新反馈；管理员筛选、查看、受理、回复、关闭，并保留可追踪操作历史。仅使用用户库，不跨库、不读取他人数据、不记录密码/密钥。

## 接口（均需本人会话；管理员接口仅 ADMIN）

- `GET /api/v1/feedback`：本人最近 50 条摘要（按 `updatedAt` 倒序）；不接受 query。
- `POST /api/v1/feedback`：`{requestId, subject, category, body}`，创建 OPEN 工单、首条消息与 CREATE 动作。
- `GET /api/v1/feedback/{ticketId}`：本人查看自己的工单与消息；非本人/不存在统一 404 `FEEDBACK_NOT_FOUND`。
- `POST /api/v1/feedback/{ticketId}/actions`：`{requestId, action, body?, expectedRevision}`，用户动作 `REPLY/CLOSE/REOPEN`。
- `GET /api/v1/admin/feedback`：管理员最近 100 条，可按 `?status=OPEN|ACCEPTED|REPLIED|CLOSED` 过滤；仅支持单个 `status` 参数。
- `GET /api/v1/admin/feedback/{ticketId}`：工单、消息与操作历史（`actions`）。
- `POST /api/v1/admin/feedback/{ticketId}/actions`：`{requestId, action, body?, expectedRevision}`，管理员动作 `ACCEPT/REPLY/CLOSE`。

路径参数 `ticketId` 与 `requestId` 只接受规范小写 UUID；请求体严格 JSON（未知字段、重复键、尾随内容、类型不符均 400）。只提供 GET/POST，不提供删除或物理修改；公网入口由网关精确放行。

## 状态机与错误码

- 状态：`OPEN`（待受理）、`ACCEPTED`（已受理）、`REPLIED`（已回复）、`CLOSED`（已关闭）。
- 用户：`REPLY` 非 CLOSED→OPEN（追加 USER 消息）；`CLOSE` 未关闭→CLOSED（写 `closed_at`）；`REOPEN` CLOSED→OPEN（清 `closed_at`）。
- 管理员：`ACCEPT` OPEN→ACCEPTED（不写消息）；`REPLY` 非 CLOSED→REPLIED（追加 ADMIN 消息）；`CLOSE` 未关闭→CLOSED。
- 非法组合：422 `FEEDBACK_STATUS_INVALID`；版本不符：409 `FEEDBACK_REVISION_CONFLICT`；非本人/不存在：404 `FEEDBACK_NOT_FOUND`；字段校验：422 `FEEDBACK_INPUT_INVALID`；同一操作者把 `requestId` 挪用于不同动作/工单：409 `FEEDBACK_REQUEST_CONFLICT`；非管理员：403 `ACCESS_DENIED`。
- `expectedRevision` 为操作前工单 `revision`（创建后为 1，每次动作 +1）；`body` 仅 `REPLY` 必填（1–2000 码点，可含 `\n`，其他控制字符拒绝），其他动作携带 `body` 返回 400。
- 主题 1–120 码点、禁止任何控制字符（含换行）；分类固定为 `BUG/SUGGESTION/DATA/ACCOUNT/OTHER`；按 Unicode 码点计长并做 NFC 归一化与首尾空白修剪。

## 幂等、追踪与隔离

- `feedback_action(actor_id, request_id)` 唯一：重复 `requestId`（含并发重试）返回当前工单，不重复追加消息/动作；`requestId` 按操作者隔离，用户与管理员可各自使用同一编号。
- 事务先锁账号（创建）或工单行（动作），再在 `READ COMMITTED` 下读取幂等动作与当前版本，避免旧快照把并发重放误判为版本冲突；不同 `requestId` 争用同一 `expectedRevision` 时恰好一个成功、一个 409。
- `trace_id`：合法 `X-Trace-Id`（`[A-Za-z0-9_-]{8,64}`）原样记录，否则回退为 `requestId`；POST 响应 `traceId` 与记录值一致。
- 管理员动作历史含操作者、角色、动作、`fromStatus → toStatus`、`traceId`、`requestId`、时间；普通用户详情不返回 `actions`。响应只包含工单/消息/动作白名单字段，不含邮箱、密码、会话或密钥。
- 管理员接口控制器校验会话角色 `ADMIN`，服务层再次校验数据库内 `role_code='ADMIN' AND status='ENABLED'`。

## 迁移

`src/main/resources/db/migration/V21__feedback.sql`（只追加）：`feedback_ticket`、`feedback_message`、`feedback_action` 三表，含外键、状态/分类/角色/动作/关闭时间一致性/长度/追踪长度约束与 `(actor_id, request_id)` 唯一键。消息正文用 `TEXT` + `CHECK(CHAR_LENGTH(body) BETWEEN 1 AND 2000)`，避免 `VARCHAR(2000) utf8mb4` 触及 InnoDB 行大小上限。既有表与数据不变。

## 文件

- `FeedbackRecords.java`：工单、消息、动作与请求/响应记录。
- `FeedbackPolicy.java`：状态机、字段/动作/追踪规则（纯逻辑，无数据库依赖）。
- `FeedbackService.java`：JDBC 持久化、事务、幂等、冲突、管理员追踪。
- `FeedbackController.java` / `AdminFeedbackController.java`：`/api/v1/feedback`、`/api/v1/admin/feedback`。
- `FeedbackHttp.java`：严格 JSON、query、身份与角色读取辅助。
- 测试：`FeedbackPolicyTest`、`FeedbackControllersTest`（无数据库）；`FeedbackMysqlTest`、`FeedbackMigrationMysqlTest`（`@Tag("mysql")`，仅 13316/`stock_user_test`）。

## 测试与集成

无数据库：`mvn -B -pl stock-user-service -am test -Dtest=FeedbackPolicyTest,FeedbackControllersTest -Dsurefire.failIfNoSpecifiedTests=false`。
隔离 MySQL：注入 `AUTH_TEST_DB_URL=jdbc:mysql://127.0.0.1:13316/stock_user_test?serverTimezone=UTC` 与 `AUTH_TEST_DB_PASSWORD` 后执行 `mvn -B -pl stock-user-service -Pauth-integration test -Dtest=FeedbackMysqlTest,FeedbackMigrationMysqlTest`（`AuthDatabaseFixture` 只接受该固定测试地址；不得指向生产库）。

已由 lead 集成：网关精确放行上述 GET/POST 与 `/api/v1/feedback/**` 代理、用户服务 `SecurityConfiguration` 对 `/api/v1/feedback/**` 的 `authenticated()` 放行（`/api/v1/admin/**` 沿用 `hasRole ADMIN`）。前端路由/导航由 lead 接入，见 `frontend/src/pages/feedback/README.md`。
