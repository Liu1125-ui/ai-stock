# 用户反馈页面（G 批 36）

作用：`/feedback` 用户页与 `/admin/feedback` 管理员页，配套 `src/api/feedback.ts`。页面只消费服务端白名单字段，不展示邮箱、密码、会话或密钥，不传用户 ID。

## 文件

- `src/api/feedback.ts`：反馈类型、状态/分类/动作标签、`newFeedbackRequestId`，以及用户与管理员接口薄封装（`/feedback`、`/feedback/{id}`、`/feedback/{id}/actions`、`/admin/feedback`、`/admin/feedback/{id}`、`/admin/feedback/{id}/actions`）；写请求沿用 `api/auth.ts` 的会话/CSRF 请求器。
- `src/pages/feedback/feedbackView.ts`：本地表单校验（1–120/1–2000 码点、控制字符、分类）、错误文案映射、时间格式化、4xx/网络/5xx 分类与 `requestId` 复用/清除辅助。
- `src/pages/feedback/FeedbackThread.vue`：消息时间线与管理员操作历史（操作者、动作、前后状态、追踪编号、时间）；用户页不传 `actions`，不显示操作历史。
- `src/pages/feedback/FeedbackPage.vue`：用户提交、本人列表（最近 50 条）、详情、追加回复、关闭、重新反馈。
- `src/pages/admin/feedback/AdminFeedbackPage.vue`：管理员状态筛选（全部/待受理/已受理/已回复/已关闭）、列表、详情与操作历史、受理/回复/关闭；关闭后不可重开。

## 交互与幂等

- 提交/动作的 `requestId` 由 `newFeedbackRequestId()` 生成；网络中断或 5xx（结果未知）时保留待确认 `requestId`，内容不变再次提交复用原编号；4xx 明确拒绝后清除，重试使用新编号。表单/动作内容变化时也会生成新编号。
- 动作携带当前工单 `expectedRevision`；409 `FEEDBACK_REVISION_CONFLICT` 或 422 `FEEDBACK_STATUS_INVALID` 后自动重新拉取工单与列表并提示“已刷新最新状态”；404 清除详情并刷新列表。
- 账户切换时按 `userId` 重置列表、详情、表单草稿与待确认编号，并忽略上一账号的过期响应；退出登录不展示上一账号数据。
- 空态、加载中、加载失败（含重试）、未登录/无权限、冲突态均有明确文案；375px 下按钮/输入全宽、列表与操作区纵向堆叠。

## 测试

- `src/api/feedback.test.ts`：接口路径/方法/请求体/状态筛选/编码与标签。
- `src/pages/feedback/feedbackView.test.ts`：校验、控制字符、错误映射、`requestId` 复用/清除、时间格式化。
- `src/pages/feedback/FeedbackThread.test.ts`：消息/操作历史/空态/HTML 转义。
- `src/pages/feedback/FeedbackPage.test.ts`：列表与详情、表单校验、幂等重试、回复/关闭/重开、版本冲突刷新、空/加载/失败/401/403/404、账户切换与过期响应。
- `src/pages/admin/feedback/AdminFeedbackPage.test.ts`：筛选与操作历史、受理/回复/关闭、冲突刷新、幂等重试、非管理员与 API 403、空/加载/失败/401/404、账户切换。

运行：`pnpm test`（或 `node_modules/.bin/vitest run src/api/feedback.test.ts src/pages/feedback src/pages/admin/feedback`）；`pnpm typecheck`。

## 路由/导航接入（lead）

- 路由：`/feedback` → `pages/feedback/FeedbackPage.vue`，`meta:{requiresAuth:true}`；`/admin/feedback` → `pages/admin/feedback/AdminFeedbackPage.vue`，`meta:{requiresAuth:true,admin:true}`。
- 导航：主导航“用户反馈” → `/feedback`；管理员菜单“反馈管理” → `/admin/feedback`；帮助页补充反馈状态与隐私说明。
- `src/api/auth.ts` 的 401 `AUTH_REQUIRED` 事件分发路径列表目前包含 `/users/`、`/admin/` 等，建议加入 `/feedback`（管理员 `/admin/feedback` 已命中 `/admin/`）。
