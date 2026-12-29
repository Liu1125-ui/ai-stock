# API 契约

作用：集中定义工程状态、注册、登录、本人资料和管理员用户接口。
实现方法：解析 `{code,message,data,traceId}`，失败不伪造成功数据；写请求先取CSRF，Cookie由浏览器携带，认证变化后刷新CSRF，不存储登录凭据。

行情批量摘要增量字段displayName（可空）、displayNameVerified、listingStatus用于自选名称一致性。前端允许字段缺省以兼容旧服务，缺省视为未核验，不假装真实名称已确认。

models.ts：定义候选清单、不可变评价、推荐head、审核事件及变更请求，沿用Cookie/CSRF认证，不传客户端角色。

predictions.ts：已发布模型、本人预测请求/详情/分页/隐藏接口。公开模型卡片增加 createdAt 与滚动留出日期 holdout，供预测页评价摘要使用；不返回管理员审核字段。网络未知使用原operationId，身份来自会话，接口不接受用户ID/价格。明确区分未接通的解释/校准/事后验证。401沿用全局退出处理。

认证异步请求绑定本机认证代次：登录/退出/密码变更与profile用户ID变化使旧请求失效；等待CSRF后、响应解析后、403自动重试前均校验，旧CSRF promise不能清掉新的等待对象。用于阻止本页面账号切换后的旧写操作重放；不声称已核验其他浏览器并发改变会话的界面行为。

verifications.ts提供可信会话本人验证列表与版本详情GET，复用auth.request及账号请求世代保护。十进制价格/误差为字符串、无样本指标null；不提供伪造用户ID或绕过身份的参数。A 批补充可选字段 `normalizedAbsoluteError` 与 `baselineNormalizedAbsoluteError`（用于同批有效日期比较），旧服务缺省时前端视为无该指标。

simulation.ts：本人模拟账户 GET/PUT、模拟流水 GET/POST、作废、归档并重置、归档列表/明细、CSV 预检/确认/回执查询、复盘行情历史 GET、模拟委托列表/提交/撤销/结算的薄封装；账户初始资金用整数分和 expectedRevision 乐观并发，流水/作废/导入/委托用各自编号幂等；不传用户 ID，写操作沿用现有 CSRF/认证请求器。账户类型含 `frozenCashFen`/`openOrderCount`；模拟流水类型 `Trade` 可选 `prediction: {predictionId, reason}`，仅提交预测编号与个人理由，原点/模型版本/登记时间由服务端返回。委托接口：`GET/POST /users/me/simulation-orders`、`POST .../cancel`（`orderId`）、`POST .../settle`（空体），`orderId` 由客户端 UUID 生成并在结果未知时复用。
questions.ts：本人保存分析的问答POST/列表/详情/操作GET，沿用会话与CSRF，未确认请求复用原操作号。

alerts.ts：当前用户预警规则与通知偏好API；阈值以十进制字符串传输，requestId用于创建幂等，revision用于并发更新保护。

messages.ts：预警消息分页/未读/已读与预测通知独立接口 `/messages/notices`、`/messages/notices/{id}/read`；预测通知不混入预警列表，`/messages/unread-count` 由后端返回预警与预测通知合计未读数。预测通知类型区分预测完成和核验更新，正文由服务端生成。

comparisons.ts：股票比较的固定选源、幂等创建、本人恢复/详情/摘要历史；全部通过现有会话与CSRF request方法。

portfolioQuestions.ts：本人固定估值的规则GET和问答POST/历史/恢复；不携带持仓正文，POST仅操作号、估值号、问题和告知确认。

adminTasks只调用三类GET契约，使用既有认证请求器和安全整数检查。

adminTaskActions.ts：任务能力/操作/原回执/历史；使用新增requestWithoutRetry保留认证代次和401处理，但不沿用403自动重发/CSRF刷新。409保留经绑定校验的data回执；恢复原请求由用户再次确认，传输层每次调用只发一次。原request与其他业务流程不变。

分析操作回执在证据准备前允许contextHash=null；执行代次/修订/contextReady为兼容可选字段，前端不自行生成或修改执行代次。未知响应仍恢复原operation，不能据此重新选行情版本。

C 批（2026-12-16）：`screening.ts` 封装 `/users/me/screening-plans`（GET/POST/DELETE）、`/screening-plans/copy`、`/screening-runs`（POST）、`/screening-runs/list`、`/screening-runs/{runId}`、`/screening-runs/{from}/compare/{to}`；`market.ts` 增加 `marketSentiment()` 与 `marketRanking(type,page,size)`（`type` 为 `GAIN/LOSS/TURNOVER/RETURN5/RETURN20`）；`watchlist.ts` 增加多组状态/批量加入移出/删除组（`watchlistGroups`、`updateWatchlistGroup`、`deleteWatchlistGroup`）与笔记时间线/追加（`watchlistNotes`、`addWatchlistNote`），写请求沿用会话与 CSRF 请求器，不传用户 ID。`screening.ts` 的 `runId`/`noteId` 由客户端 UUID 生成以便断网重试复用。

D 批（2026-12-16）：`portfolioLedger.ts` 封装 `users/me/portfolio-ledger`（GET）、`portfolio-ledger/open`（POST `{startDate}`）、`portfolio-ledger/transactions`（GET/POST，流水字段 `txId/type/instrumentId/tradeDate/quantity/price/fee/amount/note`，`txId` 由客户端 UUID 生成并在网络失败时复用原编号重试）、`portfolio-valuations`（GET/POST，空体或 `{date}`）、`portfolio-analytics`（GET）；金额统一为整数分，显示格式化在 `pages/portfolio/portfolioLedgerView.ts`（`formatFen`/`formatPercent`），不使用 JS 浮点计算金额。

G 批（2026-12-16）：`feedback.ts` 封装本人反馈列表/创建/详情/动作与管理员列表/详情/动作（含状态常量与严格响应校验）；`audits.ts` 封装管理员用户审计与模型审计查询并只保留白名单字段；`marketQuality.ts` 封装市场质量查询与响应校验；`aiUsage.ts` 封装管理统计 AI 用量查询，校验计数对账、token 未知与并发字段；`messages.ts` 的收盘复盘类型扩展 `simulation/verification` 与 `weekly`；`auth.ts` 将 `/feedback`、管理端新路径纳入 401 全局事件。
