# 预测站内通知

## 作用
接收预测服务内部事件，渲染并保存预测完成/核验更新站内通知；提供本人通知列表、已读和通知未读数。通知不发送邮件，不改变原预警消息的列表与已读语义。

## 实现方法
`account_notice` 以 `notice_key` 唯一约束保证重复投递幂等；同键但 owner、类型、预测或证券不一致时返回冲突。内部 POST 严格校验 JSON、日期、数量和证券格式，服务端生成固定标题与正文（不复用客户端文案）。公开接口复用消息中心会话、来源与 CSRF 过滤，owner 只取自经验证的会话。`InboxService.unreadCount` 将 `inbox_message` 与 `account_notice` 的未读数相加，供顶栏徽标使用；预警列表和规则触发历史仍只读 `inbox_message`。

## 接口
- `POST /internal/v1/account-notices`：仅内部服务令牌；201 新建，200 幂等重复，400 参数错误，409 同键冲突。
- `GET /api/v1/messages/notices?page=&size=&unreadOnly=`：本人通知页；`size` 最大 50。
- `PATCH /api/v1/messages/notices/{id}/read`：请求体必须为 `{}`；保留首次已读时间。
- `GET /api/v1/messages/unread-count`：返回预警与预测通知的合计未读数。

## 边界
不生成预测、不执行核验、不发邮件、不调用 MaaS。公开通知与内部创建都使用短事务；通知记录只追加和更新已读时间，不修改原预测或预警记录。真实部署需要同时应用通知 V10 与预测 V24 迁移。

## 验证
`AccountNoticeMysqlTest` 覆盖创建、幂等、冲突、校验、分页、未读过滤、跨账号与合计未读；`AccountNoticeInternalSecurityTest` 覆盖内部令牌与请求体上限；`InboxSecurityTest` 覆盖公开路径、CSRF 与参数校验；完整通知服务测试在隔离 `stock_notification_test` 上运行。
