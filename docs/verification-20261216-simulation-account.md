# 2026-12-16 模拟账本 2.0 验收记录（阶段 0–5 收口）

## 结论

模拟账本 2.0 已按已确认决策完成阶段 0–5：账户化与初始资金、作废/归档/重置/CSV回导/备注、T+1/整手/零股/行情校验、参考价与费用辅助、胜率/盈亏比/平均持仓天数/权益曲线/最大回撤/沪深300基准，以及统一备份、构建、部署、真实API与浏览器验收、临时账号和测试库清理。本次为本机部署与验收，不代表正式公网/生产上线。

13项业务、两角色、五业务微服务、跨服务REF边界不变；模拟账本仍是13项业务之外的个人复盘辅助工具，不自动交易、不连接券商、不复制真实持仓、不提供模拟/真实对照，不提供归档恢复/删除。

## 一、范围与规则

- 初始资金：空账本可设置/修改；有流水后锁定，只能归档并重置；未设置时不校验现金、不计算总资产/收益率。
- 纠错：只作废最后一笔有效流水；作废行保留且不参与计算/统计/有效导出；归档并重置保存只读归档，不含删除/恢复。
- 严格规则：新买入100股整数倍；卖出任意正整数（含零股）且不超过可卖数量；T+1；新写入须有当日已发布RAW日线、未停牌且成交价在当日low/high内；行情不可用/缺失按fail closed拒绝；旧历史流水不追溯；不提供未校验手工价例外。
- 复盘：卖出事件胜率（持平计入分母、不计盈利）、盈亏比（盈利均值/亏损均值绝对值）、平均持仓天数（FIFO批次自然日加权）；权益曲线只用可用RAW收盘价估值、缺失日跳过不补前值；最大回撤基于实际权益点；基准优先沪深300（覆盖评价区间起止日），否则起始持仓同股票等权买入持有，仍不可得明示不可用。
- 容量：每账号300条；CSV最多300条/128KB；金额按分、字符串解析，不用浮点替代。

## 二、代码与数据变更

- 用户服务：V10 `simulation_account`、V11 备注/作废（`simulation_trade.note`、`simulation_trade_void`）、V12 `simulation_archive`、V13 `simulation_import_operation`；模拟账户/流水/作废/重置/归档/CSV预检与回导/备注；`SimulationMarketGate`、`SimulationMarketHistoryService`、`SimulationAnalyticsController`；新增 `RawDailyClient`、`IndexDailyClient`（独立 `contextId`）。
- 行情服务：只读内部 `GET /internal/v1/market/raw-daily`（阶段3）与 `GET /internal/v1/market/index-daily`（阶段4，CSI_300合并expanded+快照，SSE_COMPOSITE仅快照）；服务token经`CandidateRequestFilter`，精确query、不写库、不经网关、不接入证据门禁；无新增迁移。
- 用户服务新增 `GET /api/v1/users/me/simulation-market-history`（本人会话、无query、只读）；网关精确放行GET；内部行情端点不暴露公网。
- 前端：SimBook账户/总览/持仓/已清仓/交易统计/复盘分析/流水/导入/归档；参考价填入与费用辅助；T+1/整手前端预检；帮助页与新手引导；`simulationAnalytics.ts`、`simulationFee.ts`、`simulationReview.ts` 纯函数。入口JS gzip 174.21 kB（阶段0前357.40 kB），PortfolioPage chunk gzip 34.13 kB。

## 三、部署与数据保全

部署顺序：行情服务 → 用户服务 → 网关 → 前端；脚本与日志见 `runtime/sim2/`。

- 部署前备份（`runtime/sim2/backup/`）：
  - `before_stock_user.sql`：46,433 字节，SHA-256 `6cfeb317899ece7307d5e44789dec792324e8c780cb4154f863faed199c2c678`。
  - `before_stock_market.sql`：740,528,085 字节，SHA-256 `c0f8ee478452424ed293aec4b8f6fa5b0e81b9ce60b0ecbc44665284680b8d71`。
  - `before-state.json`：旧镜像、迁移、生产数据基线。部署前用户库V9（2个账号、模拟账户/归档/回导表不存在、模拟流水0行），行情库V33（快照16行、SH600030 RAW最新2026-12-15）。
- 旧镜像（回滚依据）：行情 `aistock/stock-market-service:digest1215`（id 6bc74e…）、用户 `aistock/stock-user-service:final1216`（647789…）、网关 `aistock/stock-gateway:final1216`（07fb67…）、前端 `aistock/frontend:final1216`（a95143…）。
- 新镜像：行情 `aistock/stock-market-service:sim2-20261216`（17253d…）、用户 `aistock/stock-user-service:sim2-20261216`（1a87b1…）、网关 `aistock/stock-gateway:sim2-20261216`（最终 f7fcb…；初次 2a7a45，失败降级验收后重新构建部署）、前端 `aistock/frontend:sim2-20261216`（57d45f…）。`runtime/sim2/<name>/previous.txt`、`override.yaml` 与实际容器标签核对一致；部署前配置检查 `env_diffs={}`。
- 用户库迁移由V9成功应用V10–V13（共13个成功迁移）；行情库保持V33、无结构变更；既有数据保留。
- 部署后基线（`runtime/sim2/after-state.json`）：生产用户账号2个、模拟账户/流水/归档/回导操作均为0行；快照16行；SH600030 RAW最新2026-12-15；10个本机容器运行。
- 真实联通：内部 `raw-daily`（SH600030，2026-12-01..12-15）返回200/AVAILABLE/11根；`index-daily`（CSI_300同区间）返回200/AVAILABLE/11点、source=`expanded_daily+index_snapshot`；未带服务token返回401；未登录访问复盘历史返回401；前端/login 200。
- 部署与真实降级验收中发现并修复的三处真实问题：
  1. 首次启动用户服务时，新增的 `RawDailyClient`/`IndexDailyClient` 与既有 `MarketIdentityClient` 共用 `stock-market-service` 飞客户端名但缺少 `contextId`，Spring 启动报 `FeignClientSpecification` 重复。为两个新客户端设置独立 `contextId` 后重新打包/部署；失败发生在上下文初始化阶段，用户库当时仍为V9、未应用迁移；修复后V10–V13成功应用。`SimulationMarketHistoryServiceTest` 等隔离测试不启动完整Spring上下文，故该问题由真实部署发现，已补正并重跑用户服务全量169项。
  2. 浏览器验收发现公开日线接口的开盘价为6位小数字符串（如`25.290000`），点击“填入下一交易日与开盘价”后直接填入会超过成交价两位小数限制。已将 `nextOpen` 的开盘价按分四舍五入并格式化为两位小数（`25.29`），补充单元测试，重建前端镜像并重跑浏览器验收；修复后参考价填入、费用辅助和前端预检全部通过。
  3. 失败降级验收发现：行情服务停止时，用户服务能返回503 `MARKET_SERVICE_UNAVAILABLE`（直接调用用户服务约0.02秒）；但网关用户服务读超时原为5秒，小于用户服务行情Feign链路（2秒连接+3秒读取），行情停止后的首个请求会在网关侧先超时并被改写为 `USER_SERVICE_UNAVAILABLE`（“账号服务暂不可用”），误导用户。修复：网关仅对上游503中的 `MARKET_SERVICE_UNAVAILABLE` 保留受控503安全文案（不透传上游原始文本），并把网关到用户服务的读超时调整为20秒；补充网关测试 `simulationMarketUnavailableKeepsControlled503InsteadOfMaskingAsAccountOutage`。重新构建部署网关后，降级验收通过。

## 四、真实 API 验收

使用临时本人账号（验收后已删除；密码/状态不写入文档）。日志：`runtime/sim2/acceptance/api_pre.log`、`api_post.log`。

- 初始资金：空账本设置 100,000.00 元（10,000,000分），revision 1；4笔流水后锁定。
- 拒绝用例：
  - 买入150股 → 422 `SIMULATION_RULE_VIOLATION`（100股整数倍）；未写入。
  - 12-01买入后同日卖出 → 422 `SIMULATION_RULE_VIOLATION`（T+1）；未写入。
  - 12-01买入价26.50（当日high 26.14）→ 422 `SIMULATION_MARKET_RULE_VIOLATION`（价格区间）；未写入。
- 有效流水（SH600030）：
  - 2026-12-01 买入100股@25.90，费用5.00元；
  - 2026-12-02 卖出100股@25.80，费用5.50元；
  - 2026-12-04 买入100股@25.20，费用5.00元；
  - 2026-12-10 卖出100股@25.70，费用5.50元。
  - 每笔返回200；卖出2请求重放不增加行（仍4行）；账户tradeCount=4、initialCashEditable=false。
- 复盘历史：`from=2026-12-01`、`to=2026-12-16`；SH600030=AVAILABLE，点数覆盖12-01/02/04/10/15；CSI_300=AVAILABLE，11个点、source=`expanded_daily+index_snapshot`；无warning。
- 作废/归档/重置：作废seq4后4行仍在、仅第4行voided；归档重置后archive tradeCount=4/effectiveTradeCount=3/初始资金10,000,000分，当前账本清空；归档列表/明细含作废行与备注“验收卖出2”。
- CSV：非整手150股预检`valid=false`且含“100 股整数倍”，确认导入422不落库；合法6列CSV（12-04买入100股@25.20）预检通过、导入回执IMPORTED、createdCount=1，重放同请求不重复写入。

### 失败降级真实验收（2026-12-16 下午补充）

脚本与日志：`runtime/sim2/acceptance/failure_modes.py`、`failure_modes.log`（临时账号验收后已清理）。使用同一临时账号：

- 2026-12-13（周日，无RAW日线）买入100股@25.30 → 422 `SIMULATION_MARKET_RULE_VIOLATION`（缺少已发布RAW日线），流水仍0行。
- 2026-12-14 买入100股@25.45（当日low 25.31/high 25.58）→ 200，流水1行。
- 停止行情容器后，2026-12-15 卖出100股@25.30 → 503 `MARKET_SERVICE_UNAVAILABLE`（“行情校验暂不可用…”）；复查流水仍1行，未落库；随后重启行情并等待健康。
- 恢复后同一笔卖出以新请求编号重试 → 200，流水2行且新行未作废。说明严格规则fail closed，行情不可用不会产生错误流水，恢复后可继续。
- 该验收同时验证了第三处修复（网关503保留与读超时20秒）；修复前首个请求在网关侧超时返回通用 `USER_SERVICE_UNAVAILABLE`，仍不落库，但文案会误报账号服务；修复后返回 `MARKET_SERVICE_UNAVAILABLE`。

## 五、真实浏览器验收

脚本：`runtime/sim2/acceptance/ui_acceptance.cjs`（Playwright + Edge，headless，桌面1360×1200）；日志 `ui_acceptance.log`；截图：

- [复盘分析总览](../runtime/sim2/acceptance/screenshots/simulation-analytics.png)：登录→/portfolio→下单引导默认展开→展开模拟账本→交易统计→加载复盘分析。
- [参考价/费用辅助/整手预检](../runtime/sim2/acceptance/screenshots/simulation-reference-fee-rule.png)：参考价填入、费用计算与前端整手拦截。

实测结果：

- 引导包含T+1、整手/零股、行情区间校验、费用辅助、胜率/回撤/基准口径与“不补前值、沪深300降级、真实持仓复制未提供”等说明。
- 交易统计：卖出事件2、胜率50.00%、盈亏比1.93、平均持仓天数3.5（自然日）。与手算一致：卖出实现盈亏分别约-20.50元和+39.50元；平均(1+6)/2=3.5天；盈亏比39.50/20.50≈1.93。
- 加载复盘分析：最大回撤0.02%、同期模拟收益0.02%、同期基准“沪深300”、基准收益-2.23%、相对基准+2.25%；权益评价区间2026-12-01至2026-12-15，11个可用估值日；权益曲线SVG显示。基准与界面数据来自真实CSI_300历史，未用模拟数据替代。
- 参考价：以2026-12-14为信号日，按钮显示下一交易日2026-12-15、开盘价25.29；点击后日期/价格正确填入、未自动提交。
- 费用辅助：100股@25.29买入，默认参数计算为佣金5.00元+过户费0.03元=5.03元，填入费用框；可继续修改。
- 前端整手预检：将股数改为150后提交，提示“100股整数倍”，流水仍为4行，账本和表单保留。

## 六、清理

- 临时账号清理：`runtime/sim2/acceptance/cleanup.py` 删除该账号在用户库的模拟账户、流水、归档、回导回执及用户相关行；复查 user_account/simulation_account/simulation_trade/simulation_archive/simulation_import_operation 均为0。
- 生产用户账号恢复为2个（原管理员+普通用户），模拟相关表0行；生产业务数据未被验收改写。
- 隔离测试MySQL容器 `aistock-sdd002-auth-test-mysql` 已停止并移除（`docker ps -a`无残留）；`runtime/auth-test-db-secret.txt`已删除；生产容器保持10个。
- 验收状态文件保留在`runtime/sim2/acceptance/state.json`（runtime已忽略，不纳入版本库），不写入文档。

## 七、回归测试

- 后端：`stock-user-service` **169项通过**、`stock-gateway` **108项通过**、`stock-common` 67项通过；包含模拟账本、行情客户端、历史服务、控制器、网关路径、503透传与既有账号/自选/业务回归。
- 行情服务全量：**412项运行、4项失败、3项跳过**。4项失败全部位于既有Tushare外部夹具测试类（`TushareBatchPublicationMysqlTest` 2、`TushareCloseLedgerMysqlTest` 1、`TushareClosePublisherMysqlTest` 1），失败原因为“Isolated MySQL password required”；与本次新增raw-daily/index-daily及前端无交集。排除这3个外部夹具类后行情回归：**407项通过、0失败、2项跳过**。完整日志：`%TEMP%/aistock-sim5-market-full.log`、`aistock-sim5-market-clean.log`。
- **Tushare外部夹具补跑（2026-12-16 下午）**：使用本机已有夹具和独立临时MySQL（127.0.0.1:13326，库`stock_market_tushare_probe`/`stock_market_tushare_close_verify`/`stock_market_tushare_six_replay`）逐项补跑，5项Tushare测试全部通过、0跳过：`TushareBatchPublicationMysqlTest#publishesRealBatchAndReadsItThroughTheMarketQueryService`（`formal-fixture-20261203.json`，5217根，153秒）；`#publishesRealHistoriesAndExportsMatchingPageResponses`（`historical_fixture_20261204_183715_869400.json`+`20261204-close-append-fixture.json`，5139只历史、5138只刷新，308秒）；`TushareCloseLedgerMysqlTest`（`20261204-close-normalize-fixture.json`，5219行暂存）；`TushareClosePublisherMysqlTest` 2项（含`AISTOCK_TUSHARE_SIX_REPLAY_FIXTURE`启用的六只金丝雀回放，6/6头版本推进、366根匹配）。日志见`runtime/sim2/aistock-tushare-*.log`与`tushare-probe-browser-evidence.json`。探针MySQL容器和临时密码文件在补跑后已移除。
  - 说明：两个批量发布测试方法都需要`AISTOCK_TUSHARE_PROBE_FIXTURE`，但分别要求`formal-fixture-20261203.json`（`rows` 5217）与`historical_fixture_20261204_183715_869400.json`（`histories` 5139），**单个环境变量无法在一次Maven调用中同时满足两个方法**；因此全量单次运行仍会保留该夹具选择限制，补跑以“非Tushare 407项 + Tushare 5项分别通过”为完整证据，不把非Tushare的2项既有跳过写成失败。
- 前端：**123文件、536项测试通过**；`vue-tsc --noEmit`通过；生产构建通过；入口JS gzip 174.21 kB。
- 本轮只重建行情、用户、网关、前端；通知/调度/算法未重建，预测服务在本轮04:30验收时为`final1216`、未重建或重跑。注：2026-12-16 13:15左右另有独立的预测迁移历史审计（`runtime/migration-audit1216`）将预测容器更新为`aistock/stock-prediction-service:migration1216`，该变更不属于本次模拟账本部署；当前运行容器状态以`docker ps`为准。

## 八、边界与回滚

- 行情覆盖边界：沪深300历史来自expanded_daily_version（2025-10-31起）与index_market_snapshot（2026-11-13起快照、含11-02起点位至12-15）；多数个股RAW约从2026-06-08起。更早/未覆盖日期会跳过估值、使基准降级或不可用；页面已标注，未补值、未伪造。
- 旧历史流水不追溯：阶段1/2允许的非整手/同日买卖仍可查看/作废/归档/导出；新追加与CSV回导严格校验；作废行不参与可卖数量和复盘统计。旧本机/旧CSV含无行情日期会被严格拒绝，这是确认的严格规则结果。
- 回滚：保留旧镜像与`runtime/final1216`旧override；回滚镜像时按前端→网关→用户→行情（即部署顺序的反向）操作，保留V10–V13新增表和业务数据，不执行`down -v`、不删除数据库卷、不手工删迁移。行情旧镜像不识别新内部端点不会影响既有路线；用户旧镜像如因Flyway未来迁移校验无法启动，应先使用`runtime/sim2/backup/before_stock_user.sql`恢复用户库再回滚（该备份为部署前V9状态），不要把“保留新表”当作回滚前提。旧行情备份仅作应急保全，本轮未修改行情库结构。**回滚演练未执行**；上线正式环境前应按实际运维窗口演练。
- 失败降级与超时：网关到用户服务读超时由5秒调整为20秒，用于覆盖用户服务“行情Feign 2秒连接+3秒读取”及Nacos实例失效识别窗口，使行情停止时返回受控503 `MARKET_SERVICE_UNAVAILABLE`；行情停止后的首个请求在Nacos识别窗口内可能等待数秒，但不会落库。Nacos客户端“failed to write cache”为既有环境日志，不影响本次验收结论。
- 测试库清理后，隔离数据库回归需重新启动独立测试MySQL并重新生成secret；本轮日志与备份保留。

## 九、证据索引

- 实施计划与结果：`docs/superpowers/plans/2026-12-16-simulation-account-optimization.md`、阶段1–5计划；规格：`docs/superpowers/specs/2026-12-16-simulation-account-phase1.md`、`phase3.md`、`phase4.md`。
- 部署：`runtime/sim2/build.py`、`deploy.py`、`backup.py`、`deploy.log`、`backup/before-state.json`、`after-state.json`、`verify_runtime.py`。
- 验收：`runtime/sim2/acceptance/api_pre.log`、`api_post.log`、`ui_acceptance.log`、`failure_modes.log`、`failure_modes.py`、`ui_acceptance.cjs`、`screenshots/`、`cleanup.py`、`state.json`。
- 回归日志：`%TEMP%/aistock-sim5-user-gateway-full.log`、`aistock-sim5-gateway-full-final.log`（网关最终108项）、`aistock-sim5-market-full.log`、`aistock-sim5-market-clean.log`、`aistock-sim5-frontend-full.log`、`aistock-sim5-typecheck-final.log`；网关修复专项日志`%TEMP%/aistock-sim5-gateway-market503.log`。
- Tushare补跑日志：`runtime/sim2/aistock-tushare-formal-batch.log`、`aistock-tushare-historical-batch.log`、`aistock-tushare-ledger.log`、`aistock-tushare-publisher.log`、`runtime/sim2/tushare-probe-browser-evidence.json`。
