# 2026-12-16 G 批 AI 助手上下文、每日/每周复盘、用户反馈、数据质量、AI 用量与操作审计验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》G 批完成了 **33 AI 助手、34 每日复盘、35 每周总结、36 用户反馈、38 数据质量、39 AI 用量、40 操作审计** 的规格、源码、迁移、网关精确路由、前后端测试、本机 Docker 更新部署与真实浏览器验收；**37 公告管理按计划继续暂缓**（不建表、不开放入口、不计入本轮交付）。40 项清单由 30 项已勾选更新为 **37 项已勾选、3 项未勾选**（10 待真实样本、16 暂缓、37 暂缓）。本轮 7 项均可勾选。G 批验收时按用户要求未修改论文；**2026-12-17 已按用户确认完成论文同步**（见 `论文/论文同步记录_20261217.md`），AIGC/PaperOK 报告与答辩申请表的查重率、字数仍需重新检测后刷新。

## 一、范围与口径

- **33 AI 助手上下文**：新增按账号隔离的 `stores/aiContext.ts`（只存记录类型、简短标签、来源路由、记录 ID、更新时间，不存问题/回答/金额/密钥/邮箱；sessionStorage 持久；账号切换/退出清理；不自动请求）。行情分析、预测记录、股票对比、持仓估值面板在打开已保存记录时登记；`/ai` 显示最近记录、来源、时间、清除与“回到原记录”。来源路由仅用前端固定映射，不接受任意 URL。
- **34 每日复盘**：复用 `GET/POST /api/v1/messages/closing`。通知库 V12 为 `closing_preference` 增加 `simulation`（默认 false）/`verification`（默认 true），旧行兼容；POST 严格校验布尔字段。`verification=true` 时正文加入当日目标核验点数与 5/5 完整/部分/未核验条数；`simulation=true` 时正文加入模拟总资产、总收益率、已实现盈亏（不可用写明原因，不以 0 冒充）。用户内部只读 `GET /internal/v1/users/{owner}/closing-simulation?day=` 仅用本人有效流水、初始资金与当日 RAW 收盘；预测内部 `GET /internal/v1/prediction-verifications/closing/{owner}/{day}` 保留 `count` 并扩展 `fullCount/partialCount/unverifiedCount`。沿用 `closing_digest` 主键与 `NONE→UNKNOWN→ACCEPTED/REJECTED` 条件占用，同一用户同一交易日最多投递一封，已受理/未知/拒绝不重发。
- **35 每周总结**：复用 `GET /api/v1/messages/closing` 响应的 `weekly` 数组（最近 8 个有数据交易周，不发邮件）。按周一至周五分组，只使用实际存在 `closing_digest` 的日期；节假日/未生成日不补造。周收益取周内最早与最晚模拟净值，`(endEquity - startEquity - netFlow) / startEquity × 100`，净现金流为（首日，末日]合计（本轮模拟账户无出入金，固定 0）；不足两个净值日或起始净值为 0 时返回 null 并说明原因；**不累加日收益率**。
- **36 用户反馈**：用户库 **V21** 新增 `feedback_ticket`、`feedback_message`、`feedback_action`。状态 `OPEN/ACCEPTED/REPLIED/CLOSED`；用户提交、回复（非关闭→OPEN）、关闭、重新反馈（CLOSED→OPEN）；管理员受理（OPEN→ACCEPTED）、回复（非关闭→REPLIED）、关闭，并写入操作历史（操作者、动作、前后状态、traceId、时间）。普通用户仅本人，非本人/不存在统一 404 `FEEDBACK_NOT_FOUND`；`requestId` 幂等（同操作者唯一），`expectedRevision` 冲突 409，非法状态 422，非法输入 422，超限 413；无删除接口；响应不含邮箱/密码/令牌。
- **38 数据质量**：行情服务新增管理员只读 `GET /api/v1/admin/market-data/quality?market=SH|SZ|HK&date=YYYY-MM-DD`（复用 `AdminMarketDataAccessFilter`，精确 query、无 body、不晚于上海今天）。期望为 `instrument.demo_only=false` 且市场前缀匹配的全部证券；每只取最新 `AVAILABLE` 版本后检查当日 `market_daily_bar`，原因 `NO_AVAILABLE_VERSION/NO_BAR/SUSPENDED/INVALID_BAR`；覆盖+缺失=期望、原因合计=缺失；缺失明细上限 500（`detailTruncated`），样本每原因≤10 且取自返回明细；无期望证券时覆盖率为 null；失败任务只给 `/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=…&createdTo=…` 跳转，不跨库读取调度。
- **39 AI 用量**：预测库 **V26** `ai_usage_event` 仅 12 列元数据（kind/outcome/external_request/cache_hit/duration/token/model/error_code 等），CHECK 约束一致性，**无密钥/问题/回答/邮箱/口令列**。统一包装全部 6 类 AI 入口，记录外部成功/失败、缓存复用（不调用模型）、`AI_BUSY` 忙拒、后处理失败与 token（缺失写 NULL）；记录失败不影响业务。管理接口 `GET /api/v1/admin/statistics/ai-usage?from=&to=` 返回计数、分类、错误码、token 已知/未知、并发上限与忙拒、说明；无事件空窗口返回 0/null，不伪造。前端统计页新增第 6 分区。
- **40 操作审计**：复用 `user_audit` 与 `model_release_event`，无新迁移。`POST /api/v1/users/me/simulation-ledger/reset` 成功后在同一事务写 `SIMULATION_LEDGER_RESET`（trace 取合法 `X-Trace-Id`，否则回退 requestId）；权限修改沿用 `ACCOUNT_STATUS`/`EXPERIMENT_GRANT`。用户服务 `GET /api/v1/admin/audits?traceId=&limit=` 精确按 `trace_id` 过滤；预测服务 `GET /api/v1/admin/model-audits?traceId=&limit=` 按 `operation_id`（响应派生 `traceId`）过滤；仅管理员，仅白名单字段，不返回邮箱、密码、令牌、模型理由原文、`result_json`、`request_hash`；`/admin/audits` 合并展示并复用“任务操作历史”入口 `/admin/tasks`。
- **网关**：`ProxyHeaderPolicy` 精确放行反馈、审计、数据质量与 AI 用量路径；`UserApiProxyController` 增加 `/api/v1/feedback/**` 并仅对审计透传 `traceId/limit`；`ModelApiProxyController` 增加模型审计映射与查询透传；`AdminStatisticsApiProxyController` 增加 `ai-usage` 分支；`AdminMarketDataProxyController` 增加 `quality` 路径与校验；用户/预测安全配置与 CORS 同步；`TasksPage` 读取 `type/state/createdFrom/createdTo` 初始筛选以承接失败任务链接。

## 二、代码与数据变更

- **规格/计划**：`docs/superpowers/specs/2026-12-16-batch-g.md`、`docs/superpowers/plans/2026-12-16-batch-g.md`（五条并行工作流 + lead 集成）。
- **用户服务（V20→V21）**：`V21__feedback.sql`；`com.aistock.user.feedback` 包（记录、策略、服务、用户/管理员控制器、严格 JSON/幂等/修订）；`admin/AdminAuditController`、`AdminAuditQuery`、`AuditView`、`AuditRepository.list`、`AdminUserService.audits`；`PersonalStorage.reset` 事务内写重置审计、`SimulationLedgerController` 传 trace；`alert/ClosingSimulation*` 内部只读模拟摘要；`SecurityConfiguration` 放行 `/api/v1/feedback/**` authenticated；`AuthDatabaseFixture` 清理反馈三表。
- **通知服务（V11→V12）**：`V12__closing_digest_extensions.sql`；`CloseDigest` 偏好/正文/结构化列/幂等/降级；`ClosingWeeks` 周聚合；`pom.xml` 仅 test-scope H2；隔离 SMTP 测试 `CloseDigestIntegrationTest`、纯函数/单元 `CloseDigestTest`/`ClosingWeeksTest`、真实 MySQL `CloseDigestMysqlTest`。
- **预测服务（V25→V26）**：`V26__ai_usage.sql`；`aiusage` 包（事件、仓库、记录器、尝试、Maas 装饰器、配置）；`AiUsageStatistics*` 管理查询；`explanation/analysis/comparisonai/question/portfolioquestion` 最小用量钩子（保留旧构造器/旧测试兼容）；`DigestVerifications` 扩展；`ModelAuditController`/`ModelAuditQuery`/`ModelRepository.audits` 及 `ModelRecords.ModelAudit` 派生 traceId；`PredictionSecurityConfiguration` 放行 `ai-usage` 与 `model-audits`；`PredictionSessionFilter` 放行 `ai-usage`。
- **行情服务（无新迁移，仍 V33）**：`AdminMarketQuery` 增加 `QUALITY`、`quality()` 与 `readPath` 放行；`AdminMarketReadController` 新增 `/quality`；`AdminMarketReadRepository.quality`、`MarketDataQuality` 纯函数、`AdminMarketRecords` 质量记录；`MarketSecurityConfiguration` CORS 补 quality。
- **网关**：`ProxyHeaderPolicy`、`UserApiProxyController`、`ModelApiProxyController`、`PredictionPublicClient.getWithQuery`、`AdminStatisticsApiProxyController`、`AdminMarketDataProxyController`、`AdminMarketDataCorsConfiguration`、`AdminTaskCorsConfiguration`、`AdminMarketQuery.readPath` 联动。
- **前端**：`stores/aiContext.ts`、`stores/auth.ts`（仅账号切换清上下文，修复初次加载清空持久上下文的边界）、`AiAssistantPage.vue`、四个 Q&A 面板上下文登记；`api/feedback.ts`、`pages/feedback/`、`pages/admin/feedback/`；`pages/messages/ClosingDigest.vue` 与 `api/messages.ts` 类型；`api/marketQuality.ts`、`pages/admin/data-quality/`；`api/aiUsage.ts`、`pages/admin/statistics/AiUsageSection.vue` 与 `StatisticsPage.vue` 第 6 分区；`api/audits.ts`、`pages/admin/audits/`；`router/index.ts` 与 `App.vue` 新增 `/feedback`、`/admin/feedback`、`/admin/data-quality`、`/admin/audits` 及导航；`TasksPage` 初始筛选；`HelpPage` 增加 G 批说明与反馈入口；`api/auth.ts` 将 `/feedback` 纳入 401 全局事件。
- **文档**：G 批规格/计划/验收记录；40 项清单 G 段勾选、pending/implementation-status/README 与服务/迁移说明更新；G 批验收时论文未改（2026-12-17 已同步，见 `论文/论文同步记录_20261217.md`）。

## 三、迁移与测试

- **隔离 MySQL（一次性容器 `aistock-g-test-mysql`，`127.0.0.1:13316`，四库：`stock_user_test/stock_prediction_test/stock_market_test/stock_notification_test`；验收后已删除容器与测试密码文件）**：
  - 用户服务全量 MySQL：**333 项通过**（含 V20→V21 `FeedbackMigrationMysqlTest`、反馈状态机/隔离/幂等/并发/列表/敏感字段 `FeedbackMysqlTest`、用户审计 `AdminAuditMysqlTest`/`AdminAuditHttpTest`、模拟收盘 `ClosingSimulationMysqlTest`、账本重置审计、既有 A–F 回归）；`runtime/batch-g-user-market-mysql-tests.log`。
  - 预测服务全量 MySQL：**443 项通过，2 项历史跳过**（含 `AiUsageStatisticsMysqlTest`、`ModelAuditMysqlTest`、`DigestVerificationsMysqlTest`、`ModelHttpTest` 新 admin 审计用例及既有回归）；`runtime/batch-g-prediction-notification-mysql-tests.log`。
  - 通知服务全量 MySQL：**181 项通过**（含 `CloseDigestMysqlTest`、隔离 SMTP 幂等/并发/降级、V10→V12 技术代码升级与既有回归）；同上日志。
  - 行情服务：G 批 MySQL 定向 `AdminMarketQualityMysqlTest` + `AdminMarketReadMysqlTest` **11 项通过**（`runtime/batch-g-market-mysql-tests.log`）；全量 MySQL 447 项中仅 3 个既有 Tushare 外部夹具类失败 4 项、跳过 3 项，属既有 13326 探针/夹具边界（见 F 批与 `pending-items.md`），其余通过。
  - 第一轮全量 MySQL 暴露并修正：`AiUsageStatisticsMysqlTest` 对 MySQL CHECK 的异常类型（SQLState HY000 → `DataAccessException`）；`CloseDigestMysqlTest` 夹具漏 `alert_trigger` 必填列；`ClosingSimulationMysqlTest` 市值/权益期望少乘 100（实现正确）；`AdminAuditHttpTest` 测试 Config 漏 `SimulationLedgerController` 且未启用事务管理（补 `@EnableTransactionManagement` + `TransactionManager`）；5 个历史迁移测试的“升到最新”条数随 V21 同步并补 V21 断言（Backtest/Learning/Portfolio/BatchC/SimulationOrder）。
- **后端非 MySQL 全量**：`mvn -B -Pcli-build test` → common 67、gateway 119、user 157、market 223（1 跳过）、prediction 260、scheduler 152、notification 95，共 **1073 项，0 失败、1 跳过**（`runtime/batch-g-backend-full-tests.log`）。
- **前端**：全量 **171 文件 798 项通过**（`runtime/batch-g-frontend-tests.log`）；`vue-tsc --noEmit`、`vite build` 通过（`runtime/batch-g-frontend-typecheck.log`、`runtime/batch-g-frontend-build.log`）。修正：导航测试补 G 入口；`PortfolioAnalysisPanel` 的 sessionStorage 断言允许新增 AI 上下文键且校验不含金额；`TasksPage` 初始筛选类型收窄；`auth` 仅在账号切换（有上一账号）时清空上下文，避免刷新后清掉持久上下文。
- **浏览器验收中修正**：首轮发现 `auth` watcher 在初次 profile 加载时清空 sessionStorage 上下文，导致预测页→`/ai` 的上下文丢失；改为仅 `previous` 存在（账号切换）时清空，`signOut/forget` 仍显式清空；重建前端镜像后复测通过。另修正验收脚本两处把空态说明里的“预测记录”误判为上一账号上下文的断言。

## 四、部署、备份与运行核对

- **部署前状态**（`runtime/batch-g/backup/before-state.json`）：用户库 V20（2 账号、`user_audit` 1、无反馈/模拟流水/组合账本），预测库 V25（21 条预测、80 个核验版本、21 条模型事件、0 AI 用量），通知库 V11（0 收盘偏好/复盘），行情库 V33（5230 只证券）；旧镜像：行情/通知 `batch-c-20261216`，用户/预测/网关/前端 `batch-f-20261216`，调度 `sdd001`。
- **备份**：`before_stock_user.sql`（76,950 字节，SHA-256 `cacc237538de0e0be5b2bacf4bf92bbc4b234bfc9e1687aeb7ae4dd56f50e05d`）、`before_stock_prediction.sql`（2,067,637 字节，SHA-256 `017a2fd158a9a6131e88d60629510e97f99c638543da7ddf642bb5a9f203ccaa`）、`before_stock_notification.sql`（38,106 字节，SHA-256 `c34cdc47a1971defed99641573c5f25893656aee52b397d2e48318f62d836ddc`），`BACKUP_OK 10.8 s`；旧镜像、容器身份与备份摘要记录在 `before-state.json`。
- **构建与部署**：`build.py` 以旧镜像为基构建 `batch-g-20261216`（`runtime/batch-g-build.log`）；`deploy.py` 配置检查六服务 `image_ok=True diffs={} unexpected={}`、`CONFIG CHECK OK`，按行情→用户→预测→通知→网关→前端顺序 `up -d --no-deps --no-build --pull never`，全部健康就绪（`DEPLOY OK`，`runtime/batch-g-deploy.log`）。
- **验收后重建一次前端**（修复 33 的上下文持久问题）：`frontend` 重新构建并仅更新前端容器（`runtime/batch-g-build-frontend-fix.log`、`runtime/batch-g-deploy-frontend-fix.log`）；最终运行镜像：行情 `sha256:5cbed…`、用户 `sha256:61615…`、预测 `sha256:0bd03…`、通知 `sha256:5a6f7…`、网关 `sha256:44f69…`、前端 `sha256:06fb4…`（完整 ID 见各服务 `previous.txt`/`override.yaml` 与构建日志）；调度/算法/Nacos/MySQL 镜像未变。
- **运行与迁移核对**（`runtime/batch-g/verify_runtime.py`、`runtime/batch-g-verify-runtime.log`、`runtime/batch-g/after-state.json`）：用户库 **V21**、预测库 **V26**、通知库 **V12**、行情库 **V33** 均已应用；六服务健康 200/UP 或前端 200；`/feedback`、`/admin/feedback`、`/admin/data-quality`、`/admin/audits`、`/messages`、`/ai` 返回 HTML；网关未认证访问反馈/收盘/用户审计/模型审计/数据质量/AI 用量均 401；用户库 2 账号、`user_audit` 1、反馈三表 0、模拟流水 0；预测库 21 预测、21 模型事件、AI 用量 0；通知库 0 收盘偏好/复盘；行情 5230 证券。输出 `ok: true`。验收临时账号、预测、反馈、模拟、收盘与审计临时行已清理，既有数据未丢失。
- **回滚步骤（未演练）**：保留 `runtime/batch-g/<service>/previous.txt`、`override.yaml` 与三份备份 SQL；G 批前端 `previous.txt` 已还原为 `batch-f-20261216`（修复重建前原值另存 `previous-initial.txt`）。旧用户/预测/通知镜像启动会因 V21/V26/V12 迁移校验拒绝，须先用对应备份恢复三库（会丢失部署后写入；验收后这些新表/新列无业务数据），再切回旧镜像；行情仅代码变更可切回 `batch-c`；网关/前端可直接切回旧镜像。不要执行 `docker compose down -v`、不要删除数据卷或手工删除迁移记录。完整回滚演练尚未执行。

## 五、真实浏览器验收

脚本 `runtime/batch-g/acceptance/ui_acceptance.cjs`（Playwright + Edge headless；日志 `runtime/batch-g-acceptance-run.log`，报告 `runtime/batch-g/acceptance/ui-report.json`，截图 `runtime/batch-g/acceptance/screenshots/`）；临时账号由 `accounts.py create` 创建（两个普通账号 + 一个管理员，密码仅经环境变量传入、不落盘）。**14 项检查全部通过**（最终复跑 25.5 s）：

- **33**：真实发起并保存一条 SH600030 五日预测 → `/ai` 显示“预测记录 · SH600030”、记录编号与更新时间，“回到原记录”回跳 `/market/SH600030/predict`；同浏览器退出并登录第二账号后不显示上一账号上下文；页面未自动展示预测回答。截图 `g-ai-context.png`。
- **36**：用户提交反馈（`G批验收反馈-…`）并看到本人待受理；管理员受理、回复，操作历史含受理/回复与追踪；用户补充回复回到待受理、关闭后可重新反馈；管理员关闭并按 `CLOSED` 筛选；第二账号列表为空、跨账号详情 404。截图 `g-feedback-admin.png`。
- **34/35**：用户勾选“模拟表现/核验摘要”、关闭邮件并保存；收盘复盘在 2026-12-16 生成：正文为“沪深自选已覆盖 2/2 只，上涨 0 只，下跌 2 只…当日目标已核验 0 个预测点…模拟表现：总资产 11519.95 元，总收益率 15.20%，已实现盈亏 0.00 元”；邮件未发送（`mail=false`）；每周总结显示 2026-12-14 至 2026-12-18、已生成 1 天、末日自选覆盖 2/2、模拟净值 11519.95→11519.95、净现金流 0.00，并因“周内模拟净值不足两个交易日”不计算周收益（明确原因，未补造）。截图 `g-closing-weekly.png`。
- **38**：管理员查询沪市 2026-12-16：期望 2321、已覆盖 993、缺失 1328，覆盖+缺失=期望；页面展示原因计数与样本、缺失明细与失败任务；点击“查看当日失败行情更新任务”跳到 `/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=2026-12-16&createdTo=2026-12-16`，任务页类型/状态筛选已带入。截图 `g-data-quality.png`。
- **39**：管理统计页第 6 分区 “AI 用量” 正常渲染；本轮未触发 AI 调用，空窗口明确显示“暂无 AI 用量”与口径说明，不伪造数值。截图 `g-ai-usage.png`。
- **40**：用户模拟账本归档重置后，管理员按 `requestId` 查到 `SIMULATION_LEDGER_RESET` 与本人 operator/target/result/source；带 `X-Trace-Id` 禁用用户后按该 trace 查到 `ACCOUNT_STATUS`；按模型发布 `operationId` 查到 `PUBLISH` 模型审计；页面显示来源、动作、操作者、目标、结果、追踪编号，不出现 `result_json`/`request_hash`；“任务操作历史”链接指向 `/admin/tasks`。截图 `g-audit-ledger.png`、`g-audit-model.png`。
- **隔离/响应式/深色**：第二账号 `/ai` 无第一账号上下文、反馈列表为空、跨账号工单 404；375px 反馈页 `scrollWidth - innerWidth <= 1`；深色模式 `html.dark` 生效（背景 `rgb(16, 23, 32)`），数据质量页正常渲染。截图 `g-feedback-375.png`、`g-data-quality-dark.png`。
- **未覆盖/边界**：① 34 的真实外部邮件送达未做（验收关闭邮件，避免向真实地址外发）；“同一用户同一日报只投递一封”由隔离 SMTP 接收器 + 真实 MySQL 测试验证，真实送达留证仍为待办。② 35 浏览器当周仅一个复盘日，周收益按“不足两日”显示未计算；公式、现金流、不累加日收益与多日周聚合由 `ClosingWeeksTest`（7 项）及集成/MySQL 测试验证；周邮件本期不发送。③ 39 浏览器仅验证空窗口；成功/失败/缓存命中/忙拒/token 未知/对账由 36 项后端定向与 443 项预测全量测试验证，未发起真实付费 MaaS 调用。④ 40 未合并任务操作明细（复用链接）、未做完整回滚演练；`user_audit` 无 trace 索引，按 trace 查询为有序扫描，量大时需后续评估索引。⑤ 真实手机未测（仅 375px 模拟视口）。

## 六、清理与边界

- 临时验收账号及关联数据已 `accounts.py cleanup`：`accounts=2 tempLeftovers=0 orphanFeedback=0`（`acceptance/cleanup.log`）；临时预测、反馈、模拟、收盘、审计行已删除；隔离测试容器 `aistock-g-test-mysql` 与 `runtime/batch-g/test-db.env` 已删除，`docker ps` 确认生产六服务运行 `batch-g-20261216`，调度/算法/Nacos/MySQL 保持原镜像；未执行 `git commit`。
- **37 公告管理**：继续暂缓，无表、无接口、无页面入口，未纳入本轮勾选。
- **论文**：按用户明确要求暂不同步；已实现范围同步与答辩材料留待全部代码完成后统一处理。
- 已知边界：33 仅登记四类业务记录，不保存问题/回答正文；34 模拟账户本轮无出入金（净现金流 0），真实外部邮件送达待留证；35 周报仅站内、不补造节假日；36 无附件/删除/邮件通知；38 失败任务不跨库、与缺失证券非一一对应，明细上限 500、样本每原因≤10，覆盖率基于当前最新可用版本而非实时；39 不记录密钥/问题/回答，真实 MaaS 调用未触发，token 缺失按未知；40 模型登记事件无 operationId 显示“—”，审计为只读白名单，完整回滚未演练。

## 七、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-batch-g.md`；计划：`docs/superpowers/plans/2026-12-16-batch-g.md`；40 项清单：`docs/股票系统40项功能盘点与迭代计划.md`。
- 运行/部署：`runtime/batch-g/backup/`、`runtime/batch-g/{market,user,prediction,notification,gateway,frontend}/`、`runtime/batch-g-build.log`、`runtime/batch-g-deploy.log`、`runtime/batch-g-verify-runtime.log`、`runtime/batch-g/after-state.json`。
- 测试：`runtime/batch-g-backend-full-tests.log`、`runtime/batch-g-user-market-mysql-tests.log`、`runtime/batch-g-prediction-notification-mysql-tests.log`、`runtime/batch-g-market-mysql-tests.log`、`runtime/batch-g-frontend-tests.log`、`runtime/batch-g-frontend-typecheck.log`、`runtime/batch-g-frontend-build.log`、`runtime/batch-g-package.log`。
- 浏览器：`runtime/batch-g-acceptance-run.log`、`runtime/batch-g/acceptance/ui-report.json`、`runtime/batch-g/acceptance/cleanup.log`、`runtime/batch-g/acceptance/screenshots/*.png`（9 张，仅临时账号/测试数据，已清理）。
- 状态/待办：`docs/implementation-status.md`、`docs/pending-items.md`、`docs/README.md`、根 `README.md`。
