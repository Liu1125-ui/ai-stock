# 2026-12-16 C 批 自选、发现与异动验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》C 批完成了 **11 多条件选股、12 选股方案、13 特征评分、14 市场排行、15 市场情绪、17 自选分组、18 个人笔记、19 异动监控（扩展技术预警）** 的规格、源码、迁移、测试、本机 Docker 更新部署与真实浏览器验收，本轮可勾选上述 8 项。**16 行业板块**因缺少可靠的行业分类数据源按计划暂缓，未勾选。论文正文未改动，已实现范围同步列入待办。

## 一、范围与口径

- **统一选股快照（11）**：行情服务按同一交易日快照与证券目录计算，返回 `tradeDate`、`scanned/participated/missing/missingReasons{noData,staleDate,suspended,invalid}`、`rulesSpec`、`scoreSpec` 与每条命中的 `score`。规则为 `ma`、`macd`、`high`、`volume`、`rise`、`rsi` 六项，数据不足不命中；历史窗口不含当日。`participated + missing = scanned`。本页 `StockScreen` 按本页最新交易日统一口径检查最多前 20 只，日期落后/停牌/无行情/异常/数据不足分别计入缺失，缺失不参与命中。
- **特征评分（13）**：版本 `feature-score-v1`，最近 21 个正常交易日行情，5 因子权重合计 100：收盘高于 MA20（25）、近 5 日涨幅为正（25）、当日量 ≥ 前 5 日均量（15）、RSI14 位于 50–75（20）、收盘高于前 20 日最高收盘（15）。数据不足返回 `null`，页面显示“数据不足，不评分”；版本、权重、因子说明与“不是上涨概率、不构成投资建议”同时在响应与页面展示。
- **选股方案与执行历史（12）**：账号级最多 30 个方案（名称 1–30 码点、无控制字符、同账号不重名），支持保存、载入、复制副本、内联确认删除（删除方案保留历史，`plan_id` 置空、保留 `plan_name` 快照）。每次扫描完成自动保存执行记录（每账号最近 100 次），客户端生成 `runId`，同号同内容幂等、同号不同内容 409；支持列表、明细与两次执行比较（条件变化、行情日期变化、缺失变化、新增/移除/保留命中）。**已记录边界**：后端 `MAX_HITS=2000` 且请求体上限 256 KiB，单次筛选命中超过 2000 只时该次执行记录会被拒绝保存（选股结果本身正常），页面提示未保存并可重试；本轮验收第二次执行选用 `high` 规则（124 只命中）完成比较，大范围规则的历史保存取舍列入待办。
- **市场情绪与排行（15/14）**：行情服务 `/api/v1/instruments/market-sentiment` 与 `/api/v1/instruments/market-ranking` 基于同一快照；上涨/下跌/平盘仅统计参与股票，平盘仅指涨跌幅精确为 0；缺数按 `noData/staleDate/suspended/invalid/noPrevious` 排除且不归为平盘。排行类型 `GAIN/LOSS/TURNOVER/RETURN5/RETURN20`，分页 `page/size`（1–50），并列按股票代码升序，指标缺失不参与对应排行并给出 `metricMissing`。响应含前者状态 `RUNNING/DONE/FAILED`，前端 `MarketBreadthPanel` 2.5 秒轮询直至完成，失败可重试。
- **自选分组（17）**：用户服务 V17 `watchlist_group_member` 支持一只股票多个分组（每账号最多 20 组、每组名 1–16 码点无控制字符），新增 `GET/POST /api/v1/users/me/watchlist-groups`、`POST .../members`（批量加入/移出，ids 1–20）、`POST .../delete`（幂等，仅移除分组归属，保留自选、置顶、预警、历史）；置顶沿用既有 `/watchlist-labels` 仅写 `{id,pin}`。前端支持多组筛选（同股出现在多个筛选结果中）、批量加入/移出、置顶/取消、输入或选择组名删除并内联确认说明、旧本机 `stock:tags:<userId>` 分组与置顶一键迁移；批量选择 2–3 只显示“对比所选”跳转 `/comparisons?source=watchlist&ids=...`，超过 3 只提示且不提供对比入口。
- **个人笔记（18）**：用户服务 V17 `watchlist_note` 按股票追加时间线（`GET /api/v1/users/me/watchlist-notes/{instrumentId}`、`POST .../watchlist-notes`），正文 1–500 码点无控制字符（换行除外），UUID 由客户端生成并支持同内容幂等重放、不同内容 409；可选 `predictionId` 经预测服务只读内部接口核验本人权限与股票一致性，校验失败 422 `NOTE_PREDICTION_INVALID`、预测服务不可用 503 `PREDICTION_SERVICE_UNAVAILABLE` 且均不落库。前端 `WatchlistNotes` 接入自选页，显示字数、格式校验、预测引用无效文案、网络失败重试沿用原 `noteId`、账号切换清空。
- **异动监控（19 扩展）**：通知服务将技术窗口从最近 2/6 根升级为最近 21 个正常交易日，条件扩展为 MA5/MA20 交叉（UP/DOWN）、成交量 ≥ 前五日均量两倍（VOLUME，窗口不含当日）、连续 3 个交易日收盘涨/跌（RISE3/FALL3）、收盘突破前 20 日最高价/最低价（BRKUP/BRKDOWN）；组合代码按固定顺序 `_` 连接（如 `DOWN_VOLUME_FALL3_BRKDOWN`），无命中 `NONE`。通知库 V11 将 `technical_subscription.result_code` 与 `technical_signal.result_code` 扩为 `VARCHAR(64)`；同股同日主键去重，重复检查不新增提醒、不改写原代码，邮件正文与站内列表展示中文组合说明并注明“历史窗口均不含当日”。行情服务新增内部只读 `GET /internal/v1/market/technical-window/{id}`（服务令牌），供用户服务核验 21 根正常窗口与最新交易日。前端 `ServerSignals`/`TechnicalCheck`/`monitor.ts` 同步新条件；修复 `signals()` 对超过 21 根的日线响应（真实默认返回 59 根）只取最近 21 根，窗口外停牌/极端值不计入，仍只读、手动检查、不自动下单。
- **16 行业板块暂缓**：当前无可靠的行业分类来源、生效日期与覆盖率数据源，按规格暂不实现板块排名，仅在选股响应保留 `industryConfigured=false` 语义与页面“暂无可对齐的行业分类，暂不展示板块排名”提示；不伪造行业归属。

## 二、代码与数据变更

- **规格**：`docs/superpowers/specs/2026-12-16-batch-c.md`。
- **用户服务（V16/V17）**：新增 `V16__screening.sql`（`screening_plan`、`screening_run`，含名称唯一与 MEDIUMTEXT 命中快照）、`V17__watchlist_groups_and_notes.sql`（`watchlist_group_member`、`watchlist_note`，旧 `watchlist_label.label` 非空迁移为分组并保留置顶）；新增 `ScreeningService`/`ScreeningController`、`WatchlistGroups`/`WatchlistGroupsController`、`WatchlistNotes`/`WatchlistNotesController`；测试清理表加入新表。
- **行情服务（无新迁移，仍 V33）**：重写 `TechnicalWindow` 为 21 根窗口口径；新增市场情绪/排行聚合计算与 `GET /api/v1/instruments/market-sentiment`、`/market-ranking`；选股接口扩展缺失原因、评分、评分规则与行业暂缓字段。
- **通知服务（V11）**：`TechnicalSignals` 21 根窗口与新条件组合；`TechnicalMail.describe` 中文说明；新增 `V11__technical_signal_codes.sql` 扩宽结果码列；测试补同股同日重复记录与组合码存储。
- **网关**：`ProxyHeaderPolicy` 精确放行 C 批新路由（GET/POST/DELETE 分方法白名单、UUID/股票代码正则、禁止 query 的路由与允许 `type/page/size` 的行情查询）；`MarketApiProxyController` 透传排行查询键；测试覆盖方法/后缀/大小写边界与查询白名单。
- **前端**：新增 `api/screening.ts`、行情与自选 API 类型；`screen.ts` 规则与 `featureScore`；`MarketScanner.vue`（方案、执行历史、比较、缺失/评分展示）、`StockScreen.vue`（统一交易日缺失口径）、`MarketBreadthPanel.vue` 接入 `MarketHomePage.vue`；`WatchlistPage.vue` 多组/置顶/对比/旧数据迁移、`WatchlistNotes.vue` 与 `watchlistOrganizer.ts`；`userTools.ts`/`monitor.ts`/`TechnicalCheck.vue`/`ServerSignals.vue` 扩展信号与 21 根窗口。
- **部署配置**：无新增必填环境变量（C 批新路由与表随既有服务启动）。

## 三、迁移验证

在独立一次性 MySQL 8.0 容器（`127.0.0.1:13316`，临时库 `stock_user_test`/`stock_notification_test`/`stock_market_test`，验收后已删除）中执行：

- **空库初始化**：用户库由空 schema 迁移至 V17（223 项隔离 MySQL 测试含 `ScreeningMysqlTest`、`WatchlistGroupsMysqlTest`、`WatchlistNotesMysqlTest` 等）；通知库迁移至 V11（158 项，含 `TechnicalMailMysqlTest` 与 `TechnicalSignalCodesUpgradeMysqlTest`）；行情库既有 V33 测试 419 项通过（3 个 Tushare 探针类因缺少外部夹具变量按批次惯例排除，2 项跳过）。
- **旧库升级与重复启动**：`BatchCUpgradeMysqlTest` 从 Flyway target 15 写入旧账号/自选/标签（含 label 与 pinned），迁移只应用 V16、V17 两个迁移，旧 label 转为分组、空标签不迁移、置顶保留，新表可写入、删除自选级联清理分组；重复 `migrate()` 执行 0 个迁移且数据保留。通知侧 `TechnicalSignalCodesUpgradeMysqlTest` 验证 V10→V11 仅扩宽列且旧数据保留。
- **隔离 MySQL 测试日志**：`runtime/batch-c/mysql-user-test.log`、`mysql-notification-test.log`、`mysql-market-test.log`。

## 四、测试与构建

- **后端非 MySQL**：`mvn -f backend/pom.xml -pl stock-market-service,stock-user-service,stock-notification-service,stock-gateway -am test` 通过，日志 `runtime/batch-c/backend-test.log`。
- **隔离 MySQL**：用户服务 223 项通过；通知服务 158 项通过；行情服务 419 项通过（2 跳过，3 个外部 Tushare 探针类排除，见第三节）。
- **前端**：`npx vitest run` 通过 **601 项**（日志 `runtime/batch-c/frontend-vitest.log`）；`npm run typecheck`（`vue-tsc --noEmit`）通过；`npm run build` 通过（日志 `runtime/batch-c/frontend-build.log`）。
- **新增/更新测试**：用户服务 `ScreeningMysqlTest`（3）、`WatchlistGroupsMysqlTest`（2）、`WatchlistNotesMysqlTest`（3）、`BatchCUpgradeMysqlTest`（1）、`BatchCControllersTest`（2）；行情服务 `TechnicalWindowTest`（3）；通知服务 `TechnicalSignalsTest`（6）、`TechnicalMailMysqlTest` 扩充、`TechnicalSignalCodesUpgradeMysqlTest`（1）；网关 `UserApiProxyControllerTest` 扩充 2 项、`MarketApiProxyControllerTest` 扩充 1 项；前端 `api/screening.test.ts`、`api/watchlist.test.ts`、`pages/market/screen.test.ts`（4）、`MarketScanner.test.ts`（5）、`StockScreen.test.ts`（2）、`MarketBreadthPanel.test.ts`（3）、`WatchlistPage.test.ts`、`WatchlistNotes.test.ts`、`ServerSignals.test.ts`、`userTools.test.ts`/`monitor.test.ts` 扩充。
- **验收中修复**：真实浏览器验收前发现 `TechnicalCheck` 调用 `signals()` 时真实 `/daily` 返回 59 根日线，而函数要求恰好 21 根导致误报“日线不足”；已改为取最近 21 根并补单测，随后重建前端镜像并重新部署（当前前端镜像 ID `82cd1541…`）。另在实现中确认宽规则（如 `rise` 2420 只）超过后端 `MAX_HITS=2000` 会拒绝保存执行历史，按第一节记录为边界。

## 五、部署、备份与回滚

部署脚本、日志、前后状态与备份均在 `runtime/batch-c/`：`backup.py`、`build.py`、`deploy.py`、`verify_runtime.py`、`backup/before-state.json`、`after-state.json`、`backup/before_stock_user.sql`（57,077 字节，SHA-256 `50319fa6…`）、`backup/before_stock_notification.sql`（35,528 字节，SHA-256 `0a18651b…`）。

- **部署前状态**：用户库 V15（2 账号、5 条自选、0 标签、模拟订单/流水 0 行）；通知库 V10（技术订阅/信号/账号通知 0 行）；行情库 V33；五服务旧镜像：行情 `sim2-20261216`（`17253d9e…`）、用户 `batch-b-20261216`（`f8a741cb…`）、通知 `final1216`（`e91838a3…`）、网关 `batch-b-20261216`（`5b7095b1…`）、前端 `batch-b-20261216`（`be1af424…`）。
- **新镜像**：行情 `batch-c-20261216`（`c0d0feab…`）、用户 `batch-c-20261216`（`ac4c44a6…`）、通知 `batch-c-20261216`（`e88b84c5…`）、网关 `batch-c-20261216`（`7347cdb1…`）、前端 `batch-c-20261216`（首次 `ef44b444…`，修复 `signals()` 后重建为 `82cd1541…`）。按行情→用户→通知→网关→前端顺序 `up -d`，配置检查 `diffs={}`，健康检查均 UP。
- **部署后状态**（`verify_runtime.log`）：用户库 V17、通知库 V11、行情库 V33；账号仍 2 个、自选 5 条，`watchlist_label`/方案/执行/分组成员/笔记/技术订阅与信号均为 0 行；`technical_subscription.result_code`、`technical_signal.result_code` 宽度均为 64；内部技术窗口未认证 401、带令牌 200 `OK`；网关新路由未登录均 401/受控；前端 `/login` 与 `/watchlist` 返回 HTML。
- **回滚步骤（未演练）**：保留各服务 `runtime/batch-c/<service>/previous-predeploy.txt`/`previous.txt`、`override.yaml` 与备份。建议顺序：前端→网关→通知→用户→行情。前端/网关/行情回滚镜像即可（行情无结构变更，仅执行二进制变化）；通知回滚旧镜像会因 V11 未来迁移校验拒绝启动，用户回滚旧镜像会因 V16/V17 未来迁移校验拒绝启动，须先用 `before_stock_notification.sql`、`before_stock_user.sql` 恢复部署前库（会丢失部署后写入，当前新业务表均为空，回滚成本低），再切回旧镜像。不要执行 `docker compose down -v`，不要删除数据卷，不要手工删除 V11/V16/V17 表或迁移记录。
- **清理**：临时隔离测试容器 `aistock-sdd002-auth-test-mysql` 与 `runtime/auth-test-db-secret.txt` 已删除；临时验收账号、自选、分组、笔记、方案与执行历史已通过 `accounts.py cleanup` 清理，复查用户库恢复 2 账号、5 条自选，其余新表与通知技术表均 0 行；未执行 `git commit`。

## 六、真实浏览器验收

脚本 `runtime/batch-c/acceptance/ui_acceptance.cjs`（Playwright + Edge headless），临时账号由 `runtime/batch-c/acceptance/accounts.py` 创建并在验收后清理，密码不写入文档/脚本/日志；报告 `acceptance/ui-report.json`、日志 `runtime/batch-c/ui-acceptance.log`，6 张截图在 `acceptance/screenshots/`。真实行情日为 **2026-12-15**（快照扫描 5224 只、参与 4175 只、缺失 1049 只、读取失败 0），第二账号仅见本人数据：

- 市场情绪与排行：显示行情日期、目录 5224、参与 4175、排除 1049、涨 1578/跌 2468/平 129 与排除原因（无行情 1、日期落后 1046、停牌 2、异常 0、无前收盘 0）；GAIN/LOSS/TURNOVER 切换（跌幅首行涨跌幅为负）、涨幅榜第 2 页可用。
- 全市场条件选股：默认 `ma` 命中 229 只，首条 `SH600008` 85 分 `feature-score-v1`、5 个因子；显示缺失原因与“不是上涨概率/总权重 100”；点击加入自选后按钮变为“已在自选”，自选页出现该股；StockScreen 组件与评分口径由单测覆盖（本轮截图未重复走本页筛选）。
- 选股方案：保存“均线突破策略”、修改名称、复制副本、内联确认删除，删除提示“不影响已有执行历史”，历史保留；第二次切换为 `high`（124 只）执行并保存为“临时条件”，历史列表可见两次记录，勾选两次比较展示条件变化/日期变化/缺失变化（1049→1049）/新增/移除/保留命中及“不表示因果或收益”，并可查看命中明细。
- 自选分组：`SH600030`、`SZ000001` 加入“核心”，`SH600030` 再加入“观察”；筛选“核心” 2 只、“观察” 1 只（同股多组）；置顶 `SH600030` 后 ★ 与排在首张卡片；删除“观察”弹出内联确认含“不会删除自选股、预警规则与提醒、笔记或历史，也不会取消置顶”，确认后分组消失但自选、★ 与“核心”保留；选择 2 只显示“对比所选（2 只）”并指向 `/comparisons?source=watchlist&ids=...`，选到 4 只时提示“最多选择 3 只”且不显示链接；旧本机 `stock:tags:<userId>` 分组/置顶经“导入本机旧分组与置顶（1 只）”成功迁移为“本机组（1）”并置顶。
- 个人笔记：未选股时提示；输入 `SH600030` 显示“暂无笔记”；501 字被拦截并显示“501 / 500 字”、按钮禁用；预测编号格式错误提示；提交不存在的预测编号返回“预测引用无效…笔记未保存”且不产生笔记；清除预测编号后模拟首次 POST 断网，显示“保存失败”与“重试提交”，重试请求复用同一 `noteId`、同一股票/正文且不重复生成，最终时间线出现 1 条并持久化（GET 明细 1 条）。
- 技术检查与站内信号：插入明确标注的夹具信号 `SH600030/2026-12-15/DOWN_VOLUME_FALL3_BRKDOWN` 后，`/messages` 技术信号区显示“MA5 下穿 MA20、成交量达到前五日均量的两倍、连续 3 个交易日收盘下跌、收盘跌破前 20 日最低价 · 未安排邮件”；`/alerts?instrumentId=SH600030` 显示 21 日窗口/历史窗口不含当日/同股同日一条提醒/不自动下单说明；键盘聚焦 `<summary>` 回车打开、聚焦“检查所选沪深股票”回车读取真实日线并显示“SH600030 · 截至 2026-12-15 · 日线或指标不足，暂不判断”（真实日线指标/成交量窗口不足时的正常不判断，而非窗口长度误报）。
- 深色模式：勾选“深色模式”后 `html.dark` 生效，背景非白色，市场情绪与排行面板样式正常并截图。
- 375px 模拟视口：首页、自选（含展开整理区与笔记时间线）、预警（含展开技术检查）页面级横向溢出均为 0；截图留存；非真实手机。
- 账号隔离：第二临时账号登录后 `/watchlist` 无可查看自选（空态）且无整理区，`SH600030` 笔记为空；首页选股方案仅“新方案（不载入）”，执行历史“暂无执行历史”，看不到第一账号的自选、分组、笔记、方案与历史。
- 截图：`desktop-home-scanner.png`、`desktop-watchlist-groups-notes.png`、`dark-home-breadth.png`、`mobile-375-home.png`、`mobile-375-watchlist-notes.png`、`mobile-375-alerts.png`，已查看确认布局、分区与深色/窄屏显示正常。
- 未覆盖：真实手机、完整回滚演练、16 行业板块（暂缓）、选股历史命中 >2000 的保存边界、自然行情下的技术订阅实时触发与邮件（由既有/Kafka 类通知测试与夹具证明）。

## 七、清理与边界

- 临时账号及关联行已清理，复查账号 2 个、自选 5 条、标签 0、方案/执行/分组成员/笔记 0、模拟订单/流水 0；通知技术信号/订阅 0；临时隔离 MySQL 容器与密码文件已移除；验收账号密码不落盘。
- 正式系统仍为 13 项业务范围与五业务服务；不连接券商、不自动交易、不自动发起预测或 AI 调用、不跨库联表；行业板块无可靠分类来源暂缓且不伪造归属；特征评分仅 0–100 规则化比较，不是上涨概率；技术预警仅观察提示，不自动下单、不发送未授权邮件。

## 十、2026-12-17 第 16 项行业板块补充验收

- **数据源与生效日期**：BaoStock `query_stock_industry` 的证监会行业分类快照，快照日期 2026-12-14，标准“证监会行业分类”。原始探针 `runtime/industry-1215-probe.json`（2000 行样本，非空行业 1852 行）保留；验证文件 `runtime/industry-validated-1215.tsv` 共 5223 行、83 个行业；与生产挂载 `runtime/digest1215/stock-market-service/industry.tsv` 的 SHA-256 一致（`48813fbdb6c8…`）；生产行情服务已配置 `AISTOCK_INDUSTRY_FILE=/run/industry.tsv` 并只读挂载该文件。核对报告 `runtime/item16/industry-validation.json`。
- **覆盖率**：当前证券目录 5230 只，文件覆盖 5221 只（99.83%）；9 只当前证券无分类：`DEMO-001`、`HK00700`、`HK09988`、`SH688121`、`SH688496`、`SZE510300`、`SHI000300`、`SZ002717`、`SZE159919`（含演示、港股、ETF、指数与 3 只股票）；另有 2 个文件代码 `SH688845`、`SZ301661` 已不在当前目录。缺失不推断为未分类，不伪造归属。
- **口径**：仅用于当前/近期板块轮动（成员生效日期不晚于比较前一日、且不早于最近 7 天）；不使用当前成分回填历史；按上涨家数占比变化排序，使用未复权收盘价；行业归类以 2026-12-14 快照为准，历史成分变更未接入，作为边界保留。
- **接口验收**：真实临时账号登录后 `/api/v1/instruments/screen` 返回 `industryConfigured=true`、`industry.standard=证监会行业分类`、`previous=2026-12-15`、`date=2026-12-16`、`groups=82`、`groupCount=2745`、`excluded=0`；扫描 5224 只、参与 2747 只、缺失 2477 只（行业比较仅覆盖当日有可比行情的参与样本，故未分类的 ETF/指数/港股等未进入比较；excluded 为 0 与参与样本口径一致）。板块示例：N76 水利管理业 0/1→1/1（+100.0 个百分点）、A05 农林牧渔专业及辅助性活动 0/5→4/5（+80.0）、C20 木材加工 0/6→3/6（+50.0）。
- **页面验收**：行情首页“沪深全市场条件选股”→ 选择“MA5 上穿 MA20”→ 查看全市场结果 → 展开“行业轮动 · 2026-12-15 至 2026-12-16”，显示标准、样本说明、上涨家数与占比变化；375px 视口横向溢出 0px。脚本/报告 `runtime/item16/run_item16.py`、`ui_item16.cjs`、`run-report.json`，截图 `screenshots/item16-industry-rotation.png`、`item16-industry-375.png`。临时账号及关联表在验收后清理，账号恢复 2 个。
- **结论**：第 16 项现可勾选。22 行业风险对 16 的数据依赖在 H 补充批次补齐（见 `verification-20261217-batch-h.md`）；未接入历史行业成分、行业分类授权仅到已验证快照范围，不将当前快照宣传为历史回填数据。
- 未执行：完整回滚演练、论文正文/答辩材料同步（列入待办）、远程 Git/CI、`git commit`。

## 八、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-batch-c.md`；计划：`docs/股票系统40项功能盘点与迭代计划.md`。
- 测试：`runtime/batch-c/backend-test.log`、`mysql-user-test.log`、`mysql-notification-test.log`、`mysql-market-test.log`、`frontend-vitest.log`、`frontend-build.log`。
- 部署：`runtime/batch-c/backup.py`、`build.py`、`deploy.py`、`verify_runtime.py`、`backup.log`、`build.log`、`build-frontend.log`、`deploy.log`、`deploy-frontend.log`、`verify_runtime.log`、`backup/`、`after-state.json`、各服务 `previous.txt`/`previous-predeploy.txt`/`override.yaml`/`Dockerfile`。
- 浏览器验收：`runtime/batch-c/acceptance/ui_acceptance.cjs`、`accounts.py`、`ui-report.json`、`screenshots/`；日志 `runtime/batch-c/ui-acceptance.log`。
