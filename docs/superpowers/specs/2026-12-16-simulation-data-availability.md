# 模拟账本 2.0 阶段 0：行情与基准数据可用性探针

日期：2026-12-16。探针时间：约 03:10–03:30（Asia/Shanghai）。方式：代码/迁移核对、生产数据库只读 SELECT、本机行情服务只读 GET；不修改文件、数据库、容器或外部数据，不输出 token/密码。本文只记录数据可用性，不代表阶段 3/4 已实现。

## 一、结论摘要

- 用户服务当前只有证券身份查询客户端 `MarketIdentityClient`，没有日线/日历/区间历史客户端；模拟账本阶段 1 不依赖行情数据，可独立实现。
- 公开 `/api/v1/instruments/{id}/daily` 依赖用户会话 Cookie，只适合前端展示；用户服务后端校验不应携带用户 Cookie 调它。
- 现有内部接口没有“模拟账本专用”的 RAW 日线端点；`comparison-raw-window` 可临时读出单日/区间 RAW bars 与 `tradeStatus`，但与对比证据语义绑定，且未来开启证据门禁会多出 headers，不建议作为模拟账本长期契约。
- 建议阶段 3 新增专用的只读内部端点 `GET /internal/v1/market/raw-daily?instrumentId=&from=&to=`（服务 token、不纳入证据门禁），由用户服务调用做交易日/停牌/价格区间校验；阶段 4 权益曲线可复用同端点。
- 沪深300有可用历史，但覆盖有限：`expanded_daily_version` 中 `SHI000300` 有 263 根 OHLC（2025-10-31→2026-11-30，`akshare-sina`，刷新未开启），`index_market_snapshot` 提供 2026-11-02→2026-12-15 的收盘价快照；上证综指只有 2026-11-02 起的收盘价快照。建议阶段 4 新增只读 `index-daily` 合并端点，基准仅在覆盖区间内显示沪深300；超出覆盖时按计划降级为同股票买入持有或明确不可用。
- 个股历史覆盖有限：首次发布只取 180 天，生产库中仅 SH600030、SH600276、SZ000002 从 2025-01-02 起有约 473 根；多数股票从 2026-06-08 起约 130 根。阶段 3 严格校验及阶段 4 历史曲线/基准无法覆盖更早交易；旧流水原样保留，但旧本机流水导入若含无行情覆盖的日期会被严格校验拒绝，不自动回填/放宽。

## 二、行情数据与接口

### 2.1 公开日线接口

- `GET /api/v1/instruments/{id}/daily`，参数 `from`、`to`、`basis`（RAW）、可选 `versionId`；默认 from/end 为近 3 个月，单次范围上限由 `aistock.market.max-query-months` 控制（默认 12 个月）。
- 返回 `DailyResponse`，bars 包含 OHLC、成交量/额、`tradeStatus` 及指标；数据来自已发布版本，含 `lastTradeDate`、`freshness`、`missingTradingDates` 等。
- 鉴权：网关 GET 放行 + `AISTOCK_SESSION` Cookie（`MarketAccessFilter`）；无 Cookie 直连/经网关均 401。因此它适合前端查询/参考价，不适合用户服务后端校验。
- 当前前端 `SimBook.vue` 已用它取下一交易日开盘价参考；阶段 3 可继续用于前端展示/参考，但服务端最终校验走内部端点。

### 2.2 内部只读接口现状

- 所有 `/internal/v1/market/**` 当前经 `CandidateRequestFilter` 校验唯一且匹配的 `X-Service-Token`；`/internal/v1/instruments/**` 由控制器校验同一 token。内部端点不经网关，网关不暴露 `/internal`。
- `comparison-raw-window`：`GET /internal/v1/market/comparison-raw-window?instrumentId=&from=&to=`，SH/SZ 六位股票、区间不超过 1 年，返回 `bars[]`（含 `tradeStatus`）和 `calendar[]`；实测单日/区间/停牌日可返回。问题：语义属于对比证据；生产当前 `MARKET_VERSION_EVIDENCE_GATES_ENABLED=false`，若以后开启，需 `X-Market-Use-*` 证据 headers，模拟账本不应依赖这种耦合。
- `analysis-evidence/{id}?from&to&versionId`：要求显式 versionId，返回 RAW bars；受 12 个月限制，语义绑定 `STOCK_ANALYSIS` 证据；不适合模拟账本长期依赖。
- `forecast-raw-window`：只返回最近 60 根、无 `tradeStatus`、受 freshness/completeness 门禁；不能用于任意单日/区间校验。
- `alert-boundary/{id}`：只返回最新已发布日期/生效边界，无 OHLC/停牌；不能做价格区间校验。
- `calendar`：`GET /internal/v1/market/calendar?start=&end=`，≤400 天、服务 token、要求近 7 天 TTL 的新鲜快照；当前 head 约覆盖 2025-12-15→2026-12-16，更早区间可能 503。它可用于辅助，但不应成为校验的唯一依据（覆盖不足）。
- `index-snapshot/current` 和公开 `market-overview` 只返回最新快照，不含完整历史；指数历史只能读取数据库 JSON 或新增只读端点。

### 2.3 阶段 3 建议实现

- 新增 `GET /internal/v1/market/raw-daily?instrumentId=&from=&to=`：只读、服务 token、不纳入证据门禁、仅 SH/SZ（阶段 3 严格模式仅支持沪深）；允许 `from=to` 单日；返回 `state/actualRange/bars[]`（date、open、high、low、close、tradeStatus）及可选 calendar；越界/无数据返回明确状态，用户服务 fail closed。
- 校验口径：成交日必须存在该股 RAW bar 且 `tradeStatus` 表示正常交易（生产库有停牌 `tradeStatus=0` 行）；价格在当日 low/high 之间（含端点；涨跌停一字板可能 `high==low`，不能要求 high>low）；不使用“所有股票昨天都已发布”的假设——不同股票最新已发布日不同。
- 交易日/停牌判断优先使用该股实际 bar + `tradeStatus`；日历只作辅助，不使用 `calendar` 覆盖不足作为放行依据。没有 bar 的日期拒绝，避免把数据缺口/休市混为一谈。
- 若阶段 3 需要快速验证，可临时复用 `comparison-raw-window`，但必须在规格中标注证据门禁依赖并计划切换专用端点；若直接实现专用端点，应同步部署行情服务（当前运行镜像 `digest1215`，需重建）并补用户服务客户端、超时/降级测试。

## 三、历史行情、权益曲线与基准

### 3.1 个股历史覆盖

- `market_daily_bar` 约 344.8 万行（information_schema 估算），有 OHLC/tradeStatus；价格精度 decimal(20,6)，生产数据价格均 ≤ 2 位小数，可精确转换到分。
- 首次发布只取 180 天；当前生产 head 覆盖差异很大：仅 SH600030、SH600276、SZ000002 从 2025-01-02 起（约 473 根）；其余多数从 2026-06-08 起（约 129–130 根）；SH600036 从 2026-05-25、SH600519/SH601633/SZ002216/SZ002304 从 2026-06-01。
- 最新已发布日逐股不同：探针时 5,223 只 baostock 标的中约 1,333 只到 2026-12-15、3,270 只到 12-14、619 只到 12-11、1 只到 12-04；60 个 head 为 `SOURCE_TIMEOUT`、1 个为 `MARKET_DATA_INCOMPLETE`；目录回填仍在分批推进。
- 对阶段 3/4 的影响：严格校验会拒绝无 bar/停牌/无数据日期；权益曲线、同股票买入持有基准只能在持有品种的实际覆盖区间内计算；历史区间早于 2026-06-08 的多数股票无法给出完整基准/回撤曲线。不得用缺失区间拼接或模拟数据补足。

### 3.2 指数历史

- `index_market_snapshot`：16 个快照，最早数据为 2026-11-02，聚合覆盖 `CSI_300` 与 `SSE_COMPOSITE` 各 32 个交易日（2026-11-02→2026-12-15），只有收盘价，无 OHLC；现有接口只返回最新两个点。
- `SHI000300` 另有 13 个月 OHLC 历史：`expanded_daily_version` 中 263 根，2025-10-31→2026-11-30，provider `akshare-sina`，当前 `MARKET_EXPANDED_DAILY_REFRESH_ENABLED=false`，数据停在 11-30。
- `SSE_COMPOSITE` 没有长历史；`market_daily_bar`/`instrument_data_head` 中没有指数行。
- 结论：沪深300在 2025-10-31→2026-12-15 可拼出收盘序列（需合并 expanded 与快照，注意 11-30 两个来源数值略有精度差；冻结合并优先级/精度规则）；无法覆盖更早或更晚区间。

### 3.3 阶段 4 建议实现

- 优先新增只读 `GET /internal/v1/market/index-daily?indexId=CSI_300|SSE_COMPOSITE&from=&to=`（服务 token、不纳入证据门禁），从 expanded 与快照合并收盘序列并返回来源/覆盖区间；不把历史 JSON 直接暴露给前端。
- 权益曲线：复用 raw-daily 端点获取每个持仓在流水日期区间的 RAW 收盘价，按日构造模拟持仓市值；只在实际有 bar 的日期估值，缺失日期标注不可用，不自行用前值填充；现金需按阶段 1/2 的账户模型计算。
- 基准：优先沪深300；只有基准覆盖完整覆盖评价区间时才显示指数对比；否则按计划降级为“同期同股票买入持有”（仍需个股行情覆盖）或明确“基准不可用”。不得估算、拼接缺口或把未覆盖区间说成完整对比。
- 若阶段 4 需要更早的沪深300或上证历史，需要额外设计指数历史采集/回填（数据源与任务），本轮不把它假设为已有能力。

## 四、用户库与模拟账本现状核对

- 生产 `stock_user` Flyway 最高为 V9；`simulation_trade` 列 `user_id, seq_no, request_id, instrument_id, trade_date, qty, price_fen, fee_fen`，PK(`user_id, seq_no`)，索引(`user_id, request_id`)，FK→`user_account`；生产当前 **0 行、0 用户**。
- 当前接口只有 `GET/POST /api/v1/users/me/simulation-trades`；网关精确放行该路径；POST 需 CSRF/Origin。现有模拟流水无非空账多笔（空账本可批量导入旧数据）、无 T+1/整手/停牌/价格区间/行情校验、无持久初始资金。
- 下一迁移版本应为 V10；阶段 1 新增 `simulation_account` 的 DDL/约束见[阶段 1 规格](2026-12-16-simulation-account-phase1.md)。旧流水保兼容；生产无行只是便利，不据此省略旧数据测试。

## 五、阶段 0 结论与后续动作

- 阶段 1（账户/初始资金/现金约束/基础总览）不依赖行情新接口，可立即开工。
- 阶段 3 采用专用只读 `raw-daily` 内部端点；需修改并部署行情服务、用户服务客户端，补服务 token、超时和失败降级测试；不采用证据门禁接口作为长期方案。
- 阶段 4 采用 `raw-daily` 做历史收盘读取，新增 `index-daily` 做沪深300合并；基准规则冻结为“覆盖完整才显示指数对比，否则同股票买入持有或不可用”；不承诺覆盖 2025-10-31 之前或停更后的指数历史。
- 严格校验会拒绝行情覆盖不足的旧日期；旧流水保留不删，旧本机流水若含早期日期无法通过严格校验时明确提示，不静默放宽。此影响应在阶段 3 规格和用户引导中写明。
- 部署注意：新增内部端点需要重建/部署行情服务（当前 `digest1215`）；用户服务新增行情客户端时统一服务 URL/服务发现配置并验证；阶段 5 统一部署与全量回归。
