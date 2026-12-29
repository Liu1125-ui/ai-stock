# I 批 I1/I3 模拟委托撤单边界与结算并发验收记录

日期 2026-12-17；功能 08/09；问题 1、4；P0。环境：本机独立 MySQL `aistock-i-test-mysql`（127.0.0.1:13316/stock_user_test）与隔离测试数据；生产只读核对。镜像：用户 `batch-i1-20261217`（`ab441…`）、前端 `batch-i1-20261217`（`ed436…`）、行情 H13。

## 一、复现与规则

- 固定时钟复现：订单 05-07 提交、目标日 05-08；05-08 09:30 前 `cancel` 可撤；09:30 及以后旧实现仍可撤（H7 发现）；服务端现按目标交易日 **09:30（Asia/Shanghai）** 截止，严格早于可撤；等于/晚于拒绝（`SIMULATION_ORDER_NOT_CANCELLABLE`），冻结保留、等待结算；目标日缺失且日历无法确认时转 `NEEDS_REVIEW/CUTOFF_UNCONFIRMED`，保留冻结，日历恢复后可再撤/结算；已成交/已失效不可撤，重复撤销幂等。
- 目标日只由交易日历解析；不按“+1 自然日”猜测。订单 `cancelDeadline` 返回给前端；前端显示目标日、截止时间、状态原因、下次核对方式，过截止隐藏撤销按钮并提示等待结算；过期页面提交仍由服务端 409 拒绝。
- 结算在目标日开盘截止前只等待（`WAITING_TARGET`），不提前成交；截止后取行情证据。

## 二、I3 结算并发改造

- 外部日历/行情证据在事务外获取，日志记录 `order、target、priceBasis=RAW、versionId、kind、openFen`；短事务内 `SELECT ... FOR UPDATE` 锁用户，重读订单，复核归属、`PENDING/NEEDS_REVIEW`、`updated_at` 版本、目标日一致后才落账；不匹配则放弃本次写入，下次重读。成交、流水、订单终态同事务；冻结由开放订单派生，不重复计入。
- 定时 `settleAllDue` 与手工 `settleMine` 共用 `settleUser`；单用户异常 catch 后继续其他用户。
- 证据测试：行情 mock 阻塞时，同用户新委托在 3 秒内完成（证明未占用户行锁）；`marketDelayDoesNotHoldUserLockAndConcurrentCancelSettle20Rounds` 覆盖。

## 三、测试结果

- `SimulationOrderCutoffMysqlTest`（新增，`-Pauth-integration`）：**4 项通过**——截止前一秒/瞬间/后一秒买卖各一笔、重复撤销只释放一次、迟到撤销不改流水；周末/节假日/日历缺失；停牌/服务中断/恢复；行情阻塞不占锁 + 截后并发撤单与双结算 20 轮 + 截前等待/撤单 20 轮。
- `SimulationOrdersMysqlTest`：**6 项通过**（原 5 项 + 并发；其中“待核对截后可撤”旧断言已按 I1 规则改为截后拒绝、冻结保留）。
- 前端 `SimulationOrderCenter.test.ts`：**12 项通过**（新增截止时间展示/过截止禁用/提示）；`HelpPage.test.ts` 通过；全量前端 **175 文件 / 839 项通过**。
- **浏览器复验（交付后）**：`runtime/batch-b/acceptance/ui_acceptance.cjs` → `UI_ACCEPTANCE_OK`（10 项）：桌面订单中心、买入重试复用委托号、冻结/总资产、手工冻结守卫、键盘检查到期/撤销释放、真实行情夹具成交（2026-12-15 开盘 25.29）、卖出冻结/超卖拦截、跨账号隔离、375px 无溢出、深色模式；临时账号清理 `accounts=2`。该脚本为 B 批既有夹具（2026-12-15），不是 I4 自然次日成交。
- 后端全量 `mvn -B -Pcli-build test`：**BUILD SUCCESS，1116 项、1 跳过**；`SimulationOrdersMysqlTest`/`SimulationOrderCutoffMysqlTest` 为独立 MySQL 测试，未计入非 MySQL 全量。
- 证据：`runtime/i1-cutoff-tests.log`、`backend/stock-user-service/target/surefire-reports/*SimulationOrder*`、`runtime/i1-backend-full.log`、`runtime/i1-frontend-full.log`。

## 四、未完成/边界

- 未做“正常/行情延迟/超时”三组正式事务时长、锁等待、接口 P95、重试次数、积压订单的负载对比；仅用阻塞测试证明外部调用不占用户锁、20 轮竞争无重复成交；P95/积压数据**未实测**。
- batch-b 整页浏览器脚本已复跑并通过（见上）；其夹具为 2026-12-15，不代表自然次日成交。
- “异常时自动暂停新委托/结算”沿用现有 `aistock.simulation.orders.enabled/settle-enabled` 开关与运维暂停，未新增故障自动熔断；单用户失败隔离已有测试。
- 自然次日真实日线跨日成交见 I4 清单，未用夹具冒充自然结果。
