# 邮件发送迁移

V1创建发送意图与发送状态、幂等请求索引、重试认领字段和加密载荷；没有SMTP密码或邮件明文。已执行迁移不可修改，后续结构变更新增版本。

V5增加预警使用表和评价fencing，不修改旧触发/消息/邮件。

V10__account_notice：新增账号站内通知表 account_notice（预测完成/核验更新），以 owner + notice_key 幂等，标题正文由本服务生成；不改旧预警消息、邮件或发送状态。通知列表/已读与预警列表分层，未读数合并统计；V10 在部署新版通知服务时应用。

V11__technical_signal_codes：将 `technical_subscription.result_code` 与 `technical_signal.result_code` 从原长度扩展为 `VARCHAR(64)`，以保存组合技术条件代码（如 `DOWN_VOLUME_FALL3_BRKDOWN`）；旧代码语义不变（仅均线+放量仍为 `UP_VOLUME` 等），不修改历史行。旧库升级只应用 V11，回滚通知旧镜像前需先恢复部署前通知库。

V12__closing_digest_extensions：为 `closing_preference` 追加 `simulation`（默认 false）与 `verification`（默认 true），为 `closing_digest` 追加 `covered/total/up_count/down_count/flat_count/alerts/verification_state/verified_points/verified_full/verified_partial/verified_unverified/simulation_state/simulation_reason/simulation_equity_fen/simulation_return_percent/simulation_realized_fen/simulation_net_flow_fen` 可空列；旧行按默认/NULL 兼容，不删除或重写既有列；G 批服务部署时应用。
