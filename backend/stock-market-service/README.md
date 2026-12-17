# 行情服务

证券资料及行情数据归属。当前实现了带服务身份校验的联调证券读取接口 `GET /internal/v1/instruments/{id}`，以及模拟账本使用的只读内部 RAW 日线接口 `GET /internal/v1/market/raw-daily`（阶段 3）和指数历史接口 `GET /internal/v1/market/index-daily`（阶段 4；CSI_300 合并 expanded + 快照，SSE_COMPOSITE 仅快照）。这些内部接口服务 token 经统一内部过滤器，不写库、不经网关、不接入证据门禁，需与用户服务同批部署。使用 Flyway 管理本服务表；`DEMO-001` 为虚构联调样本，`demoOnly=true`，不可当真实行情。启动前设置 `SERVICE_TOKEN`，在 `backend/` 执行 `mvn -pl stock-market-service -am spring-boot:run`。默认端口 8082。Actuator `UP` 不表示行情数据业务已完成。

C 批（2026-12-16，无新迁移，仍 V33）：选股接口统一同一交易日快照口径并返回 `tradeDate`、`participated/missing/missingReasons`、`rulesSpec`、`scoreSpec` 与 `feature-score-v1` 评分（数据不足为 null）；新增市场情绪 `GET /api/v1/instruments/market-sentiment` 与排行 `GET /api/v1/instruments/market-ranking`（`type/page/size`，并列按代码升序，缺数不参与对应指标）；新增只读内部接口 `GET /internal/v1/market/technical-window/{id}`（服务令牌）供通知/用户服务核验 21 根正常交易日窗口与最新交易日。行业板块（16）因无可靠行业分类数据源暂缓，响应保留 `industryConfigured=false` 与空行业列表，不伪造分类。

G 批（2026-12-16，无新迁移，仍 V33）：新增管理员只读 `GET /api/v1/admin/market-data/quality?market=SH|SZ|HK&date=YYYY-MM-DD`（复用行情管理访问过滤器，严格 query/无 body/不晚于上海今天）。按市场期望非演示证券，取每只最新 AVAILABLE 版本检查当日日线，输出 `expectedCount/coveredCount/missingCount/coveragePercent/reasons/missing(≤500)/detailTruncated/failedTasks`；覆盖+缺失=期望、原因计数合计=缺失，样本取自返回明细；无期望证券时覆盖率为 null，不伪造 100%；失败任务只给 `/admin/tasks` 跳转，不跨库读取调度。细节见 `docs/superpowers/specs/2026-12-16-batch-g.md`。
