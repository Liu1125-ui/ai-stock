# 自选股
保存当前登录用户的证券引用；仅在添加时经行情服务核验真实证券，列表和删除只操作本库本人记录。

## 模拟账本（2026-12-16 阶段 1）

模拟流水仍由 `PersonalStorage` 保存在 `simulation_trade`，按 `seq_no` 追加、按 request_id 幂等、每账号最多 300 条。阶段 1 新增 `simulation_account` 保存初始资金与 revision：`GET/PUT /api/v1/users/me/simulation-account`，空账本可设/清除，有流水后锁定；初始资金未设置时不校验模拟现金。追加流水时若已设置初始资金，服务端按流水顺序校验现金余额，不足返回 `SIMULATION_CASH_INSUFFICIENT` 且不落库。初始资金上限 100000000000 分，由账户响应返回。

## 阶段 2：作废、归档重置、CSV 回导与备注

- `simulation_trade` 增加 `note`（最多 200 码点、去首尾空白、拒绝控制字符）；`simulation_trade_void` 记录最后一笔有效流水的作废，`trades()` 返回所有行并带 `seq/voided`；有效计算只取未作废行。`POST /simulation-trades/void` 严格 `requestId+seq`，仅最后有效一笔可作废，幂等/冲突/非最后/已作废拒绝。
- `POST /simulation-ledger/reset` 校验 expectedRows/account revision，生成 `simulation_archive` 快照（含作废行/备注/初始资金），删除当前作废/流水并清空初始资金、推进 revision；同 requestId+指纹重放返回原归档。`GET /simulation-archives` 列表、`GET /simulation-archives/{id}` 明细只读；不提供删除/恢复。
- `POST /simulation-trades/imports/preflight` 与 `POST /simulation-trades/imports`：仅空账本，CSV 最多 128KB/300 行，支持旧 5 列和 6 列备注、引号转义；先预检再确认，写回执 `simulation_import_operation`；requestId 幂等、指纹冲突、操作查询与并发锁；失败不落库。`SimulationCsv` 只做格式/单行解析，跨行与现金校验复用 `PersonalStorage.validate`。
- 导出只含有效流水（含备注）且可回导空账本；作废行保留在页面/归档明细。阶段 3 见下节；阶段 4 的回撤/基准等尚未实现。

## 阶段 3：T+1、整手与行情校验

- `PersonalStorage.validate`/`validateAppend` 对新增行执行买入 100 股整数倍、T+1 可卖数量与零股卖出规则；已存在历史行不追溯（仍参与可卖/资金计算），旧本地/CSV 导入按全部新行严格校验。作废行不参与可卖数量。
- `SimulationMarketGate` 通过 `RawDailyClient` 读取行情服务 `/internal/v1/market/raw-daily`（服务 token；按股票分组取 min..max 一次），逐行校验该股该日 RAW 日线存在、`tradeStatus=1`、成交价在当日 low/high 之间；无数据/停牌/越价返回 422 `SIMULATION_MARKET_RULE_VIOLATION`，上游异常 503 `MARKET_SERVICE_UNAVAILABLE`，不落库。
- 追加/CSV 预检与确认接入行情校验；幂等重放不访问行情；作废/归档/导出不访问行情。旧历史中阶段 1/2 允许的非整手/同日买卖不被追溯拒绝。
- 阶段 4 的权益曲线/基准通过同一 raw-daily 端点与 index-daily 实现（见下节）；阶段 5 统一部署行情服务（当前运行镜像尚无 raw-daily/index-daily）。

## 阶段 4：复盘行情历史

- `GET /api/v1/users/me/simulation-market-history`（本人会话、无 query、网关精确放行）：以最早有效流水日期至今天为区间，按股票调用 `raw-daily`、调用 `index-daily` 取 `CSI_300`，返回股票 RAW 收盘序列与沪深300收盘序列。单序列不可用只降级并附 warning；无有效流水时不访问行情、返回空历史。
- 复盘计算在前端 `simulationAnalytics.ts` 完成（胜率/盈亏比/平均持仓天数、权益曲线/最大回撤、同期收益与基准）；后端不写库、不新增迁移；行情历史按需加载，失败不影响账本和交易统计。

## 模拟交易与预测关联（2026-12-16 A 批）

- `simulation_trade` 经 V14 增加可空预测引用：`prediction_id`、`prediction_origin_date`、`prediction_model_version_id`、`prediction_reason`、`prediction_recorded_at`，约束为全空或全非空。旧流水和历史归档无需关联，仍可读可重放；归档快照 JSON 保留引用，旧格式归档缺字段按无关联读取。
- 追加流水（含 CSV 回导）可在行内携带 `prediction: {predictionId, reason}`。用户服务只信任预测编号与个人理由，不接收客户端填写的原点、模型版本或登记时间；`reason` 必填、去首尾空白、最多 200 码点、拒绝控制字符。
- `SimulationPredictionGate` 通过预测服务只读内部接口 `GET /internal/v1/predictions/{predictionId}`（Feign，带 `userId` 与 `X-Service-Token`）核验：记录属于当前用户且成功、未隐藏、股票一致、预测创建日（上海时区）不晚于成交日、原点日不晚于成交日、五日快照完整。跨账号/不存在返回 422 `SIMULATION_PREDICTION_INVALID`；隐藏/不完整/股票不一致/晚于成交分别返回 422 专用错误码；上游不可用或未配置令牌返回 503 `PREDICTION_SERVICE_UNAVAILABLE` 或对应门禁错误，均不落库且不自动重试或发起预测。批量追加同一预测只查一次。
- 幂等：相同 `requestId` 重放先比对含预测引用与理由的数据，不一致按 409 处理；幂等重放不访问预测服务。作废、归档、导出不访问预测服务。
- 预测服务不可用时已保存的交易（无关联）不受影响；前端记录失败保留原输入与请求编号，重试原编号不会重复登记。

## 模拟委托与订单中心（2026-12-16 B 批）

- 手工“添加模拟流水”只补记成交；订单中心的模拟委托只提交方向、数量、限价，由服务端按下一交易日开盘价模拟成交并写入同一模拟账本，不连接券商、不修改真实持仓。接口：`GET/POST /api/v1/users/me/simulation-orders`、`POST /simulation-orders/cancel`、`POST /simulation-orders/settle`（本人会话、严格字段、无 query）。
- 委托号由客户端生成（UUID），断网或结果未知重试复用原委托号：同账号同号同内容返回原单且不重复冻结/成交，同号不同内容或占用他人委托号返回 409 `REQUEST_CONFLICT`。提交、撤销、结算均对 `user_account` 行加锁，撤销与结算并发只有一个生效。
- 目标交易日：提交日按上海时区记录，结算时经行情服务内部交易日历 `GET /internal/v1/market/calendar` 解析为提交日后首个 `open=true` 交易日，提交时不解析（`target_date=NULL`），不猜工作日、失败关闭。结算经 `raw-daily` 读取目标日 RAW 日线：目标日未到保持待处理；当日行情未发布 `WAITING_DATA`；晚于目标日缺行情 `NEEDS_REVIEW/DATA_MISSING`；停牌 `EXPIRED/SUSPENDED`；开盘价缺失或异常 `NEEDS_REVIEW/PRICE_INVALID`；行情不可用 `NEEDS_REVIEW/MARKET_UNAVAILABLE` 保留冻结、恢复后重试，不使用旧价格。买入 `open<=limit`、卖出 `open>=limit` 成交，否则 `EXPIRED/LIMIT_NOT_MET`；成交价为目标日开盘价四舍五入到分。
- 冻结：买入提交冻结 `限价金额 + 费用上限`（`SimulationOrderFee`：佣金万分之 2.5 最低 5 元、卖出印花税万分之 5、过户费万分之 0.1，各分项取整到分后相加），成交按实际开盘价和实际费用扣减并释放；卖出冻结可卖股数（支持零股），撤销立即释放。`simulation_account` 响应增加 `frozenCashFen` 与 `openOrderCount`；初始资金仅在无流水且无未完成委托时可改。
- 成交在同一事务内写入 `simulation_trade`（`request_id=orderId`、备注含“模拟委托成交”），不可手工作废（409 `SIMULATION_ORDER_TRADE`）；流水 + 未完成委托 + 1 不超过 300，未完成委托每账号最多 50（422 `SIMULATION_ORDER_LIMIT`）。
- 手工账本守卫：存在未完成委托（`PENDING`/`NEEDS_REVIEW`）时禁止作废相关流水、手工追加晚于冻结截止日的流水、买入使可用现金跌破冻结额、卖出超过未冻结可卖数量、修改/清除初始资金、归档重置与 CSV 导入；无未完成委托时保留原手工账本行为。
- 开关：`aistock.simulation.orders.enabled`（`SIMULATION_ORDERS_ENABLED`，默认 `true`）与 `settle-enabled` 控制新委托与结算，关闭返回 503 `SIMULATION_ORDER_DISABLED`，仍允许查询、撤销和原委托号重放；`auto-settle-enabled`（默认 `true`）、`settle-poll-ms`、`settle-initial-delay-ms` 控制 `SimulationOrderSettlementJob` 定时结算，单用户异常记日志不中断其他用户。

## 选股方案、自选分组与个人笔记（2026-12-16 C 批）

- **选股方案（V16）**：`GET/POST /api/v1/users/me/screening-plans`、`POST /screening-plans/copy`、`DELETE /screening-plans/{planId}`；本人会话、严格 JSON 字段与无 query，名称 1–30 码点去首尾空白且拒绝控制字符，同账号重名 409 `SCREENING_PLAN_NAME_TAKEN`，每账号最多 30 个（422 `SCREENING_PLAN_LIMIT`）；规则仅接受六项选股代码并规范排序与去重。删除方案时 `screening_run.plan_id=NULL` 保留执行历史与 `plan_name` 快照。
- **执行历史（V16）**：`POST /screening-runs` 客户端生成 `runId`，同号同内容幂等返回原记录（不重复写入）、同号不同内容 409 `REQUEST_CONFLICT`；校验 `tradeDate`（不晚于上海当前日）、`participated+missing=scanned`、命中代码合法去重且数量不超过 `participated` 与 `MAX_HITS=2000`、名称/规则合法；`POST /screening-runs/list`（limit 1–50 默认 20）、`GET /screening-runs/{runId}`、`GET /screening-runs/{runId}/compare/{otherRunId}` 返回条件/日期/缺失变化及新增/移除/保留命中；每账号保留最近 100 次，超出按时间删除最旧。所有写操作对 `user_account` 行加锁，单次请求体上限 256 KiB（超限 413 `PAYLOAD_TOO_LARGE`）。
- **自选多组（V17）**：`GET /users/me/watchlist-groups` 返回 `{groups:[{name,count}],labels:[{id,groups,pinned}]}`；`POST /watchlist-groups/members` 接收 `{ids,group,add}`，ids 1–20 去重且必须属于本人自选（否则 409 `WATCHLIST_GROUP_NOT_MEMBER`），组名去空白 1–16 码点无控制字符；加入不存在组且已有 20 组时 422 `WATCHLIST_GROUP_LIMIT`；移出仅删归属，删除自选级联清理成员行。`POST /watchlist-groups/delete` 仅删除该组归属并幂等返回最新状态，保留自选、置顶、预警与历史。置顶仍复用 `/watchlist-labels` 仅传 `{id,pin}`。
- **个人笔记（V17）**：`GET /users/me/watchlist-notes/{instrumentId}`（`(SH|SZ)[0-9]{6}`）按追加顺序（id 升序）返回本人笔记；`POST /watchlist-notes` 需 `noteId`（UUID，客户端生成）、`instrumentId`、`body`（去首尾空白 1–500 码点，拒绝除换行外 ISO 控制字符），可选 `predictionId`。同 `noteId` 同内容幂等返回原记录（不重复调用预测服务）、不同内容 409 `REQUEST_CONFLICT`；带 `predictionId` 时在事务外经预测服务内部接口核验（token 缺失/上游不可用 503、资源不存在/股票不一致/非成功 422 `NOTE_PREDICTION_INVALID`），失败均不落库；事务内再次检查同号幂等与跨账号隔离。单次请求体上限 16 KiB。
