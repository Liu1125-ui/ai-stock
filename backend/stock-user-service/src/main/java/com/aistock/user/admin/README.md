# 管理员账号业务
作用：普通账号启停、实验授权、筛选分页、首次管理员初始化和操作审计查询。
实现方法：每次从数据库核验管理员；变更使用用户行锁、revision和同事务审计；初始化锁bootstrap_guard且不提供HTTP入口。

`GET /api/v1/admin/audits` 为管理员只读操作审计查询：仅接受 GET 与 `traceId`（可选，≤64、拒绝控制字符，空白视为不筛选）、`limit`（1—50，默认20）两个精确查询参数；按 `occurred_at` 倒序返回 `user_audit` 白名单字段（auditId、operatorId、targetId、action、result、traceId、occurredAt、source=USER）。响应设置 `Cache-Control: no-store`，不返回邮箱、密码、令牌或原始请求/响应体。模拟账本归档重置成功后在同一事务写入 `SIMULATION_LEDGER_RESET`（operator/target=本人，trace 为请求追踪号或重置 requestId，result=SUCCESS）。
