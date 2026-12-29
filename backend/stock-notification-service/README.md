# 通知服务（MS-05）
作用：独立拥有注册验证码投递记录、预警规则和通知偏好，不跨库读取用户或行情。
实现：注册邮件保留既有内部令牌接口与工作器；新增公开规则接口解析MS-01会话，写操作校验Origin/CSRF。MS-02提供版本化生效边界，MS-05用户级独占行锁保护规则上限与revision，requestId保存创建结果以支持安全重试。
公开入口：GET/POST /api/v1/alerts，PATCH /api/v1/alerts/{id}，GET/PATCH /api/v1/notification-preferences。默认每用户50条（ALERT_MAX_RULES）；价格6位、涨跌幅4位小数。阈值十进制字符串，不静默舍入。
A阶段只管理规则与接收意愿，自动触发、站内通知和预警邮件投递尚未启用；不会因为保存偏好而发送邮件。注册验证码流程独立。
部署沿用deploy/compose.yaml和本机忽略.env。不要提交SMTP密码、服务令牌或数据库密码；测试用隔离stock_notification_test库。

A阶段本机验收已完成，记录见docs/verification-sdd006a.md。内部响应上限64KiB；缺少当前日历时创建/修改/重新启用受控拒绝，已有规则及停用保留。

## SDD006B2当前能力
已部署规则评价、同日幂等触发与站内消息事务、本人的消息分页/未读/单条和批量已读及固定历史；ADMIN不读取他人消息。ALERT_EVALUATION_ENABLED本机开启、模板默认false。预警邮件仍未接入，保存接收意愿不发送；注册验证码原流程保留。见../../docs/verification-sdd006b2.md。

## SDD006C当前能力（2026-10-12）
预警邮件已接入独立事务决策、固定正文加密、账号/规则/偏好核验、有限退避与UNKNOWN保护，新增本人只读状态接口。邮件外发工作器默认且本机实际关闭，无外发维护继续运行；注册验证码独立保留。后端536/前端107/算法76通过、V4已部署，真实预警邮件和浏览器视觉验收仍待完成。前述A/B段落是历史阶段范围，以../../docs/verification-sdd006c.md为准。

C 批（2026-12-16）扩展技术预警：技术窗口升级为最近 21 个正常交易日（历史窗口均不含当日），新增成交量达到前五日均量两倍、连续 3 个交易日收盘涨跌、收盘突破前 20 日最高价/最低价；组合代码按 `UP/DOWN_VOLUME_RISE3/FALL3_BRKUP/BRKDOWN` 固定顺序以 `_` 连接，无命中 `NONE`。通知库迁移 **V11** 将 `technical_subscription.result_code` 与 `technical_signal.result_code` 扩为 `VARCHAR(64)`。同股同日主键去重：重复检查不新增记录、不改写原代码、不重复发信；站内列表与邮件正文按组合代码生成中文说明，邮件仅说明技术条件、不自动下单。前端 `ServerSignals`/`TechnicalCheck` 同步条件说明与最近 21 根窗口。

G 批（2026-12-16）扩展收盘复盘：通知库迁移 **V12** 为 `closing_preference` 增加 `simulation`/`verification`（默认 false/true，旧行兼容），为 `closing_digest` 增加自选覆盖、涨跌/预警计数、核验与模拟结构化列；`GET/POST /api/v1/messages/closing` 响应增加 `weekly`（最近 8 个有数据交易周，周一至周五、缺日不补造、周收益按首末模拟净值与净现金流计算，不发周邮件）。正文按开关加入模拟表现与预测核验摘要；内部读取用户 `closing-simulation` 与预测 `closing/{owner}/{day}` 扩展计数；同一用户同一交易日通过 `closing_digest` 条件占用最多投递一封（`ACCEPTED/UNKNOWN/REJECTED` 不重发），隔离 SMTP 接收器与并发测试见 `CloseDigestIntegrationTest`。细节见 `docs/superpowers/specs/2026-12-16-batch-g.md`。
