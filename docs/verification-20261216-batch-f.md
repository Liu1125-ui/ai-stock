# 2026-12-16 F 批策略配置、历史回测、回测分析、多策略对比、模型对照与模型适用范围验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》F 批完成了 **25 策略配置、26 历史回测、27 回测分析、28 多策略对比、29 模型对照、32 模型适用范围** 的规格、源码、用户库 V20 迁移、网关精确路由、前后端测试、本机 Docker 更新部署与真实浏览器验收，本轮 6 项均可勾选。回测只读取已归档日线行情并按固定成交规则计算，结果仅作历史统计，不构成投资建议、不代表未来表现；模型对照与适用范围只读聚合预测库，不排名、不判断优劣、不调用模型、不计费。论文正文未改动，已实现范围同步列入待办。

## 一、范围与口径

- **25 策略配置（用户库 V20 `backtest_strategy`）**：策略不可变、无修改与删除接口，主键 `(user_id,strategy_id)`，按账号隔离。类型仅 `BUY_HOLD` 买入持有与 `DUAL_MA` 双均线；字段为名称（1–40 字符）、标的（`(SH|SZ)[0-9]{6}`）、区间（`2010-01-01 ≤ start ≤ end ≤ 上海今日` 且不超过 3 年）、初始资金（100,000–10,000,000,000 分）、五项费率（佣金/最低佣金/印花税/过户费/滑点，整数 ppm 或分）与双均线窗口（短 2–120、长 3–250 且短<长；买入持有必须为空）。`GET/POST /api/v1/users/me/backtest-strategies`，POST 严格 JSON（≤4KiB、字段白名单精确相等、禁 query），非法 422 `BACKTEST_STRATEGY_INVALID`，同编号同配置幂等返回、不同配置 409 `REQUEST_CONFLICT`，每账号上限 30 条 422 `BACKTEST_STRATEGY_LIMIT`。
- **26 历史回测（`backtest_run`）**：`POST /api/v1/users/me/backtests`（`{runId,strategyId}`），非本人策略 404 `BACKTEST_STRATEGY_NOT_FOUND`，同 runId 同请求哈希幂等返回原结果、不同哈希 409 `REQUEST_CONFLICT`。成交规则 `next-open-lot100-t1-v1`：仅区间内正常交易日产生信号与成交，收盘信号下一正常交易日开盘成交，买入价为开盘×(1+滑点)、卖出为开盘×(1−滑点) 并按分 HALF_UP，买入 100 股整数倍且不超过可用现金，卖出全部持仓并受 T+1 限制；佣金=max(成交额×佣金 ppm, 最低佣金)，卖出另计印花税，买卖均计过户费，金额全程整数分、费率整数 ppm，不做浮点金额运算。行情读取区间为 `[max(1990-01-01, start−600 天), end]`，只经行情内部 `raw-daily` 读取，不跨库写入；行情服务不可用或缺少服务令牌 503 `MARKET_SERVICE_UNAVAILABLE`、无数据或窗口不足 422 `BACKTEST_DATA_INSUFFICIENT`，两种失败均不落库。忽略分红送转、不复权。
- **27 回测分析**：`GET /api/v1/users/me/backtests` 返回最近 100 条倒序摘要，`GET /backtests/{runId}` 返回完整结果（指标、交易明细、逐日净值与回撤、信号记录、逐笔复算、提示、行情版本与数据指纹），非本人 404 `BACKTEST_RUN_NOT_FOUND`。无平仓时 `winRatePercent` 为空，界面显示「暂无数据」而非 0；逐笔复算独立重放金额、费用、现金、持仓与整手约束并给出通过/未通过。
- **28 多策略对比**：`POST /api/v1/users/me/backtests/compare`（`{runIds}`，2–4 条互不重复，否则 422 `BACKTEST_COMPARE_INVALID`；缺失或非本人 404）。对比口径字段为区间、标的、初始资金、五项费率与成交规则版本；口径一致按期末权益降序排名（并列按 runId 文本升序），口径不一致时 `ranking` 为空、所有 `rank` 为空、列出差异项并提示「口径不一致，不进行排名」。规则版本 `backtest-compare-v1`。
- **29 模型对照（预测服务只读）**：`GET /api/v1/model-evaluation/comparison` 返回 `{ruleVersion:"model-comparison-v1", notice, items, excluded}`。仅纳入登记了同切分独立留出验证的已发布模型：优先 `rolling`（滚动留出期）、其次 `expansion`（扩展股票回测）、再次 `pool` 逐股（股票池逐股回测），每条保留模型与价格不变基线误差、样本数、标的、区间与登记时间；旧版回顾性 `validationMae`、港股离线模型与无有效字段的模型进入 `excluded` 并附中文原因。不输出方向命中率、收益率或排名。
- **32 模型适用范围（预测服务只读）**：`GET /api/v1/model-evaluation/applicability` 返回 `{ruleVersion:"model-applicability-v1", notice, marketStateRule, minSamples:10, groups, verifiedRecords, classifiedRecords, unclassifiedRecords, unclassifiedReasons}`。数据源为最近 500 条成功预测的当前核验版本；市场状态仅用预测原点之前的正常日线（至少 21 根），按近 20 日涨跌幅划分强势（≥+2%）、弱势（≤−2%）、震荡，其余计入未分类并给出原因；按模型+市场状态分组统计样本数、验证点数与平均归一化误差，样本少于 10 条只列统计并标注「样本不足」，不作优劣判断。
- **网关**：精确放行 GET `/api/v1/users/me/backtest-strategies`、`/api/v1/users/me/backtests`、`/api/v1/users/me/backtests/{uuid}`、`/api/v1/model-evaluation/comparison`、`/api/v1/model-evaluation/applicability`，POST `/api/v1/users/me/backtest-strategies`、`/api/v1/users/me/backtests`、`/api/v1/users/me/backtests/compare`；模型研究接口带 query 直接 400 `VALIDATION_FAILED`，未知后缀与方法变体 404 `RESOURCE_NOT_FOUND`，其余路由与鉴权不变。

## 二、代码与数据变更

- **规格**：`docs/superpowers/specs/2026-12-16-batch-f.md`。
- **用户服务（V19→V20，迁移最高 V20）**：新增 `db/migration/V20__backtest_strategies.sql`（`backtest_strategy`、`backtest_run` 两表，检查约束、复合外键与索引）；新增 `com.aistock.user.backtest` 包（记录、纯函数回测引擎、服务、控制器与严格 JSON 校验）；无新增必填环境变量（复用既有 `SERVICE_TOKEN` 与行情服务发现）。
- **预测服务（无新增迁移）**：新增 `com.aistock.prediction.modelevaluation` 包（记录、模型对照与适用范围纯函数、服务、控制器）；`PredictionSecurityConfiguration` 放行两个只读路径并要求登录。
- **网关**：`ProxyHeaderPolicy` 增加 F 批精确路由；`ModelApiProxyController` 代理模型研究路径并拒绝 query；`UserApiProxyController` 对回测路径拒绝额外查询参数。
- **前端**：新增 `api/backtest.ts`、`api/modelEvaluation.ts`、`pages/backtest/backtestForm.ts`（金额与费率整数换算、校验、胜率「暂无数据」）、`pages/backtest/equityChart.ts`、`pages/backtest/EquityChart.vue`、`pages/backtest/BacktestPage.vue`、`pages/training/modelEvaluationView.ts`（比率→百分比固定 4 位，BigInt 运算）、`pages/training/ModelResearchPanel.vue`；`App.vue` 顶栏新增「策略回测」入口，路由新增 `/backtest`（需登录），训练工作台挂载模型研究面板。
- **部署配置**：无新增必填环境变量，无新增可选开关。

## 三、迁移与测试

- **隔离 MySQL（独立一次性容器 `aistock-sdd002-auth-test-mysql`，`127.0.0.1:13316/stock_user_test` 与 `stock_prediction_test`，验收后已删除容器与 secret 文件）**：
  - `BacktestMigrationMysqlTest`（1）：空库初始化、V19→V20 升级保留既有账号/持仓/自选/账本/偏好/学习数据、新表约束（非法枚举、窗口、资金、费率、JSON 均被拒绝）、重复启动 0 迁移。
  - `BacktestMysqlTest`（5）：策略校验与不落库、幂等/409/上限 30/账号隔离；回测持久化与幂等、行情失败 503 与数据不足 422 不落库；列表倒序与上限 100；对比 2–4 条、口径一致排名、并列按 runId 文本升序、口径不一致列差异且不排名。
  - `BatchFControllersTest`（3）：严格 JSON/重复字段/尾随内容/query/413/业务错误映射，以及非法与大写 runId 400。
  - `ModelEvaluationMysqlTest`（2）：预测库真实表结构下的模型对照（rolling/expansion/pool/旧版/港股/无字段）与适用范围（市场状态分类、样本不足、未分类原因）。
  - 含隔离 MySQL 的三模块全量：**stock-common 67、stock-gateway 119、stock-user-service 266、stock-prediction-service 381（2 项历史跳过）全部 0 失败**（`runtime/batch-f-backend-full-tests.log`、`runtime/batch-f-user-tests.log`，`BUILD SUCCESS`）。
- **后端定向与纯函数**：`BacktestEngineTest`（均线交叉相乘、无未来数据、T+1、整手、费用与滑点、无平仓胜率为空、复算）、`ModelComparisonSupportTest`、`ModelApplicabilitySupportTest`、`ModelEvaluationControllerTest`、`BatchFProxyTest` 全部通过（`runtime/batch-f-unit-tests.log`）；`package -DskipTests` 通过（`runtime/batch-f-package.log`）。
- **前端**：新增 `api/backtest.test.ts`、`api/modelEvaluation.test.ts`、`pages/backtest/backtestForm.test.ts`、`pages/backtest/equityChart.test.ts`、`pages/backtest/BacktestPage.test.ts`、`pages/training/modelEvaluationView.test.ts`、`pages/training/ModelResearchPanel.test.ts`；更新 `App.test.ts`（导航顺序）、`TrainingPage.test.ts`（隔离模型研究请求）。全量 **156 文件 701 项全部通过**（`runtime/batch-f-frontend-tests.log`）；`npm run typecheck` 与 `npm run build` 通过（`runtime/batch-f-frontend-typecheck.log`、`runtime/batch-f-frontend-build.log`）。
- **验收中修正**：① 并列排名测试原按 `UUID.compareTo` 期望，与实现的 runId 文本序在高位为负的随机 UUID 上顺序相反，改为统一文本序并在实现处补注释；② 4 个历史迁移测试的「升到最新」条数随 V20 同步并补 V20 断言；③ V20 双均线约束补 `IS NOT NULL`，避免 NULL 绕过窗口校验；④ 表单移除原生 `required`，改由统一校验给出 `role="alert"` 与 `aria-invalid`/`aria-describedby`；⑤ 用户服务对 runId 由大小写不敏感改为只接受规范小写 UUID（大写变体 400），并补控制器测试。

## 四、部署、备份与运行核对

- **部署前状态**（`runtime/batch-f/backup/before-state.json`）：用户库 V19（2 账号、5 自选、1 `position_book`、2 持仓，`backtest_strategy`/`backtest_run` 尚不存在）；预测库 V25（13 个模型版本、7 个已发布、21 条预测请求、11 个核验头、80 个核验版本）；通知库 V11、行情库 V33；旧镜像：用户/网关/前端 `batch-e-20261216`、预测 `batch-a-20261216`、行情/通知 `batch-c-20261216`、调度 `sdd001`。
- **备份**：`before_stock_user.sql`（72,885 字节，SHA-256 `fa9aa68b6720676ed5f6649c06652a97fd4aaf4668f3db397fe60a0d757e9a23`）、`before_stock_prediction.sql`（2,067,637 字节，SHA-256 `292efd1d2a44963c99b46c1d2c6da88ccff00b8996886b2f543f7f0360bb94df`），`BACKUP_OK 10.1 s`；旧镜像、容器 ID 与配置身份记录在 `before-state.json`。
- **构建与部署**：`build.py` 以旧镜像为基构建 `batch-f-20261216`（`runtime/batch-f/build.log`）。部署前比对运行中 jar 与新 jar 的类清单：预测服务仅新增 `modelevaluation` 包与一处安全配置，用户服务仅新增 `backtest` 包与 V20 迁移，网关仅 3 个控制器/策略类变化，未带入范围外改动。`deploy.py` 配置检查四服务 `image_ok=True diffs={} unexpected={}`、`CONFIG CHECK OK`，按用户→预测→网关→前端 `up -d --no-deps --no-build --pull never` 后健康就绪（`deploy.log` `DEPLOY OK`）。最终运行镜像：用户 `sha256:8ee0aab9e1eb`、预测 `sha256:718ded0c7afe`、网关 `sha256:2744231a8639`、前端 `sha256:401eb0874c8d`（用户与前端在验收修正后重建一次）。
- **运行核对**（`runtime/batch-f/verify_runtime.py`，`verify_runtime.log` 与 `after-state.json`）：用户库 V20 已应用（`backtest_strategy` 8 个 CHECK、`backtest_run` 1 个 CHECK 与 1 个外键）、预测仍 V25、通知仍 V11、行情仍 V33；用户库与预测库各表行数与部署前完全一致，新表 0 行；用户/预测/网关健康 200 UP；行情内部日历带服务令牌 200 `OK`；前端 `/login`、`/backtest`、`/training` 返回 200 HTML；网关未认证 GET 五个新读接口返回 401 `AUTH_REQUIRED`，未认证 POST 三个写接口返回 403 `ACCESS_DENIED`；未知后缀与方法变体 404、模型研究带 query 400；行情/通知/调度容器镜像与容器 ID 与部署前相同。输出 `VERIFY OK: V20 applied, user and prediction data preserved, targets updated, other services unchanged`。
- **回滚步骤（未演练）**：保留 `runtime/batch-f/<service>/previous.txt`、`override.yaml` 与两份备份 SQL。建议顺序：前端→网关→预测→用户。前端/网关/预测可直接切回旧镜像（预测库无新迁移）；用户服务旧镜像会因 V20 迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库（会丢失部署后写入；新表当前为空，回滚成本低）再回滚。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V20 表/迁移记录。完整回滚演练尚未执行。

## 五、真实浏览器验收

脚本 `runtime/batch-f/acceptance/ui_acceptance.cjs`（Playwright + Edge headless，日志 `runtime/batch-f/acceptance/ui-acceptance.log`，报告 `ui-report.json`）；临时账号由 `runtime/batch-f/acceptance/accounts.py create` 创建（两个普通账号），密码仅经环境变量传入、不落盘，验收后已清理。回测使用生产行情 `SH600030` 2026-06-01 至 2026-11-30（124 根正常日线）。**15 项检查全部通过**：

- **顶栏入口与登录访问**：登录后顶栏出现「策略回测」，`/backtest` 可打开。
- **空表单拦截**：未填写直接保存，出现 `role="alert"` 字段级提示（策略名称、标的、日期、资金、费率等），不发起请求。
- **保存三条策略**：买入持有、双均线（5/20）、不同初始资金的买入持有，列表各 1 条。
- **买入持有回测**：结果区含净值与回撤曲线（SVG `role="img"`）、逐日表、交易明细、信号记录、逐笔复算「通过（核对 N 笔）」；无平仓胜率显示「暂无数据」；观察值总收益率 `0.9623%`、最大回撤 `17.3729%`。
- **双均线回测**：结果切换到该策略并含信号记录；观察值交易 8 笔、胜率 `25.0000%`。
- **口径一致对比**：买入持有与双均线对比提示「口径一致」并按期末权益给出名次。
- **口径不一致对比**：买入持有与不同初始资金对比提示「口径不一致」，列出「初始资金（分）」差异项，名次列显示「不排名」。
- **刷新持久化与重新查看**：刷新后历史回测仍为 3 条，点击「查看分析」可重新加载详情。
- **键盘可达**：表单控件聚焦有可见轮廓（`outline: solid`），回车提交触发统一校验。
- **登录态格式拒绝**：非法 runId 404（网关白名单）、大写 runId 400（用户服务）、模型研究带 query 400、未知后缀 404。
- **模型研究面板**：`/training` 展示「模型对照」（生产数据 9 行，含 `transformer-s3-expansion-sh600519`、`transformer-s3-pool` 三只标的的模型与基线 MAE、样本数 78/79、区间）与「未列入对照的模型与原因」（旧版回顾性评价、港股离线模型等 5 行），以及「模型适用范围」（6 行分组、市场状态规则说明、样本不足提示与未分类原因）。
- **深色模式**：勾选「深色模式」后 `html.dark` 生效，背景由 `rgb(244, 247, 251)` 变为 `rgb(16, 23, 32)`，回测页文字与表格正常。
- **账号隔离**：第二账号 `/backtest` 显示「暂无策略」「暂无回测记录」；跨账号访问他人 runId 返回 404 `BACKTEST_RUN_NOT_FOUND`。
- **375px 模拟视口**：`scrollWidth - innerWidth <= 1` 无横向溢出，表格区域可横向滚动（非真实手机）。
- **跨上下文持久化**：新浏览器上下文重新登录后 3 条策略与 3 条回测仍在。
- **截图（9 张，脱敏，位于 `runtime/batch-f/acceptance/screenshots/`）**：`backtest-result-buyhold.png`、`backtest-result-dualma.png`、`backtest-compare-aligned.png`、`backtest-compare-mismatched.png`、`training-model-research.png`、`training-model-comparison-table.png`、`training-model-applicability-table.png`、`backtest-dark.png`、`backtest-375.png`；截图仅含回测与训练页面，不含邮箱、密码等个人信息。
- **未覆盖/边界**：真实手机、完整回滚演练、论文正文/答辩材料同步（本轮未改论文）；回测忽略分红送转、不复权，且未支持港股与基金标的；对比首次请求可能因 CSRF 过期返回 403 后由前端自动重试成功（已记录在 `ui-report.json`）；模型对照仅纳入登记了同切分独立留出验证的模型，其余模型在完成同切分训练与独立验证后才会进入对照。

## 六、清理与边界

- 临时验收账号及关联数据已执行 `accounts.py cleanup`：`accounts=2 tempLeftovers=0 backtestStrategies=0 backtestRuns=0`（`acceptance/cleanup.log`）；隔离 MySQL 容器 `aistock-sdd002-auth-test-mysql` 与 `runtime/auth-test-db-secret.txt` 已删除，`docker ps` 确认用户/预测/网关/前端运行 `batch-f-20261216`，其余服务保持原镜像。未执行 `git commit`。
- 所有策略与回测记录仅写入本人用户库；模型研究接口只读预测库，不新增迁移、不调用模型、不计费；回测结果仅作历史统计，不构成投资建议。

## 七、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-batch-f.md`；计划：`docs/股票系统40项功能盘点与迭代计划.md`；状态：`docs/implementation-status.md`、`docs/pending-items.md`。
- 后端：`runtime/batch-f-backend-full-tests.log`、`runtime/batch-f-user-tests.log`、`runtime/batch-f-unit-tests.log`、`runtime/batch-f-mysql-tests.log`、`runtime/batch-f-package.log`。
- 前端：`runtime/batch-f-frontend-tests.log`、`runtime/batch-f-frontend-typecheck.log`、`runtime/batch-f-frontend-build.log`。
- 部署与运行：`runtime/batch-f/backup/before-state.json`、`runtime/batch-f/backup/before_stock_user.sql`、`runtime/batch-f/backup/before_stock_prediction.sql`、`runtime/batch-f/build.log`、`runtime/batch-f/deploy-check.log`、`runtime/batch-f/deploy.log`、`runtime/batch-f/verify_runtime.log`、`runtime/batch-f/after-state.json`。
- 浏览器验收：`runtime/batch-f/acceptance/ui-acceptance.log`、`runtime/batch-f/acceptance/ui-report.json`、`runtime/batch-f/acceptance/cleanup.log`、`runtime/batch-f/acceptance/screenshots/`。
