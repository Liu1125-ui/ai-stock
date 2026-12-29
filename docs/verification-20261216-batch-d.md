# 2026-12-16 D 批真实组合账本、资产曲线、风险、归因与基准验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》D 批完成了 **20 交易流水、21 资产曲线、22 风险分析、23 收益归因、24 基准对照** 的规格、源码、迁移、测试、本机 Docker 更新部署与真实浏览器验收，本轮可勾选上述 5 项。**16 行业板块**仍因缺少可靠行业分类数据源按计划暂缓，未勾选；22 的行业风险段固定标注暂不可用、不伪造归属。论文正文未改动，已实现范围同步列入待办。

## 一、范围与口径

- **20 交易流水**：用户库 V18 `portfolio_ledger`（每账号一份启用日期、期初持仓 JSON 快照、revision；期初现金固定为 0）、`portfolio_tx`（追加式流水，7 类 `BUY/SELL/DIVIDEND/FEE/DEPOSIT/WITHDRAW/CORRECTION`，每账号上限 1000 条）、`portfolio_valuation`（每日估值）。启用账本时复制当前手工持仓为期初快照并锁定手工持仓新增/修改/删除及 CSV 导入（409 `PORTFOLIO_LEDGER_ACTIVE`），`PositionService.list` 返回账本推导持仓（确定性 `positionId`、`bookRevision="L"+revision`），避免手工持仓与流水重复计入。`amount_fen` 统一为有符号现金影响（BUY 为 `−(q×price+fee)`、SELL 为 `+(q×price−fee)`、DEPOSIT/DIVIDEND 为正、FEE/WITHDRAW 为负、CORRECTION 现金增量可正可负）；平均成本按 6 位小数 HALF_UP；全时间线按 `(trade_date, seq_no)` 重放，任一时点现金或数量为负返回 422 `PORTFOLIO_LEDGER_INVALID_BALANCE`；同 `txId` 同内容幂等重放、不同内容 409 `REQUEST_CONFLICT`。
- **21 资产曲线**：按估值日保存 RAW 正常收盘价（上海 20:00 前 cutoff 为前一日），估值日须为账本启用日之后的开市日且不晚于 cutoff（422 `PORTFOLIO_VALUATION_DATE_INVALID`，日历不可用 503）；缺价标 `INCOMPLETE` 且 `marketValueFen/equityFen` 为 NULL，不填零、不沿用前值、不计入曲线，缺失原因区分 `NO_DATA/SUSPENDED/INVALID/UNAVAILABLE`；同内容重算 `reused=true`、内容变化覆盖更新 `reused=false`。曲线仅取完整、非过期估值点，仅 `DEPOSIT/WITHDRAW` 视为外部流，首点净值指数 100，按 `(equity_t − flow_t)/equity_{t−1}` 链式计算 TWR 与最大回撤；仅有入金且价格不变时 TWR 为 0（隔离 MySQL 测试覆盖）。
- **22 风险分析**：基准日为最近完整估值日，取该日持仓数量固定不变，读取截至基准日 60 自然日 RAW 行情，按最近 21 个共同交易日、20 个日收益率计算总体标准差（年化前波动百分比，4 位小数）与 Pearson 相关系数（单只持仓 `NOT_APPLICABLE`，零方差对 `null` 不计均值）；集中度按最近完整估值日各持仓市值占比，阈值配置 `aistock.portfolio.concentration-threshold-percent` 默认 50；行业风险固定 `UNAVAILABLE`（行业分类数据源暂缓）；`notes` 明确 21 日窗口/20 个日收益率、样本较短仅作参考、不构成确定结论。
- **23 收益归因**：取完整估值区间首末日估值与区间流水，分项 `行情影响 + 持仓变动影响 + 分红 + 费用 + 更正调整 + 外部净流入` 与 `实际权益变动` 对账，全部整数分计算；存在与最新账本不一致的完整估值时返回 `STALE` 并提示重新计算对应日期；恒等式由构造保证（隔离测试与浏览器验收均得到差异 0 分）。
- **24 基准对照**：通过内部 `index-daily` 读取沪深 300（`CSI_300`）**价格指数（不含分红）**，在组合完整非过期估值日与指数收盘点位的共同日期（≥2）上按相同资金调整口径比较组合收益、指数收益与超额；不足 2 个共同日或指数不可用时 `UNAVAILABLE`，页面保留组合曲线并隐藏不可比指标。
- **网关**：`ProxyHeaderPolicy` 精确放行 GET `/api/v1/users/me/portfolio-ledger`、`/portfolio-ledger/transactions`、`/portfolio-valuations`、`/portfolio-analytics` 与 POST `/portfolio-ledger/open`、`/portfolio-ledger/transactions`、`/portfolio-valuations`，禁止 query 透传，拒绝方法/后缀/大小写变体。
- **页面**：`PortfolioLedgerPanel`（启用说明/期初快照/推导持仓/逐股票数量核对/动态字段流水表单/流水表/网络失败复用原 `txId` 重试）、`PortfolioAnalyticsPanel`（估值记录与缺失原因、曲线、风险、归因、基准、日期保留重试）、`PortfolioPage` 启用后锁定手工编辑/移除/CSV 导入并显示锁定说明；`PositionCsvImport` 支持 `disabledHint`；`ValuationRisk.vue`/`valuationRisk.ts` 增加回撤、Pearson 相关、缺数与行业暂不可用纯函数。

## 二、代码与数据变更

- **规格**：`docs/superpowers/specs/2026-12-16-batch-d.md`。
- **用户服务（V18，迁移最高 V18）**：新增 `src/main/resources/db/migration/V18__portfolio_ledger.sql`（三表、检查约束、外键与索引）；新增 `PortfolioLedgerRecords`、`PortfolioLedgerService`、`PortfolioLedgerController`、`PortfolioValuationService`、`PortfolioAnalyticsService`、`PortfolioValuationController`、`PortfolioValuationJob`、`PortfolioSupport`；`PositionService`/`PositionImportService` 接入账本守卫与推导持仓；配置 `aistock.portfolio.concentration-threshold-percent:50`、`aistock.portfolio.valuation.{enabled:true,poll-ms:3600000,initial-delay-ms:120000}`。
- **网关**：`ProxyHeaderPolicy` 增加 D 批精确路由白名单与测试。
- **前端**：新增 `api/portfolioLedger.ts`、`pages/portfolio/portfolioLedgerView.ts`、`PortfolioLedgerPanel.vue`、`PortfolioAnalyticsPanel.vue`；扩展 `valuationRisk.ts`/`ValuationRisk.vue`、`PortfolioPage.vue`、`PositionCsvImport.vue`；新增/更新 API、纯函数、组件与页面测试。
- **部署配置**：无新增必填环境变量。新增可选配置 `aistock.portfolio.concentration-threshold-percent`（默认 50）与 `aistock.portfolio.valuation.*`（默认开启）。

## 三、迁移与后端测试

- **隔离 MySQL（独立一次性容器 `127.0.0.1:13316/stock_user_test`，验收后已删除容器与密码文件）**：
  - `PortfolioMigrationMysqlTest`（2）：空库迁移至 V18 且 V18 对象存在、重复 migrate 0；V17→V18 升级仅应用 V18，保留既有 `position`/`watchlist` 数据，新表可读写，重复启动 0。
  - `PortfolioLedgerMysqlTest`（3）：启用复制期初/幂等、启用后手工持仓与 CSV 导入 409、推导持仓/现金逐类型、卖超/现金不足/补录历史破坏余额 422、同号幂等与冲突、跨账号隔离与同 `txId` 合法、`PositionService.list` 推导持仓与 revision 一致。
  - `PortfolioValuationAnalyticsMysqlTest`（5）：完整/不完整估值与缺失原因、日期规则与日历不可用 503、曲线 TWR/回撤/归因逐项/风险/基准/追加历史流水后 STALE 与重算 `reused=false`、基准不可用仍保留曲线、未启用返回空/未启用、仅入金 TWR=0、单只持仓相关性不适用、2 日不足 21 个共同日 INSUFFICIENT、定时补齐幂等与坏账号异常隔离。
  - `BatchDControllersTest`（3）：严格字段/重复字段/尾随内容/query/超限 413/未认证 401 与业务错误状态映射。
  - `PortfolioValuationJobTest`（2）：单账号异常继续处理其他账号；读取账号失败时不写估值并跳过。
- **全量测试**：用户服务全量 **238 项 0 失败**（`runtime/batch-d-user-full.log`）；网关全量 **114 项 0 失败**（`runtime/batch-d-gateway-full.log`）；相关定向测试日志 `runtime/batch-d-ledger-test.log`、`batch-d-analytics-test.log`、`batch-d-controller-test.log`、`batch-d-gateway-test.log`。
- **前端**：新增/更新 `api/portfolioLedger.test.ts`、`portfolioLedgerView.test.ts`、`PortfolioLedgerPanel.test.ts`、`PortfolioAnalyticsPanel.test.ts`、`valuationRisk.test.ts`（新增回撤/相关/缺数用例并保留原 `risk()` 测试）、`PortfolioPage.test.ts`（账本启用锁定编辑/移除/CSV 导入与 `ledger-lock`）。`npx vitest run` **137 文件 619 项全部通过**（CSS 修复后复跑 `runtime/batch-d/frontend-d-fix-full.log` 仍 619 项通过）；`vue-tsc --noEmit` 通过；`npm run build` 通过。日志：`runtime/batch-d-frontend-full.log`、`batch-d-frontend-typecheck.log`、`batch-d-frontend-build.log`、`frontend-d-fix-targeted.log`、`frontend-d-fix-typecheck.log`、`frontend-d-fix-full.log`、`frontend-d-fix-build.log`。

## 四、部署、备份与运行核对

- **部署前状态**（`runtime/batch-d/backup/before-state.json`）：用户库迁移 V17（2 账号、5 自选、1 `position_book`、2 `position`，V18 三表尚不存在）；通知库 V11、行情库 V33；旧镜像：用户 `batch-c-20261216`（`sha256:ac4c44a6…`）、网关 `batch-c-20261216`（`sha256:7347cdb1…`）、前端 `batch-c-20261216`（`sha256:82cd1541…`）；行情 `batch-c-20261216`（`c0d0feab…`）、通知 `batch-c-20261216`（`e88b84c5…`）、预测 `batch-a-20261216`（`8f636f5b…`）、调度 `sdd001`（`3cb64f4e…`）。
- **备份**：`runtime/batch-d/backup/before_stock_user.sql`（62,928 字节，SHA-256 `651df640e37559fbdeff48fec1bba785ee59544c90f17f452aebb38f50c54981`）；旧镜像、tag、容器 ID 与 compose 配置文件记录在 `backup.py` 产出的 `before-state.json`。
- **构建与部署**：`build.py` 以旧镜像为基构建 `batch-d-20261216`：用户 `sha256:cac41f80a868765b4e1658d49db213882b55dcaab006138118fc7c64c44cd9f3`、网关 `sha256:6fc210ffdcec98aa0a613787b79450598a9dac927ca9c161efee7d1299bcd925`、前端首次 `sha256:ab165a478bcbf08f3fe4e5ef0bd8f5cb4057cb7e3eb3c1fdce2f5605c75b223d`。`deploy.py up` 按用户→网关→前端 `up -d --no-deps --no-build --pull never`，三服务配置检查 `diffs={}`、`unexpected={}`，健康检查用户 18081/网关 18080 `/actuator/health` UP、前端 15173 `/login` 200 HTML（`runtime/batch-d/build.log`、`deploy.log`）。
- **运行核对**（`runtime/batch-d/verify_runtime.py`，`verify_runtime.log`）：用户库 V18 已应用、通知仍 V11、行情仍 V33；2 账号/5 自选/1 position_book/2 持仓保留，V18 三表 0 行；四 GET 组合路由未认证 401 `AUTH_REQUIRED`，POST `/portfolio-valuations` 未认证 403 `ACCESS_DENIED`（CSRF/来源保护先拒绝）；内部交易日历带服务令牌 200 `OK`；前端 `/login`、`/portfolio` 返回 HTML；其余四业务服务容器 ID 与旧镜像未变。输出 `VERIFY OK: V18 applied, data preserved, targets updated, other services unchanged`。
- **验收中修复并重新部署**：375px 浏览器验收首次发现组合页存在 **10px 页面级横向溢出**，来源为 `PositionCsvImport.vue` 的文件输入（默认宽度 350px）超出 375 视口；为 `.choose input[type="file"]` 增加 `width:100%;max-width:100%;min-width:0` 后，组件测试、类型检查、前端全量 619 项测试与生产构建均通过。备份旧 `dist` 至 `runtime/batch-d/backup/frontend-dist-before-narrow-fix`，重建并仅更新前端容器，最终前端镜像仍为标签 `batch-d-20261216`、ID **`sha256:2b35a259686d17b0611a069b55e1f3e104701e7de8d9ab239718d7214ea9f1bb`**（`build-frontend-fix.log`、`deploy-frontend-fix.log`、`verify_runtime_final.log`），重新探测并重跑完整浏览器验收通过。
- **回滚步骤（未演练）**：保留各服务 `runtime/batch-d/<service>/previous.txt`（前端初始为 `previous-initial.txt`）、`previous.txt`、`override.yaml` 与备份。建议顺序：前端→网关→用户。前端/网关可直接用 `batch-c-20261216` 旧镜像覆盖回滚；用户服务旧镜像会因 V18 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库（会丢失部署后写入；清理后新表为空，回滚成本低）再切回旧镜像。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V18 表/迁移记录。完整回滚演练尚未执行。

## 五、真实浏览器验收

脚本 `runtime/batch-d/acceptance/ui_acceptance.cjs`（Playwright + Edge headless，日志 `runtime/batch-d/acceptance/ui-acceptance.log`，报告 `ui-report.json`）；临时账号由 `runtime/batch-d/acceptance/accounts.py create` 创建（账号1附带启用前手工持仓 `SH600030` 100 股、成本 `10.000000`），密码仅经环境变量传入、不落盘，验收后已清理。**16 项检查全部通过**，耗时约 12.5 秒：

- **启用前与账本启用**：`/portfolio` 显示手工持仓 100 股 @10.000000，编辑/移除/CSV 导入可用，账本面板为“尚未启用组合账本”说明且无启用后状态。启用日期填未来 `2026-12-17` 被拒并显示错误；改为 `2026-09-01` 启用成功：期初快照 `SH600030 · 100 股 · 期初成本 10.000000`，推导持仓 `SH600030 100 10.000000`，现金 `0.00`，版本 `0`，流水 `0 / 1000`；出现锁定提示“当前持仓由组合账本推导，手工持仓已作为期初锁定；编辑、移除与 CSV 导入已禁用，请通过下方组合账本流水调整。”，编辑/移除/CSV 文件输入均为禁用，CSV 区显示“组合账本已启用，手工持仓已作为期初锁定，不再通过 CSV 导入修改。”，估值分析面板进入已启用状态。
- **表单校验**：客户端拦截错误股票代码（`BAD`）、更正流水未填数量或金额、更正数量未填股票代码、成交价为 0；服务端对卖出 200 股（持仓 100 股）返回 422 并显示“可卖数量不足”，刷新页面后无脏数据/重复流水。
- **七类流水逐笔入账**：按顺序记录 `DEPOSIT` 50000.00（12-08）、`BUY` SZ000002 1000@2.99 费用 5.00（12-08）、`SELL` SH600030 20@10.50 费用 3.00（12-09）、`DIVIDEND` SH600030 200.00（12-10）、`FEE` 15.00（12-10）、`WITHDRAW` 500.00（12-11）、`CORRECTION` SZ000002 数量 +10（12-14，备注必填）。现金影响依次 `50000.00 / -2995.00 / 207.00 / 200.00 / -15.00 / -500.00 / 0.00`，现金 `46897.00`、版本 `7`、流水 `7 / 1000`；推导持仓 `SH600030 80 @10.000000`、`SZ000002 1010 @2.995000`；逐股票数量核对 `SH600030 期初100/买入0/卖出20/更正—/期末80`、`SZ000002 期初0/买入1000/卖出0/更正+10/期末1010`；当前持仓区同步显示账本推导持仓且编辑仍锁定。
- **估值与“数据不足”状态**：先只保存 `2026-12-07` 估值（完整：现金 0.00、市值 2536.00、权益 2536.00），资产曲线显示“至少需要两个完整估值日才能计算区间收益与回撤”，相关性显示“仅一只持仓，无需计算相关性”，收益归因显示“至少需要两个完整估值日才能计算收益归因”，基准显示“共同日期不足两个，不比较（组合曲线与风险仍正常展示，不显示不可比指标）”，均不输出确定数字。
- **5 个交易日完整估值与分析**：依次保存 `2026-12-09`、`12-11`、`12-14`、`12-15` 后估值记录 5 行均“完整”（12-07 权益 2536.00；12-09 现金 47212.00/市值 5084.00/权益 52296.00；12-11 46897.00/5054.00/51951.00；12-14 46897.00/5135.90/52032.90；12-15 46897.00/5036.70/51933.70）。曲线首点 `100.0000`、区间 `2026-12-07` 至 `2026-12-15`、TWR `-9.2256%`、最大回撤 `9.4637%`、外部净流入 `49500.00`（入金 50000 − 出金 500）。风险基准日 2026-12-15：波动 `2.36%`（最近 21 个共同交易日/20 个日收益率）、最大回撤 `9.4637%`、平均相关系数 `0.2645`（SH600030/SZ000002 1 对）、集中度 `SZ000002 占比 59.9579%`（阈值 50.00%，触发提示）、行业风险“行业分类数据源暂缓（16），未计算行业风险”，并展示样本较短/仅作参考/不构成确定结论说明。归因逐项：行情 `-15.00`、持仓变动 `-294.20`、分红 `200.00`、费用 `-23.00`、更正 `29.90`、外部净流入 `49500.00`、扣除外部现金流后收益 `-102.30`、实际权益变动 `49397.70`、对账结果“已对账（差异 0 分）”。基准沪深 300 价格指数（不含分红）：共同日期 5，组合 `-9.2256%`、指数 `-0.0697%`、超额 `-9.1559%`，逐日指数收盘 `3994.1096 / 3995.8478 / 3989.7512 / 3998.2548 / 3991.326`。
- **复用与日期校验**：对 `2026-12-15` 再次保存显示“估值复用已保存结果（同日相同内容）：完整，已计入资产曲线”；填非交易日 `2026-12-13` 保存返回“所选日期不是沪深交易日；已保留所选日期，可稍后重试。”，日期输入保持 `2026-12-13` 且估值记录仍 5 行。
- **过期（STALE）与恢复**：补录 2026-12-08 的 `FEE` 25.00（第 8 笔）后，归因显示“存在早于最新账本流水的完整估值，请重新计算对应日期估值后再对账”，曲线提示 `2026-12-09/12-11/12-14/12-15 估值已过期，需要重新计算；依次重算这 4 个日期后归因恢复“已对账（差异 0 分）”，费用变为 `-48.00`，现金 `46872.00`，曲线恢复 5 点且外部净流入仍 `49500.00`。
- **缺价不完整估值**：买入无行情代码 `SH999999` 1 股 @1.00（2026-12-15，第 9 笔）后重算 2026-12-15，显示“已保存：不完整（缺价不填零，不计入资产曲线）”：现金 `46871.00`、持仓市值 `—`、权益 `—`、缺失原因 `SH999999：估值日无日线`；曲线提示“不完整估值日（缺价不填零，未计入曲线）：2026-12-15”并保留 4 个曲线点；风险基准日回退到 2026-12-14 并列出“存在 1 个不完整估值日（缺价不填零，不计入曲线）”；归因仍为“已对账（差异 0 分）”。
- **键盘**：选择出金、填 2026-12-16 金额 1.00 后，从金额输入 Tab 焦点依次移到备注、提交按钮，回车提交成功（第 10 笔出金），现金 `46870.00`、流水 `10 / 1000`；刷新页面后现金 46870.00、5 条估值记录与对账结果保持一致。
- **深色模式**：勾选“深色模式”后 `html.dark` 生效，`body` 背景 `rgb(16, 23, 32)`，组合账本与估值分析面板深色样式正常并截图。
- **375px 模拟视口**：修复 CSV 文件输入溢出后，组合账本、估值记录、曲线、风险、归因与基准页面级横向溢出为 0；窄屏表格在自身横向滚动容器内展示；截图留存；非真实手机。
- **账号隔离与持久化**：第二账号登录 `/portfolio` 无手工持仓、账本为未启用（仅显示启用说明）、估值分析为未启用提示；接口核对 `portfolio-ledger.active=false`、流水 0 条、估值 0 条、`analytics.active=false`；新浏览器上下文重新登录第一账号后现金 46870.00、流水 10 条、估值 5 条、归因“已对账（差异 0 分）”完整保留。
- **截图（11 张，已查看关键截图确认内容、布局与脱敏，无账号密码）**：`desktop-portfolio-before-ledger.png`、`desktop-ledger-transactions.png`、`desktop-valuations-short.png`、`desktop-analytics-full.png`、`desktop-attribution-stale.png`、`desktop-valuation-incomplete.png`、`dark-ledger-panel.png`、`dark-analytics-panel.png`、`mobile-375-ledger.png`、`mobile-375-analytics.png`、`account2-isolation.png`，位于 `runtime/batch-d/acceptance/screenshots/`。
- **未覆盖/边界**：真实手机、完整回滚演练、论文正文/答辩材料同步、自然每小时定时估值补齐（逻辑由 `PortfolioValuationJobTest` 与隔离 MySQL 测试覆盖，生产账本为空且临时账号已清理）；行业风险依赖 16 暂缓；仅入金价格不变 TWR=0 由隔离 MySQL 测试覆盖而非本轮浏览器重复；所有分析仅作个人记录与复盘，不构成投资建议、不保证收益。

## 六、清理与边界

- 临时验收账号及关联数据已执行 `python runtime/batch-d/acceptance/accounts.py cleanup`：`accounts=2 tempLeftovers=0 portfolioRows=0`（`acceptance/cleanup.log`）；随后 `verify_runtime_final.log` 再次确认用户库 V18、通知 V11、行情 V33、2 账号/5 自选/1 position_book/2 持仓保留，`portfolio_ledger/portfolio_tx/portfolio_valuation` 等新表 0 行；三目标服务运行 `batch-d-20261216`，其余四业务服务镜像与容器 ID 未变。
- 已删除含临时密码的 `acceptance/accounts.json`（及诊断用 overflow 探针脚本/结果）；删除隔离测试容器 `aistock-sdd002-auth-test-mysql` 与 `runtime/auth-test-db-secret.txt`。未执行 `git commit`。
- 正式系统仍不连接券商、不自动交易、不调用模型生成交易建议；所有写操作仅影响本人用户库；估值依赖行情服务 RAW 收盘价与交易日历，基准依赖沪深 300 指数行情；缺价不填零、样本不足不输出确定结论。

## 七、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-batch-d.md`；计划：`docs/股票系统40项功能盘点与迭代计划.md`。
- 测试：`runtime/batch-d-ledger-test.log`、`batch-d-analytics-test.log`、`batch-d-controller-test.log`、`batch-d-user-full.log`、`batch-d-gateway-test.log`、`batch-d-gateway-full.log`、`batch-d-frontend-full.log`、`batch-d-frontend-typecheck.log`、`batch-d-frontend-build.log`、`frontend-d-fix-targeted.log`、`frontend-d-fix-typecheck.log`、`frontend-d-fix-full.log`、`frontend-d-fix-build.log`。
- 部署与核对：`runtime/batch-d/backup.py`、`build.py`、`deploy.py`、`verify_runtime.py`、`backup.log`、`build.log`、`deploy.log`、`verify_runtime.log`、`build-frontend-fix.log`、`deploy-frontend-fix.log`、`verify_runtime_final.log`、`backup/before-state.json`、`backup/before_stock_user.sql`、`after-state.json`、各服务 `previous.txt`/`previous-initial.txt`/`override.yaml`/`Dockerfile`、`runtime/batch-d/backup/frontend-dist-before-narrow-fix`。
- 浏览器验收：`runtime/batch-d/acceptance/ui_acceptance.cjs`、`accounts.py`、`ui-report.json`、`ui-acceptance.log`、`cleanup.log`、`screenshots/`。

## 八、2026-12-17 H 补充批次：22 行业风险依赖 16 补齐

- **数据链路**：行情服务新增内部只读 `GET /internal/v1/market/industry?ids=…`（现有服务令牌校验，不经网关、不写库）；用户服务新增 `IndustryClient`，组合分析按最新完整且与账本一致的估值持仓市值，读取当前行业分类快照并计算行业分组、占比、未分类数量/市值与覆盖率。当前快照：BaoStock 证监会行业分类，快照日期 2026-12-14，5221/5230 覆盖（99.83%）、9 只未分类（含演示/港股/ETF/指数与 3 只股票）；只作用于当前快照，不重算历史成分。原 `industryRisk` 固定 UNAVAILABLE 改为 `AVAILABLE/UNAVAILABLE` 可降级结构，`state/reason` 仍兼容旧读取方；无完整估值、无持仓、分类服务不可用、未配置快照或全部未匹配时仍保留原分析并说明原因。
- **字段**：`risk.industryRisk={state,reason,standard,snapshotDate,groups:[{industry,count,marketValueFen,weightPercent}],unclassifiedCount,unclassifiedValueFen,coveragePercent}`；旧 `ValuationRisk.vue` 仍保留固定 `UNAVAILABLE` 兼容形状，仅更新引导文案，不计算行业风险；组合分析页 `PortfolioAnalyticsPanel` 展示分类标准、快照日期、已分类/未分类、覆盖率、行业表与样本不足说明，375px 下表格位于横向滚动容器。
- **浏览器验收**（`runtime/item22/run_item22.py`、`ui_item22.cjs`、`run-report.json`，截图 `screenshots/item22-industry-risk.png`、`item22-industry-risk-375.png`）：临时账号启用组合账本（手工持仓 SH600030 中信证券、SH600276 恒瑞医药）→ 保存 2026-12-16 完整估值 → `/portfolio` 风险分析行业段显示：分类标准“证监会行业分类”、快照日期 2026-12-14、已分类 2 只、未分类 0 只、覆盖率 100.0000%；行业分组为 C27医药制造业 4810.00 元/65.6207% 与 J67资本市场服务 2520.00 元/34.3793%；375px 横向溢出 0px。临时账号及组合账本/估值/持仓清理后 `accounts=2 tempLeftovers=0 portfolioRows=0`。
- **测试**：`PortfolioAnalyticsIndustryRiskTest` 9 项、`BatchDControllersTest` 4 项、`PortfolioValuationAnalyticsMysqlTest` 5 项（隔离 MySQL）、行情 `IndustryControllerTest` 5 项 + `IndustryMappingTest` 3 项 + `IndustryReviewTest` 1 项 + `MarketScreenTest` 3 项通过；用户全量非 MySQL 182 项、行情全量 231 项（1 跳过）、前端全量 175 文件 833 项通过；`vue-tsc` 与构建通过。详见 H 批验收记录。
- **口径边界**：行业风险显示的是“当前分类快照 + 最新完整估值持仓”的组合，不保证分类生效日期与估值日一致，不做日期新鲜度拦截；如最新完整估值日较早，页面仍显式展示快照日期；历史行业成分未接入，不将当前快照回填历史；行业风险仅作个人复盘参考，不构成投资建议。D 批原 20/21/23/24 与波动/相关性/集中度口径不变；`notes` 仅追加一条行业口径说明。
