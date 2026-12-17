# 管理员行情查询测试
作用：契约、游标、诊断与隔离数据库读取验证。实现：固定输入、真实JSON与隔离测试库，不调用供应商。

## 38 数据质量测试
- `AdminMarketQualityQueryTest`：精确 query、市场枚举、合法日期、上海今天边界、`readPath` 精确放行。
- `MarketDataQualityTest`：四类缺失原因与优先级、覆盖率舍入与空市场 null、样本上限 10、500 条明细截断、与独立明细对账。
- `AdminMarketQualityHttpTest`：仅管理员/仅 GET/单会话、精确参数与未来日期 400、无 body、空市场 null、503 映射；用与生产一致的 ISO 日期序列化。
- `AdminMarketQualityMysqlTest`（`@Tag("mysql")`，复用 `MarketDatabaseFixture`，需显式隔离测试库 `stock_market_test`）：正常/停牌/缺版本/缺 bar/非法 bar、最新可用版本（忽略 head、跨 provider）、500 条截断、空市场、未来日期/非法市场、汇总与独立明细对账、不写库。
  非法 bar 用例先临时 `ALTER CHECK ... NOT ENFORCED` 写入坏行，读取后删坏行并恢复 `ENFORCED`，再断言坏行无法写入。
