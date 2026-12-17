# 2026-12-16 B 批（08/09）模拟委托与订单中心规格

范围：《股票系统40项功能盘点与迭代计划》B · P1。在 A 批模拟账本与预测复盘基础上新增“下一交易日开盘限价模拟委托”和订单中心，保留全部手工账本能力。

## 一、边界与口径

- 不连接券商、不自动交易、不发起预测/AI。**手工“补记成交”**（既有流水接口）与**“提交模拟委托”**（新接口）严格区分：手工流水由用户填写日期/成交价/费用；模拟委托只填方向、代码、数量、限价，由服务端在目标交易日按 RAW 开盘价判定并写入流水。
- 目标交易日：委托提交日（上海时区）之后的第一个交易日（`independent_calendar` 交易日历中 `open=true` 的日期）。提交时不猜日期：`target_date` 初始为 NULL，结算时用行情服务内部交易日历（`GET /internal/v1/market/calendar?start=&end=`，要求覆盖至当日且范围连续、open 非空）解析；日历暂不可用或尚未覆盖下一交易日时委托保持待处理并等待重试，绝不按工作日猜测。
- 结算判定（目标日 T，当日 D，均上海时区）：
  - D < T：待处理（等待 T 开盘）。
  - D = T 且 T 日 RAW 未发布/无记录：待处理（等待行情更新）。
  - D > T 且 T 日无 RAW 记录：待核对（缺行情，不使用旧价格，冻结保留）。
  - T 日 `tradeStatus != 1`：已失效（停牌）。
  - T 日开盘价缺失、非正数、非数字或不在当日 high/low 区间：待核对（价格异常，冻结保留）。
  - 开盘价有效：买入 `open <= limitPrice` 成交；卖出 `open >= limitPrice` 成交；否则当日失效（限价未满足）。
  - 成交价取 T 日 RAW 开盘价（字符串按四舍五入转分，与前端 `quotePriceToCents` 一致）；成交数量等于委托数量。
  - 行情服务不可用/返回异常：待核对（行情不可用，冻结保留），恢复后重试；同一委托最终只成交一次或失效/撤销一次。
- 冻结：
  - 买入：提交时冻结 `limitPrice × qty + 费用上限`（费用上限按限价与买入费率计算，成交按实际开盘价与费用扣减，差额自动释放）。必须有初始资金。
  - 卖出：提交时冻结可卖股数（当前有效持仓 − 其它未完成卖出委托冻结股数）；首版允许零股卖出与任意正整数卖出。
  - 冻结资金仍属于账户资产：账户“模拟现金”为可用现金（已扣除买入冻结），总资产 = 可用现金 + 冻结资金 + 持仓市值，不重复计入。
  - 未完成委托（待处理/待核对）期间：手工流水不得晚于最早未完成委托的 `target_date`（未解析时为 `submitted_date`）；手工买入不得使现金低于买入冻结；手工卖出/作废不得使持仓低于卖出冻结；初始资金不可修改；CSV 不可导入；归档重置需先撤销或等待结算。
  - 手工流水与委托成交共用流水表；委托成交流水带 `request_id = orderId`，备注 `模拟委托成交（委托号前 8 位）`，不可作为手工流水作废。
- 费用（服务端固定费率，仅用于模拟委托；与前端费用辅助默认参数一致）：佣金万分之 2.5（最低 5 元）、卖出印花税万分之 5、过户费万分之 0.1；各分项按分四舍五入（HALF_UP）后相加。买入不冻结卖出印花税。
- 幂等与并发：
  - `orderId` 由客户端生成，重试必须复用原委托号。同账号同 `orderId` 且数据相同返回已有委托（不重复冻结、不重复下单）；不同数据返回 409 `REQUEST_CONFLICT`。
  - 提交、撤销、结算都以 `user_account` 行 `FOR UPDATE` 串行化；撤销与结算并发只有一个生效（撤销成功则结算不再成交；成交成功则撤销 409）。
  - 撤销仅对未成交委托（待处理/待核对）有效；对已撤销委托重放返回原委托；已成交/已失效返回 409。
- 开关：`aistock.simulation.orders.enabled`（默认 true，环境变量 `SIMULATION_ORDERS_ENABLED`）关闭时拒绝新委托、禁止结算（含用户手动触发），允许查询与撤销；`aistock.simulation.orders.settle-enabled`（默认 true，环境变量 `SIMULATION_ORDERS_SETTLE_ENABLED`）关闭时只停止结算。定时结算间隔 `aistock.simulation.orders.settle-poll-ms`（默认 60000）。

## 二、数据迁移 V15

`V15__simulation_order.sql`：新增 `simulation_order`，`user_id` 外键指向本库 `user_account`；不跨库外键、不改 V14。

字段：`order_id CHAR(36) PK`、`user_id CHAR(36)`、`instrument_id CHAR(8)`、`side TINYINT`（1/-1）、`qty INT`、`limit_price_fen INT`、`fee_upper_fen INT`、`reserve_cash_fen BIGINT`、`status VARCHAR(16)`（PENDING/FILLED/CANCELLED/EXPIRED/NEEDS_REVIEW）、`reason_code VARCHAR(32) NULL`、`reason VARCHAR(200) DEFAULT ''`、`submitted_date DATE`、`target_date DATE NULL`、`filled_trade_seq INT NULL`、`filled_price_fen INT NULL`、`filled_fee_fen INT NULL`、`filled_at DATETIME(3) NULL`、`created_at`、`updated_at`。CHECK：方向、数量、限价、状态枚举、冻结金额与方向关系、成交字段全有或全无。

## 三、接口（均在 `/api/v1/users/me` 下，需登录、沿用 CSRF；不接收用户编号）

- `GET /simulation-orders`：本人全部委托（新到旧）。字段：`orderId,instrumentId,side,qty,limitPriceFen,feeUpperFen,reserveCashFen,status,reasonCode,reason,submittedDate,targetDate,filledTradeSeq,filledPriceFen,filledFeeFen,filledAt,createdAt,updatedAt`。
- `POST /simulation-orders`：严格 JSON `{orderId, instrumentId, side, qty, limitPriceFen}`。错误：400 `VALIDATION_FAILED`；422 `SIMULATION_INITIAL_CASH_REQUIRED`、`SIMULATION_ORDER_CASH_INSUFFICIENT`、`SIMULATION_ORDER_SHARES_INSUFFICIENT`、`SIMULATION_ORDER_LIMIT`；409 `REQUEST_CONFLICT`；503 `SIMULATION_ORDER_DISABLED`。
- `POST /simulation-orders/cancel`：`{orderId}`；404 `RESOURCE_NOT_FOUND`；409 `SIMULATION_ORDER_NOT_CANCELLABLE`；已撤销幂等返回。
- `POST /simulation-orders/settle`：仅结算本人到期委托并返回最新列表；暂停时 503 `SIMULATION_ORDER_DISABLED`。
- `GET /simulation-account` 新增 `frozenCashFen`、`openOrderCount`；`initialCashEditable` 同时要求无流水且无未完成委托。
- 手工接口新增拒绝：`SIMULATION_OPEN_ORDERS`(409)、`SIMULATION_ORDER_PENDING`(409)、`SIMULATION_ORDER_TRADE`(409)、`SIMULATION_ORDER_CASH_FROZEN`(422)、`SIMULATION_ORDER_SHARES_FROZEN`(422)。

## 四、前端

- `SimulationOrderCenter.vue` 嵌入 `SimBook`（`/portfolio` 与 `/simulation` 均可见，按 `owner` 隔离）：
  - 明确标题“提交模拟委托（下一交易日开盘限价）”，与手工“补记成交”表单区分。
  - 表单：股票、方向、数量、限价（元）；展示预计买入冻结金额与费用上限提示；客户端预检整手/正数/价格格式，服务端为最终校验。
  - 提交使用原委托号重试：网络/未知错误保留 `orderId` 并提示重试；字段变更后重新生成；成功后清空表单并通知父组件重读账户。
  - 委托列表：状态（待处理/已成交/已撤销/已失效/待核对）、方向/股票/数量/限价、目标日（未确认时说明等待交易日历）、冻结金额或冻结股数、原因说明、成交信息（成交流水序号、成交价、费用、时间）；未成交委托提供“撤销”；提供“检查到期委托”（调用 settle 并重读账本/账户）。
- 模拟账本总览新增“冻结资金”指标；模拟现金为可用现金；说明不重复计入资产；手工表单预检与说明补充冻结约束；新手引导更新为“补记成交 vs 模拟委托”两套边界。

## 五、验证与测试

- 单元测试：费用边界/舍入；交易日历解析（覆盖不足、不可用、不连续失败关闭）；行情判定（已发布/未发布/缺行情/停牌/价格异常/限价满足与不满足/服务不可用）。
- 隔离 MySQL 测试：买入冻结与现金不足、整手与零股、卖出冻结与超卖、幂等重放与同号不同数据、跨账号不可见/不可撤销、手工流水/作废/重置/改初始资金/导入守卫、成交与失效/停牌/限价未满足、行情不可用→待核对→恢复后仅成交一次、同日在目标日未发布保持待处理、不重复扣款/不双计冻结、撤销与结算并发、重复调度幂等、V14→V15 升级与重复启动。
- 前端测试：组件提交/重试原委托号/错误保留表单/状态与原因展示/撤销/检查到期/账户隔离；账本冻结资金口径与守卫文案；既有模拟账本、持仓页回归。
- 验收：真实浏览器覆盖入口、下单冻结、撤销释放、跨账号空态、375px、深色、键盘；结算路径用明确标注的夹具（真实行情服务 + 夹具委托）与隔离 MySQL 测试；未完成项如实保留。
