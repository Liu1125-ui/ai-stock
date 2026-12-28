# 预测完成与核验更新站内通知实施计划

## 步骤

- [x] 1. 通知服务增加 V10 `account_notice`、内部通知创建服务与严格校验。
- [x] 2. 通知服务增加预测通知列表/已读接口、消息中心安全过滤与合并未读数，并补测试。
- [x] 3. 预测服务增加 V24 发件箱，在预测成功和核验当前版本发布时同事务写入事件。
- [x] 4. 预测服务增加发件箱发送器、退避重试和配置，补 MySQL/发送测试。
- [x] 5. 网关放行预测通知公开路径并补策略测试。
- [x] 6. 前端增加通知 API、消息中心预测通知区、标题/文案区分和测试。
- [x] 7. 运行通知/预测/网关/前端回归；记录未部署和真实外部调用边界。

## 文件范围

- 通知服务：`stock-notification-service` 的 `notice` 包、`inbox` 未读数、`AlertEvaluationTokenFilter`、`NotificationSecurityFilter`、通知 V10 迁移、对应测试。
- 预测服务：`stock-prediction-service` 的 `notice` 包、`ForecastRepository`、`VerificationRepository`、预测 V24 迁移、`application.yml`、对应测试。
- 网关：`ProxyHeaderPolicy`、`NotificationApiProxyController` 及测试。
- 前端：`api/messages.ts`、`pages/messages/` 组件与测试。
- 部署：`deploy/compose.yaml` 只增加非敏感的通知地址与开关；不改 `.env`。

## 预期风险

- 预测服务经 Nacos 发现或显式 `NOTIFICATION_SERVICE_URL` 访问通知服务；地址为空时发送器不得误报成功。
- 通知 API 的 idempotency key 必须和预测发件箱一致，重复投递不能产生重复未读。
- 现有预警消息接口必须保持只返回预警；未读合计不能改变其列表内 `unreadCount` 的语义。
- 预测 V22 历史缺口是部署前置风险，不在本项中伪造迁移。

## 实施记录

2026-12-16 完成开发与隔离验证；未替换运行中的业务容器，也未验证真实跨服务 HTTP 投递：

- 通知服务新增 V10 `account_notice`、`AccountNoticeService`、内部创建控制器和公开列表/已读控制器；严格校验事件字段、证券、日期和核验数量，服务端生成固定标题正文，重复投递按 `notice_key` 幂等。内部 POST 纳入 `AlertEvaluationTokenFilter`，公开接口纳入 `NotificationSecurityFilter` 与网关精确路径。
- `InboxService.unreadCount` 合计预警与预测通知未读；预警列表、分页、已读和批量已读保持只读原有 `inbox_message` 语义。
- 预测服务新增 V24 `prediction_notice_outbox`、`PredictionNoticeOutbox` 与 `PredictionNoticeDispatcher`；预测成功和核验当前版本发布时同事务写入事件，事务外按租约领取并投递，失败按指数退避重试。compose 增加 `NOTIFICATION_SERVICE_URL` 与 `PREDICTION_NOTICE_ENABLED`。
- 消息中心新增“预测通知”区（全部/未读、分页、刷新、单条已读、直达原预测），预警区文案和空状态明确区分；帮助页增加“消息与通知”说明；顶栏未读数沿用 `/api/v1/messages/unread-count` 的合计值。

验证结果：

- 通知服务完整测试：公共 67 项 + 通知 150 项，共 217 项通过；新增 `AccountNoticeMysqlTest` 4 项、`AccountNoticeInternalSecurityTest` 3 项，`InboxSecurityTest` 7 项通过。
- 预测服务完整测试：361 项通过、2 项跳过（原有需外部训练产物的用例）；新增完成事件 2 项、核验事件 2 项、发件箱发送器 3 项通过。
- 网关完整测试：104 项通过，包含预测通知公开路径策略与代理过滤测试。
- 前端完整测试：117 个文件、479 项通过；类型检查与生产构建通过。
- 自动化测试只使用隔离 MySQL 和模拟通知传输，未向真实用户发通知、未连接真实 SMTP；测试数据库为 `aistock-sdd002-auth-test-mysql` 的临时库。

未完成/部署风险：

- 运行容器仍为旧镜像；V10/V24 迁移尚未应用到业务库。最终收口批需要同时部署通知服务、预测服务、网关和前端，并验证真实跨服务投递。
- 验证时发现预测服务 `target/classes` 残留旧 `V22__quick_comparison.sql`，清理构建目录后测试库才能从源码迁移；源码当前是 V23。生产库历史存在 V22 记录，最终部署前必须只读核对 `stock_prediction.flyway_schema_history` 并决定是否将源码 V23 与历史 V22 对齐，不能伪造或覆盖迁移；本项使用 V24 发件箱迁移，未修改旧迁移。

2026-12-16 统一收口结果与对账修正：只读核对发现生产预测历史实际为 V21 `hk_forecast_input_binding`、V22 `hk_prediction_verification`、V23 `quick_comparison`；当前源码原 AKShare V21 与生产 V21 冲突且源码无 V22。已恢复生产 V21/V22 两份迁移、将 AKShare 迁移顺延为 V25，隔离库核对 V21–V23 校验和一致。通知库 V10、预测库 V24/V25 已应用；通知、用户、预测、网关、前端已部署 `final1216`。真实 SH600519 预测成功后发件箱记录 `DELIVERED`、通知库生成 `PREDICTION_COMPLETED`，消息中心可见且未读数为 1；详见 [验收记录](../../verification-20261216-remaining-improvements.md)。
