# 模拟账本 2.0 阶段 4 执行计划（复盘统计与基准）

## 范围

1. 行情服务新增只读 `index-daily`：CSI_300 合并 expanded + 快照，SSE_COMPOSITE 仅快照；服务 token、精确 query、无写库、无新迁移。
2. 用户服务新增 `SimulationMarketHistoryService` + `GET /api/v1/users/me/simulation-market-history`：按有效流水范围读取股票 RAW 日线与 CSI_300；单序列降级；网关精确放行 GET。
3. 前端新增 `simulationAnalytics.ts`：卖出事件统计、权益曲线/回撤、同期收益、基准对比；SimBook 展示交易统计并支持按需加载权益/回撤/基准；帮助与引导同步。
4. 文档、测试与阶段 5 交接。

## 关键决策

- 复盘计算放在前端纯函数，复用既有 `book`/金额口径；后端只提供只读行情历史，避免跨服务读库和在服务端复制交易算法。
- 权益曲线只在完整可估值日计算，缺失日期不补前值；评价区间以实际可用估值点首末为准。
- 基准优先沪深300，要求覆盖评价区间起止日；否则降级为起始持仓同股票等权买入持有；仍不可得标记不可用。
- 行情相关区域按需加载，交易统计不依赖行情，行情不可用不影响账本和统计展示。
- 本轮不新增数据库迁移，不复制真实持仓，不改生产数据。

## 执行结果（2026-12-16，尚未部署）

- 行情服务：新增 `IndexDailyService`/`IndexDailyController` + `IndexDailyControllerTest`（1 项）、`IndexDailyMysqlTest`（2 项），覆盖 token/精确 query、expanded 与快照合并及重叠优先级、SSE 快照、EMPTY/NO_DATA、非法区间/指数；3 项通过。此前 raw-daily 定向 4 项通过；**完整行情服务全量测试留阶段 5**。
- 用户服务：新增 `IndexDailyClient`、`SimulationMarketHistoryService`、`SimulationAnalyticsController`；全量 **169 项通过、0 失败**（新增 history 服务 3 项、控制器 1 项）；common 67 项通过；网关全量 **107 项通过**（含新路径策略）。未新增 DB 迁移。
- 前端：新增 `simulationAnalytics.ts` 与 5 项纯函数测试；SimBook 交易统计 + 按需加载权益/回撤/基准 + 缺失日/降级说明；API 增加 history 调用；帮助/引导更新；**123 文件、536 项测试通过**；`vue-tsc --noEmit`、生产构建通过；入口 JS gzip **174.22 kB**，PortfolioPage chunk gzip 34.11 kB。
- 尚未执行：镜像构建与部署、行情服务 `index-daily`/`raw-daily` 实际联通、真实浏览器/API 验收、阶段 5 数据备份与清理；按总体计划在阶段 5 统一执行。
- 阶段 5 补记：上述部署/联通/真实API与浏览器验收、备份与清理已完成；行情服务全量回归412项中4项为既有Tushare外部夹具失败，排除3个Tushare类后407项通过。详见 [阶段 5](2026-12-16-simulation-account-phase5.md) 与 [验收记录](../../verification-20261216-simulation-account.md)。
