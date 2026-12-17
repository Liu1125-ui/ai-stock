# 管理员行情查询
作用：展示现存行情覆盖、版本、回执及有限日期诊断。
实现：本库只读RR查询、精确权限及纯函数检查，不执行补取或修复。

## 38 数据质量（`GET /api/v1/admin/market-data/quality?market=SH|SZ|HK&date=YYYY-MM-DD`）
- 仅管理员、仅 GET、精确 query（只有 `market` 与 `date` 各一个）、无 body；`date` 须为合法日期且不晚于上海今天。
- 期望集合：`instrument` 中 `demo_only=false` 且 `LEFT(instrument_id,2)=market`（与证券目录的市场前缀口径一致）。
- 每只证券取 `market_data_version` 中 `status='AVAILABLE'` 按 `published_at desc, version_id desc` 的最新一条（不读取 `instrument_data_head`、不按 provider 优先），再查该日 `market_daily_bar`。
- 原因：`NO_AVAILABLE_VERSION`（无可用版本）、`NO_BAR`（该日无 bar）、`SUSPENDED`（`trade_status=0`）、`INVALID_BAR`（`trade_status=1` 但 OHLC 非正或不满足 high≥max(open,close,low)、low≤min(open,close,high)，或异常状态）；`trade_status=1` 且 OHLC 有效记覆盖。
- 输出：`expectedCount`、`coveredCount`、`missingCount`、`coveragePercent`（2 位小数，`expectedCount=0` 时为 null，不伪造 100%）、`reasons[{code,count,samples}]`、`missing[{instrumentId,reason}]`（证券代码升序、最多 500 条，`detailLimit=500` 与 `detailTruncated`）、`failedTasks`（`/admin/tasks` 的 `type=MARKET_REFRESH&state=FAILED&createdFrom=date&createdTo=date` 跳转 query 与链接）。
- 对账：`covered+missing=expected`、`sum(reasons.count)=missing`；`reasons[].samples` 每原因最多 10 个且只从返回的明细中取（样本必能在明细中以相同原因找到）。
- `MarketDataQuality` 为纯函数（可单测），`AdminMarketReadRepository.quality` 在一个只读 RR 事务内一次查询并保证不写库；`AdminMarketQuery.quality` 是市场服务与网关共用的查询解析入口。
