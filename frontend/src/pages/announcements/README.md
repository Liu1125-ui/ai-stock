# 站内公告页面（H 批 37）

作用：`/announcements` 用户公告页与 `/admin/announcements` 管理页，配套 `src/api/announcements.ts`。页面只消费服务端白名单字段：用户页只展示已发布公告，管理页展示公告、操作历史与 trace，不展示邮箱、密码、会话或密钥。

## 文件

- `src/api/announcements.ts`：公告类型、状态/分类/动作标签、`newAnnouncementRequestId`，以及用户与管理员接口薄封装（`/announcements`、`/admin/announcements`、`/admin/announcements/{id}`、`/admin/announcements/{id}/actions`）；写请求沿用 `api/auth.ts` 的会话/CSRF 请求器。
- `src/pages/announcements/announcementView.ts`：本地表单校验（标题 1–120 码点禁控制字符/换行、正文 1–4000 码点允许 `\n`、分类枚举、置顶布尔）、错误文案映射、时间格式化（上海时区）、4xx/网络/5xx 分类、请求内容指纹与 `requestId` 复用/清除辅助。
- `src/pages/announcements/AnnouncementsPage.vue`：用户页——已发布公告、置顶标记、分类、正文（保留换行）、发布时间、空态/加载/失败重试/刷新、未登录提示与账号切换重置。
- `src/pages/admin/announcements/AdminAnnouncementsPage.vue`：管理页——状态筛选（全部/草稿/已发布/已下线）、最近 100 条列表、创建草稿、详情与操作历史（操作者/动作/前后状态/trace/请求编号/时间）、编辑、发布/下线/重新发布、冲突与非法状态刷新提示、幂等重试。
- 测试：`src/api/announcements.test.ts`、`src/pages/announcements/announcementView.test.ts`、`src/pages/announcements/AnnouncementsPage.test.ts`、`src/pages/admin/announcements/AdminAnnouncementsPage.test.ts`。

## 交互与幂等

- 创建/编辑/发布/下线的 `requestId` 由 `newAnnouncementRequestId()` 生成，并由本地 `pending` 映射按“操作键 + 请求内容指纹”管理：`create`；`update:{announcementId}`（指纹含标题/正文/分类/置顶/`expectedRevision`）；`action:{announcementId}:{PUBLISH|OFFLINE}`（指纹含动作/`expectedRevision`）。网络中断或 5xx（结果未知）时保留待确认编号，内容不变再次提交沿用原编号；4xx 明确拒绝后清除，重试使用新编号。
- 编辑/状态动作携带当前公告 `expectedRevision`；409 `ANNOUNCEMENT_REVISION_CONFLICT` 或 422 `ANNOUNCEMENT_STATUS_INVALID` 后自动重新拉取详情与列表、退出编辑态，并提示“已刷新最新状态”；409 `ANNOUNCEMENT_REQUEST_CONFLICT` 清除待确认编号、刷新最新状态并提示重新提交；404 清除详情并刷新列表；403 进入无权限态。
- 用户页仅保留服务端返回顺序（置顶优先、发布时间倒序、最多 50 条），不在前端重排或补造；管理页列表按服务端最近更新时间倒序。
- 账户切换按 `userId`/`role` 重置列表、详情、表单草稿与待确认编号，并忽略上一账号的过期响应；退出登录不展示上一账号数据。
- 空态、加载中、加载失败（含重试）、未登录/无权限、冲突态均有明确文案；375px 下按钮/输入全宽、列表与操作区纵向堆叠；颜色使用项目 `--surface/--ink/--muted/--border/--accent` 与 `light-dark()`，兼容深色。
- `src/api/auth.ts` 的 401 `AUTH_REQUIRED` 事件分发路径列表已加入 `/announcements`（`/admin/announcements` 已命中 `/admin/`）。

## data-test 选择器

用户页 `AnnouncementsPage.vue`：

- 页面/状态：`announcements-page`、`announcements-login`、`announcements-loading`、`announcements-error`、`announcements-retry`、`announcements-empty`、`announcements-list`、`announcements-refresh`。
- 单条：`announcement-item`（`data-announcement-id`、`data-pinned`）、`announcement-pinned`（仅置顶时存在）、`announcement-category`、`announcement-title`、`announcement-published-at`、`announcement-body`。

管理页 `AdminAnnouncementsPage.vue`：

- 页面/权限：`admin-announcements-page`、`admin-announcements-denied`、`admin-announcements-login`。
- 列表：`admin-announcements-refresh`、`admin-announcements-status-filter`、`admin-announcements-loading`、`admin-announcements-error`、`admin-announcements-retry`、`admin-announcements-empty`、`admin-announcements-list`、`admin-announcement-item`（`data-announcement-id`）。
- 创建：`announcement-create-form`、`announcement-create-title`、`announcement-create-category`、`announcement-create-pinned`、`announcement-create-body`、`announcement-create-submit`、`announcement-create-errors`、`announcement-create-error`、`announcement-create-notice`。
- 详情/编辑：`announcement-detail-loading`、`announcement-detail-error`、`announcement-detail-empty`、`announcement-detail-title`、`announcement-detail-meta`、`announcement-detail-pinned`、`announcement-detail-category`、`announcement-detail-status`、`announcement-detail-revision`、`announcement-detail-published-at`、`announcement-detail-body`、`announcement-edit-open`、`announcement-edit-form`、`announcement-edit-title`、`announcement-edit-category`、`announcement-edit-pinned`、`announcement-edit-body`、`announcement-edit-submit`、`announcement-edit-cancel`、`announcement-edit-errors`、`announcement-edit-error`。
- 动作/提示：`announcement-publish`（`data-action="PUBLISH"`）、`announcement-offline`（`data-action="OFFLINE"`）、`announcement-action-notice`、`announcement-action-error`。
- 操作历史：`announcement-history`、`announcement-history-empty`、`announcement-history-item`、`announcement-history-action`、`announcement-history-route`（`— → 草稿`、`已发布 → 已下线` 等）、`announcement-history-actor`、`announcement-history-trace`、`announcement-history-request`、`announcement-history-time`。

## 测试

- `src/api/announcements.test.ts`：用户/管理员接口路径、方法、请求体、状态筛选、编码与标签。
- `announcementView.test.ts`：校验边界、控制字符/码点、错误映射、时间格式化、4xx/网络分类、请求指纹与 `requestId` 复用/清除。
- `AnnouncementsPage.test.ts`：已发布列表顺序与字段、刷新、空/加载/失败重试、401/403、未登录、账号切换与过期响应。
- `AdminAnnouncementsPage.test.ts`：列表与状态筛选、操作历史与 trace、创建校验与幂等重试、编辑与版本冲突刷新、发布/下线/重新发布与幂等、状态/请求冲突、404/403/401、空/加载/失败、非管理员与账号切换。

运行：`node_modules/.bin/vitest run src/api/announcements.test.ts src/pages/announcements src/pages/admin/announcements`（等价 `pnpm test -- …`）；`node_modules/.bin/vue-tsc --noEmit`（等价 `pnpm typecheck`）。

## 路由/导航接入（lead，未修改 router/App/导航）

- 路由：`/announcements` → `pages/announcements/AnnouncementsPage.vue`，`meta:{requiresAuth:true}`；`/admin/announcements` → `pages/admin/announcements/AdminAnnouncementsPage.vue`，`meta:{requiresAuth:true,admin:true}`。
- 导航：主导航“公告” → `/announcements`（建议放在“消息中心”之后、“用户反馈”之前）；管理员菜单 `管理后台` 增加“公告管理” → `/admin/announcements`（建议放在“反馈管理”附近）。
- 帮助页与既有 README 可补充：公告仅显示已发布内容、下线即停止展示、不提供删除、操作历史与审计按 trace/请求编号查询。
