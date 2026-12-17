# 工程入口

入口组件，不计入五个业务服务。当前只有进程健康和工程状态端点，业务实现按后续 SDD 增量添加。独立启动：在 `backend/` 执行 `mvn -pl stock-gateway -am spring-boot:run`；默认端口 8080，可用环境变量覆盖。此端点不得标注为行情或预测完成。

D 批（2026-12-16）：`ProxyHeaderPolicy` 精确放行组合账本与估值分析路由——GET `/api/v1/users/me/portfolio-ledger`、`/portfolio-ledger/transactions`、`/portfolio-valuations`、`/portfolio-analytics`；POST `/portfolio-ledger/open`、`/portfolio-ledger/transactions`、`/portfolio-valuations`；禁止 query 透传，方法/后缀/大小写变体拒绝，鉴权与其余路由不变。网关全量 114 项测试通过（含 D 批新路由边界）。

E 批（2026-12-16）：`ProxyHeaderPolicy` 精确放行使用偏好与学习相关路由——GET/PUT `/api/v1/users/me/preferences`；POST `/preferences/skip`、`/preferences/reset`；GET `/learning`；POST `/learning/favorites`；GET `/risk-quiz`；POST `/risk-quiz/attempts`；GET `/quiz`；POST `/quiz-attempts`；禁止 query 透传，拒绝方法/后缀/大小写变体，鉴权与其余路由不变。网关全量 115 项测试通过（含 E 批新路由边界）。

F 批（2026-12-16）：`ProxyHeaderPolicy` 精确放行策略回测与模型研究路由——GET `/api/v1/users/me/backtest-strategies`、`/api/v1/users/me/backtests`、`/api/v1/users/me/backtests/{uuid}`、`/api/v1/model-evaluation/comparison`、`/api/v1/model-evaluation/applicability`；POST `/api/v1/users/me/backtest-strategies`、`/api/v1/users/me/backtests`、`/api/v1/users/me/backtests/compare`。`ModelApiProxyController` 代理两个模型研究路径并对任何查询参数直接返回 400 `VALIDATION_FAILED`；`UserApiProxyController` 对回测路径拒绝额外查询参数；非法 UUID、未知后缀与方法变体由网关白名单拒绝（404 `RESOURCE_NOT_FOUND`），鉴权与其余路由不变。网关全量 119 项测试通过（含 F 批新路由边界）。

G 批（2026-12-16）：`ProxyHeaderPolicy` 精确放行反馈 GET/POST（`/api/v1/feedback`、`/api/v1/feedback/{uuid}`、`/api/v1/feedback/{uuid}/actions`、`/api/v1/admin/feedback`、`/api/v1/admin/feedback/{uuid}`、`/api/v1/admin/feedback/{uuid}/actions`）、用户审计 `GET /api/v1/admin/audits`、模型审计 `GET /api/v1/admin/model-audits`、数据质量 `GET /api/v1/admin/market-data/quality` 与 AI 用量 `GET /api/v1/admin/statistics/ai-usage`；`UserApiProxyController` 增加 `/api/v1/feedback/**` 映射并仅对审计透传 `traceId/limit`；`ModelApiProxyController` 增加模型审计映射与查询透传；`AdminStatisticsApiProxyController` 增加 ai-usage 分支；`AdminMarketDataProxyController` 增加 quality 路径与校验分支；审计/统计/行情数据 CORS 同步补齐。网关非 MySQL 全量 119 项通过。
