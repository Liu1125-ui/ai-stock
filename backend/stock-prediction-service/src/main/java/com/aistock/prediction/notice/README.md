# 预测与核验站内通知发件箱

## 作用
在预测成功和核验当前版本变更时可靠地产生站内通知事件；本包只负责把事件送到通知服务，不持久化站内消息本身，也不发送邮件。

## 实现方法
- `PredictionNoticeOutbox` 在 `ForecastRepository.succeed` 和 `VerificationRepository.publish` 的同一数据库事务中写入 `prediction_notice_outbox`；事件键分别为 `prediction:<id>:completed` 和 `verification:<predictionId>:<versionId>`。重放、失败、未成为当前版本的迟到核验不写入事件。
- `PredictionNoticeDispatcher` 按 `SKIP LOCKED` 领取到期事务，带租约调用通知内部接口；成功后标记 `DELIVERED`，失败按指数退避重试，进程中断遗留的 `CLAIMED` 在租约到期后重新领取。
- `HttpPredictionNoticeTransport` 调用 `POST {NOTIFICATION_SERVICE_URL}/internal/v1/account-notices`，携带服务令牌；通知服务侧以 `notice_key` 幂等。
- 配置见 `application.yml` 的 `aistock.notification.*`；compose 通过 `NOTIFICATION_SERVICE_URL=http://stock-notification-service:8080` 与 `PREDICTION_NOTICE_ENABLED=true` 启用。

## 边界
只做站内通知，邮件保持关闭；不修改预测或核验业务结果。通知内容由通知服务根据事件事实生成。部署前需应用预测 V24 与通知 V10；当前运行容器未因本包自动更新。预测服务历史迁移存在 V22/V23 对齐风险，最终部署前必须按生产 Flyway 历史核对，不能覆盖已有迁移。

## 验证
`PredictionCompletedNoticeMysqlTest` 验证成功/重放/失败；`VerificationNoticeMysqlTest` 验证当前版本/重放/迟到旧版本/失败；`PredictionNoticeDispatcherMysqlTest` 验证投递、退避与租约恢复；完整预测服务测试在隔离 `stock_prediction_test` 上运行。
