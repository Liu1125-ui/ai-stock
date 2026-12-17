# 预测完成与核验更新站内通知规格

## 背景

当前 `/api/v1/messages` 只承载预警触发消息，`inbox_message` 通过外键绑定 `alert_trigger`；`RecentMessages`、`CloseReview`、`TriggerHistoryPanel` 等组件都依赖该接口只返回预警消息。预测完成和核验版本更新目前只体现在预测记录里，用户不打开原预测就不知道状态已变化。

本项是预测记录与消息中心的联动扩展，不新增角色，不改变预警消息接口的既有语义，也不默认发送邮件。

## 目标与范围

- 预测成功后生成一条站内通知。
- 预测核验出现新的“当前版本”后生成一条站内通知。
- 通知持久化、可查未读、可标为已读，并遵循账号隔离。
- 消息中心增加“预测通知”区，可直达 `/predictions?predictionId=<原预测ID>`。
- 顶栏“消息中心”未读数同时包含预警未读与预测通知未读。
- 通知投递可重试；通知服务短暂不可用时不丢失已生成事件。
- 不发送邮件、不做实时推送、不将预测通知混入现行预警消息列表。

## 事件来源

### 预测完成

在预测请求由 `RUNNING` 成功转为 `SUCCEEDED` 的同一数据库事务内写入发件箱事件：

- 唯一键：`prediction:<predictionId>:completed`
- 类型：`PREDICTION_COMPLETED`
- 内容：预测 ID、股票代码、预测起点日、5 个目标交易日
- 重放同一预测请求、失败预测、过期预测均不生成新事件。

### 核验更新

在 `forecast_verification_version` 新增记录且该版本成为 `forecast_verification_head.current_version_id` 的同一事务内写入发件箱事件：

- 唯一键：`verification:<predictionId>:<versionId>`
- 类型：`VERIFICATION_UPDATED`
- 内容：预测 ID、股票代码、核验版本 ID、已核验交易日数、已到期交易日数
- 重放相同核验、失败核验、迟到且没有成为当前版本的旧核验不生成新事件。
- 通知展示“已验证/已到期”数量，不展示或推断准确率、收益等未核验结论。

## 数据模型

### 预测服务：`prediction_notice_outbox`（V24）

`notice_key` 主键，保存 owner、类型、待投递 JSON、状态（`PENDING`/`CLAIMED`/`DELIVERED`）、尝试次数、下次尝试时间、租约到期时间、领取令牌、最近错误、创建/更新/投递时间。

发件箱与业务状态同库同事务写入。调度器按租约领取到期行，调用通知服务；成功后标记已投递，失败后按退避时间重试。进程中断遗留的领取行在租约到期后重新领取。

### 通知服务：`account_notice`（V10）

`notice_id` 主键；`notice_key` 唯一；保存 owner、类型、原预测 ID、股票代码、服务端生成的标题和正文、结构化详情 JSON、创建时间、已读时间。

`notice_key` 保证重复投递只产生一条通知。已存在的同键请求若 owner、类型或预测不一致，返回冲突而不是覆盖。

## 内部投递契约

`POST /internal/v1/account-notices`，需 `X-Service-Token`，请求体不超过 4096 字节：

```json
{
  "noticeKey": "prediction:<uuid>:completed",
  "ownerId": "<uuid>",
  "kind": "PREDICTION_COMPLETED",
  "predictionId": "<uuid>",
  "instrumentId": "SH600030",
  "details": {
    "originDate": "2026-09-30",
    "targetDates": ["2026-10-08", "2026-10-09", "2026-10-12", "2026-10-13", "2026-10-14"]
  }
}
```

或：

```json
{
  "noticeKey": "verification:<prediction-uuid>:<version-uuid>",
  "ownerId": "<uuid>",
  "kind": "VERIFICATION_UPDATED",
  "predictionId": "<uuid>",
  "instrumentId": "SH600030",
  "details": {
    "verificationVersionId": "<uuid>",
    "verifiedCount": 3,
    "dueCount": 5
  }
}
```

响应：新建返回 `201`，幂等重复返回 `200`，数据为 `{noticeId, created}`；参数非法返回 `400`，同键冲突返回 `409`。

通知服务按类型生成固定文案：

- 完成：标题“五日预测已完成”，正文包含股票代码和首尾目标交易日。
- 核验更新：标题“预测核验已更新”，正文包含“已核验 X/Y 个已到期交易日”。

## 公开接口

- `GET /api/v1/messages/notices?page=&size=&unreadOnly=`：返回当前账号的预测通知页，`size` 上限 50，含 `items/page/size/total/unreadCount`。
- `PATCH /api/v1/messages/notices/{id}/read`：仅本人通知可读，重复标记保留首次已读时间，不存在或他人通知返回 `404`。
- `GET /api/v1/messages/unread-count`：保持路径不变，改为返回预警未读与预测通知未读之和；`/api/v1/messages` 的列表、分页、已读和批量已读仍只处理预警消息。

所有公开通知接口沿用消息中心的安全过滤：必须登录会话、校验来源、写操作校验 CSRF；参数和路径严格匹配。网关只放行上述精确路径。

## 消息中心界面

- 消息中心新增“预测通知”区，位于预警消息上方；显示标题、正文、通知时间、已读状态。
- 支持“全部通知/未读通知”切换、分页、刷新、单条标为已读；标为已读后同步刷新顶栏未读数。
- 每条通知提供“查看原预测”，跳转到 `/predictions?predictionId=<predictionId>`。该深链已由预测记录页支持并展开对应预测。
- 下方原有预警列表、未读筛选、批量已读、固定证据和预警邮件状态保持原有行为；文案明确区分“预警消息”和“预测通知”。
- 首屏提示、空状态和错误状态说明通知来源；不承诺实时推送。

## 验收与测试

- 通知服务 MySQL 测试：新建、幂等、同键冲突、校验、列表/分页/未读过滤、已读幂等、跨账号隔离、与预警消息合计未读数。
- 通知内部接口测试：成功、重复、非法参数、令牌缺失/错误、路径限制。
- 预测服务 MySQL 测试：成功预测只产生一条完成事件；重放不重复；失败不产生；核验成为当前版本时产生更新事件；迟到非当前版本不产生；发送器成功/失败/租约恢复/退避重试。
- 网关策略测试：新通知公开路径精确放行，内部路径不放行。
- 前端测试：预测通知列表渲染、未读筛选、标为已读、顶栏刷新、原预测链接、已有预警列表回归；类型检查与构建通过。
- 启动隔离测试库验证；不发送真实邮件，不把测试库或模拟投递当作生产部署。

## 部署与边界

- 通知服务需应用 V10 迁移，预测服务需应用 V24 迁移。
- 预测服务 compose 配置 `NOTIFICATION_SERVICE_URL=http://stock-notification-service:8080` 和 `PREDICTION_NOTICE_ENABLED`；默认仅站内通知。
- 当前运行容器不因本规格自动更新，统一在最终收口批部署。
- 已知预测服务生产库存在历史 V22 记录而源码缺少 V22 文件，最终部署前需先处理该迁移历史，否则 Flyway 校验会阻止升级；不得用伪造的 V22 覆盖现有记录。
