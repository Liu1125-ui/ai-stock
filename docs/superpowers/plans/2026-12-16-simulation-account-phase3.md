# 模拟账本 2.0 阶段 3 实施计划：真实交易规则、参考价与费用辅助

日期：2026-12-16。依据：[阶段 3 规格](../specs/2026-12-16-simulation-account-phase3.md)、[阶段 0 数据探针](../specs/2026-12-16-simulation-data-availability.md)。本文件为阶段 3 实施顺序与测试清单。

## 实施顺序

### 1. 行情服务：raw-daily 内部端点

- 在 `stock-market-service` 增加 `RawDailyService` + `RawDailyController`（`/internal/v1/market/raw-daily`），只读查询 `instrument_data_head`/`market_daily_bar` 的 baostock RAW 版本；不写库、不走网关、不接证据门禁；由现有 `CandidateRequestFilter` 校验服务 token。
- 参数严格（instrumentId/from/to 各一个、日期范围与今天约束）；返回 instrumentId/state/versionId/bars（date/open/high/low/close/tradeStatus）；NO_DATA/EMPTY/AVAILABLE 状态。
- 新增控制器测试（token/query/GET-only）与真实 MySQL fixture 测试（状态、停牌、区间、字段）；运行现有行情测试回归。
- 不改公开 API 和已有证据端点；端点部署留阶段 5。

### 2. 用户服务：规则、行情校验器与客户端

- 新增 `RawDailyClient`（Feign + X-Service-Token + 超时/异常处理）与 `SimulationMarketGate`（按股票分组、一次请求取区间、逐行校验日期/停牌/价格区间、上游异常 503、无 bar/停牌/越价 422）。
- 扩展 `PersonalStorage.validate`：新增可卖数量/T+1、买入整手、旧历史行不追溯（strictFrom 机制），保留原有日期/现金/费用/超卖/300 条校验；作废行不参与可卖计算。
- 追加对新增行做本地严格校验 + 行情校验；CSV 预检/回导对全部新行做严格校验 + 行情校验；幂等重放不调用行情、作废/归档/导出不调用行情；失败不落库。
- 构造器兼容：保留 `new PersonalStorage(db)` 测试入口（不接行情），Spring 注入真实 `SimulationMarketGate`。
- 测试：更新旧同日买卖用例；新增整手/T+1/可卖/零股/历史遗留/失败回滚/幂等不访问行情；`SimulationMarketGate` 单元；MySQL 集成（含 mock gate）；控制器错误码；网关/用户服务全量回归。

### 3. 前端：规则提示、参考价填入、费用辅助

- 纯函数：`tradeRuleError(rows, candidate)`（整手/T+1/可卖，服务端仍为准）；`calculateFee`（万分之费率、最低佣金、卖出印花税、过户费、分项四舍五入）与测试。
- `SimBook`：提交前规则预检；422/503 保留表单；参考价预览结果加“填入下一交易日与开盘价”按钮；费用辅助可折叠参数/计算/填入/分项，最终费用可覆盖；不自动提交/下单。
- 更新引导/帮助页：T+1、整手、零股、行情校验、旧数据边界、参考价和费用辅助口径。
- 组件/纯函数/API 测试；保留阶段 1/2 全部断言；前端全量、类型检查、生产构建、入口体积记录。

### 4. 阶段记录

- 更新阶段 3 计划结果、待办和相关 README；部署、真实浏览器/API 验收并入阶段 5（行情→用户→前端）。
- 不修改生产容器；不冒称已部署。

## 关键验收

- 100 股整数倍以外买入被拒；同一天买入不能当天卖出；跨日卖出/零股卖出按可卖数量；同日先卖后买/再卖按规则。
- 停牌、非交易日、无 RAW 日线、成交价越界被拒；行情服务不可用 503 且不落库；幂等重放不因行情变化失败。
- 旧历史记录保持原样可查看/作废/归档；旧 CSV 严格规则不通过时清楚报错、不部分导入。
- 参考价只预填、不自动提交；费用辅助分项与手工核对一致，最终以用户确认费用入库。

## 执行结果（2026-12-16，尚未部署）

- 行情服务：新增 `RawDailyService`/`RawDailyController`（`/internal/v1/market/raw-daily`，只读、服务 token 经 `CandidateRequestFilter`、精确 query；返回 NO_DATA/EMPTY/AVAILABLE + RAW bars + tradeStatus）。`RawDailyControllerTest` 2 项、`RawDailyMysqlTest` 2 项通过；**完整行情服务全量测试与 Tushare 探针边界留阶段 5**。
- 用户服务：新增 `RawDailyClient`、`SimulationMarketGate`、`PersonalStorage` 行情校验注入；新增整手/T+1/可卖数量/零股规则与历史行不追溯；追加、CSV 预检/回导接入行情校验，幂等重放不访问行情、失败不落库。`stock-user-service` 全量 **165 项通过、0 失败**（新增 5 项：规则单元、行情校验 3 项、gate 集成回滚/幂等）；`stock-common` 67 项通过；网关未改，阶段 2 的 107 项回归保持。
- 前端：新增 `simulationFee.ts`、`tradeRuleError`、参考价“填入下一交易日与开盘价”、费用辅助计算/填入、T+1/整手前端预检、422/503 保留表单；引导/帮助页更新。**122 个文件、530 项测试通过**；`vue-tsc --noEmit` 通过；生产构建通过；入口 JS gzip **174.24 kB**（与阶段 2 相同，仍远低于优化前 357.40 kB）。
- 尚未执行：行情/用户/前端镜像构建部署、生产 raw-daily 实际联通验证、真实浏览器/API 验收与临时账号/测试库清理；按总体计划在阶段 5 执行（部署顺序行情→用户→前端）。当前运行中的行情服务仍是 `digest1215`，没有 raw-daily 端点；用户服务/前端也尚未部署阶段 3 版本。
- 说明：T+1/整手/行情校验、参考价与费用辅助已实现；权益曲线/回撤/胜率/盈亏比/基准与统一验收仍待阶段 4/5。旧本机/旧 CSV 若含非整手、同日买卖或行情未覆盖日期，严格规则会拒绝；旧服务端历史流水保留但新追加按新规则。
- 阶段 5 补记：行情/用户/前端已部署并联通，T+1/整手/行情校验与参考价/费用辅助通过真实API与浏览器验收；行情全量回归中4项既有Tushare外部夹具失败，排除后407项通过。详见 [阶段 5](2026-12-16-simulation-account-phase5.md)。
