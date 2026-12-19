# I 批执行记录（2026-12-17）

依据 [I批-系统质量提升与交付验收计划](I批-系统质量提升与交付验收计划.md) 执行；论文按用户指示暂缓，仅形成差异清单；未 `git commit`、未发真实邮件/付费 MaaS、未在正式账户压测。

## 一、P0 修复与验证

- **I1 撤单边界**：`SimulationOrders` 增设目标交易日 09:30（上海）截止、`cancelDeadline`；严格早于可撤，等于/晚于拒绝并保留冻结，目标日缺且日历不可确认转 `NEEDS_REVIEW/CUTOFF_UNCONFIRMED`，已成交/失效不可撤，重复撤销幂等；结算在截止前等待；前端显示截止/原因/下次核对并禁用；帮助页同步。新增 `SimulationOrderCutoffMysqlTest` 4 项 + 组件 12 项。
- **I3 结算并发**：日历/行情证据在事务外获取（日志记录 target/RAW/version/kind/open），短事务锁用户后重读并复核归属/状态/updated_at/目标日/冻结；失败放弃本次写入；证据阻塞不占用户行锁；截后撤单必拒 + 双结算 20 轮、截前等待/撤单 20 轮均无重复成交/重复释放。既有 6 项 MySQL 测试通过（旧“截后待核对可撤”断言已按新规则更正）。
- **I2 统计口径**：移除成绩单最近 50 条截断；读取本人全部可见分页（最多 200 页保护）；按当前核验版本、按步长去重、同批模型/基线；新增预测笔数/有效点/目标日期/待核验点；60 条回归测试证明最早 10 条不再丢失；回放/复盘状态沿用既有测试。
- **测试**：后端非 MySQL 全量 **1116 项（1 跳过）通过**；前端全量 **175 文件 / 839 项通过**；独立 MySQL 10 项通过；`ITEM16_UI_OK`、`ITEM22_UI_OK`、`H13 38` 浏览器通过；batch-b 订单中心 `UI_ACCEPTANCE_OK`（10 项，含 375px/深色/键盘/跨账号）；390px 四页 overflow=0。证据：`runtime/i1-*.log`、`runtime/i1-cutoff-tests.log`、`runtime/i8/viewport-390.json`、`docs/verification-20261217-batch-i1-i3-simulation.md`、`docs/verification-20261217-batch-i2-scorecard.md`。
- **部署**：用户/前端 `batch-i1-20261217`（`ab441…`/`ed436…`）；行情保持 H13（`8e677…`）；网关 H2；prediction/notification G；配置检查 `diffs={}`。
- **版本（I10 更新）**：交付分支 `codex/i-batch-20261217`；提交 `e3b00a9`、`ca14731`；`.security/` 未提交；独立干净检出（`ca14731`）后端 **1116/1 跳过**、前端 typecheck/build/**839** 通过；无远端 remote/CI；未推送、未合并 main。

## 二、其余阶段

| 阶段 | 状态 | 说明 |
|---|---|---|
| I4 自然运行 | **待观察** | 13/14/16 缺自然交易日；15/17 缺授权/完整周；18 缺本次付费预算；清单见 [I4](I批-I4-自然运行观察清单.md) |
| I5 体验 | **部分** | 本轮补撤单截止/帮助/38 ACTIVE 说明；新手/首页/风险/选股解释全量走查未做 |
| I6 回测/模型 | **主流程复验，专项未独立** | F 批 UI 复跑 15 项通过（策略/回测/排名/隔离/375px/深色/模型对照）；未来行情修改、训练泄漏未本轮重跑；当前 ACTIVE 与历史回测边界已记录 |
| I7 AI 引用 | **部分复验，34 未过** | G UI 复跑：33 上下文/切账号隔离通过、36 反馈通过；34 每日复盘生成超时（同 H6）；35/37-40 未到达；AI 五类引用未逐项核对；未发起付费 |
| I8 40 项 | **记录完整、部分未验收** | 40 条见 [I8](I批-I8-40项验收记录.md)；自然项/真机/1-5-20 并发/服务器未验收 |
| I9 备份恢复 | **部分通过** | 有效 raw 备份、隔离恢复 4 库、market 启动两次 Flyway 36 零新增、空库 4 服务迁移 36/22/26/12；旧 V21 用旧迁移链构造实测：当前镜像校验冲突并阻断；独立全新部署/服务器未验收；H12 备份 UTF-16 问题已记录 |
| I10 版本交付 | **本地完成，远端未验** | 已提交 `e3b00a9`/`ca14731` 并干净检出验证（后端 1116/1、前端 839）；无 remote/CI、未按功能拆分、未推送；backup 分支原不存在；论文未改，仅有差异清单 |

## 三、放行判断

- **P0 代码风险**：I1/I2/I3 已有修复与可复现测试；但 I4 自然运行、I6 独立复验、I8 真机/负载、I9 旧 V21/全新部署、I10 版本冻结未完成。
- **不能宣称**：全部 P0 已完成、I8 全通过、旧 V21 可升级、服务器已上线、远端 CI 通过；但 I10 已本地提交+干净检出验证。
- **建议下一步**：① 获本次授权后做 I4 自然观察（跨日成交/预警/复盘/资产/周报/付费用量）；② 独立重跑 I6/I7 与真机/1-5-20 负载；③ 补旧 V21 与独立全新部署、user/notification 隔离启动密钥；④ 推送远端/开 PR 跑 CI、按功能拆提交；⑤ 论文解冻后同步 H13+I 批差异。
- 当前生产可用：I1/I2 已部署；市场 H13；数据/账号/可见业务未破坏；自动任务 **20:30 已自然运行**（Last Run 20:30:00、Last Result=0、快照 `20261217T123006Z`、DB 导入成功、Next 12/18 20:30）；论文保持 60 页未改。

## 2026-12-17 晚间追加复核（覆盖上文旧状态）

- 第 34 项：G 验收脚本把日报日期固定为 12 月 16 日。12 月 17 日晚用随机测试账号、模拟持仓夹具、关闭邮件的临时订阅，在本机实际调度窗口取得 12 月 17 日报告，含模拟总资产和当日目标核验摘要。只通过测试数据与数据库核验，两个库本次数据清理后均为零。不能倒推此前两次后台一定成功。未发邮件，未调用付费 AI。
- 本地 runtime/batch-g/acceptance/ui_acceptance.cjs 已使用 scripts/digest-day.cjs 的 digestDay(new Date())，仅管理端历史质量样例保留固定日期。工作日上海 20:00 至次日 08:00 前，周末夜间无目标。超时记录返回状态及日期；8 个时刻断言通过。runtime 不纳入 Git，其他副本须同步接入函数。完整浏览器链路及周报尚未复跑。
- I2：修复筛选步长后日期数与待核验点不变，缺少预期点时按原预测目标补足，未来日期不计，200 页截断提示部分读取。新增用例修前失败，修后通过。仍为前端聚合。前端全量 175 文件 840 项通过，类型检查通过。
- I5：更新独立账户与持仓共用引导，明确手工费用与模拟结算区别。文案修改后 34 项专项通过，前端镜像 batch-i5r1-20261217 已部署，模拟页 HTTP 200。旧镜像 batch-i2r1-20261217 保留。
- I3/I8：临时 MySQL，1、5、20 用户各一轮。服务层 settleUser 单轮样本 P95（毫秒）分别为正常 115/128/207，延迟 150ms 为 231/237/365，延迟 500ms 后返回不可用为 598/619/642。不可用时无成交且冻结保留，恢复和重复结算后每人一笔、无冻结。不是实际 HTTP 超时或整站压测，无修前基线。临时容器已清理。
- I6：本次实际选择 SimulationOrderCutoffMysqlTest 5、BacktestEngineTest 10、BacktestMysqlTest 5，均通过，包括修改末根行情不影响先前交易。隔离容器训练快照、模型对比、预测期限与数据源测试 26 项通过。历史样本覆盖和训练标签审计仍需独立核实。
- 证据：runtime/batch-i2r1/settle.log、front.log、runtime/batch-i5r1/build.log。未覆盖自然跨日成交、完整周报、真实邮件、付费模型、真机、服务器或旧 V21 兼容升级。

## 2026-12-17 I2 成绩单服务端聚合（58141c8）

- 本人可见、成功的五日预测按当前核验版本汇总，上海日期近 180 天内按股票、模型版本、目标日和步长分组。前端按有效点数加权，接口返回 404 时兼容旧读取方式。
- 本机两个账号分别读取 17 和 1 条记录，已核验点分别 45 和 1，异常记录均为零。用编译后的聚合类与保存的逐点归一化误差对照，模型与不变价基线两组总和均一致（差值小于 1e-7）。未使用真实账号会话。
- 前端 175 文件 841 项通过，网关和预测服务离线 Maven 打包通过。Docker 版本 batch-i2agg-20261217，三项服务配置差异为空，健康检查通过。首页 200，未登录访问成绩单经 15173、18080、18083 均为 401。
- 仍需登录态接口与跨用户隔离验收、重核验切换与回放场景复核。原有自然跨日、周报、邮件与真机验收状态保持不变。

## 2026-12-17 22:53 上海时间，I2 与 I4 回归

- I2（541c9a5、9dd57ab）：通过 15173 正常登录两个临时普通账号。隔离夹具将当前核验版本从 1 点切至 5 点，重复读取仍 5 点，另一账号始终 0，隐藏后本人 0。另置 60 条成功可见及失败、隐藏样本，扫描 60 条，最早 10 条的 50 个目标点均被计入。切换使用数据库夹具，未发起真实重核验。临时账号与测试预测残留为 0。
- 回放 0、1、4、5 个已核验点及暂停、后退、重播，用组件测试检查未揭示实际价不可见。详情与回放共用截止日判断，缺依据显示状态待确认。前端联合 40 项通过，类型检查与生产构建通过。
- I4（6f1a12f）：周报两项新增测试修前均失败，修后通过。跨年周样例期初 10000 分、期末 15100 分，期间缺价日流入 5000 分，收益为 1%。所需流水缺失时返回数据不足，不展示收益。未生成的日期仍不补造。
- 本轮日志 runtime/i4final.log（预测 44、通知 54），i4green.log（公共 67、通知 97），i4again.log（用户 46、通知 63），i4front.log（40）。各轮有重叠，不合计。隔离 MySQL 已停止。通知与前端 batch-i4fix-20261217 部署健康，配置差异为空。自然观察见 I4 清单。

## 2026-12-17 深夜 I9-23 旧 V21 兼容升级复测

- 隔离 MySQL `aistock-i9b-mysql`（13319）：构建旧迁移链 V1–V21+V23 副本 `legacy_old`（22 条历史、31 张业务表、数据与生产备份一致）；现行镜像直连复现 `Migration checksum mismatch for migration version 21` 且库未变。
- 新增 `scripts/upgrade-legacy-prediction-v21.py`（默认计划、`--apply` 执行、重跑幂等、拒绝现用库/同名库、校验新增列可空）；隔离环境完成归档→空目标库应用现行 26 迁移→ETL 31 表 536 行→启动两次校验 26 条 `up to date`。现有副本与空库均二次启动零新增迁移；生产库未连接未改动。详见 `docs/I批-I9-旧V21升级说明.md`，证据 `runtime/i9b/`。清单 23 勾选。

## 2026-12-18 凌晨 I9-19 完整恢复与回退演练

- 隔离 MySQL `aistock-i9c-mysql`：三小库恢复 `stock_user/notification/prediction` 0.65/0.37/0.75s；行情整库首次在 768MB 实例恢复 58.1s 被 OOM（exit 137），改用备份抽取 7 张行业/标的表子集（4,120,830 字节、恢复 1.07s）核对行业快照。清理隔离容器/网络与临时凭据，生产容器与数据未动。
- 核验：4 份 `runtime/i9/` 备份 UTF-8 无 BOM/哈希一致；6 服务配置渲染无差异；13 条模型（7 发布全匹配、6 未发布 0 问题）与 catalog 3 项一致；恢复库 vs 生产逐表差异归因（user 166/142、notification 79/70、prediction 563/563，unmatched 0）；15 项 SQL 完整性全过（forecast 3 FAILED/18 SUCCEEDED、head 17、version 80、position 2 等）。
- 恢复后经隔离网关登录新临时账号：模型 7、模型对照 items 4/excluded 5、适用范围 groups 6/verified 11、内部预测引用 SH600276 5 点、内部核验 200；持仓/模拟账户/委托/组合账本/流水接口均 200（新账号空态）；恢复数据中持仓/委托/账本关系以 SQL 核对。
- 回退演练：旧用户 `batch-e-20261216`、预测 `batch-a-20261216` 连现行恢复库（V22/V26）Flyway 仅警告库版本高于镜像最新（19/25）但启动且健康 UP、库历史不变；配 `runtime/batch-f/backup/` 旧备份（恢复 0.67/0.75s、V19/V25）旧镜像校验 19/25 条 `up to date`、健康 UP；增量：用户新增 7 表（回测/反馈/公告）、预测新增 `ai_usage_event` 及核验记录等，详见 `docs/I批-I9-备份恢复与迁移.md` 第六节与 `runtime/i9c/rollback-*.json`。清单 19 勾选（边界：完整行情库未在 1GB 实例重跑、旧网关/前端未组合端到端）。

## 2026-12-18 凌晨 I9-22 独立部署（隔离 Docker 项目）

- 隔离项目 `aistock-iso22`：`runtime/iso22/override.yaml` 覆盖独立镜像标签、28xxx/25173 端口与网关可写 home；`runtime/iso22/iso.env` 生成独立随机密钥（24/32 字节 hex，不写入公开仓库）。未改动生产容器、卷与现有镜像标签。
- 后端 `mvn -Pcli-build clean package -DskipTests` 8 个模块 SUCCESS，前端 `vue-tsc --noEmit` 与 `vite build` 成功；从源码构建 8 个镜像（`aistock-iso22/*:iso22`），`up -d` 启动 10 容器。
- 核验：8 个 HTTP 端点 200（网关/用户/行情/预测/调度/通知/算法/前端），MySQL/Nacos healthy，Nacos 5 服务各 1 健康实例；空库首次应用 22/36/26/17/12 条迁移，`stock_user` 仅见本库；6 服务密钥注入存在且与隔离 env 一致，用户/通知/网关与生产不同；算法容器列出 16 个模型制品，样例 `manifest.json` SHA-256 宿主与容器一致，`/internal/v1/model-artifacts/inspect` 返回 AVAILABLE(`checkpointHash 7d90bc81…`)；仅 `SMTP_SSL_ENABLED`/`MARKET_INDEX_REFRESH_ENABLED` 为 true，指数快照刷新写入 1 条；日志 ERROR 0。网关首启曾提示 Nacos 缓存不可写，补 `-Duser.home=/tmp` 后 0 ERROR。
- 重启恢复：`down`（不带 -v，卷保留）→`up -d` 29.64s，70.8s 内全部健康；5 服务仅 `Successfully validated` 22/36/26/17/12 且无新迁移、ERROR 0；flyway 历史、种子与运行数据前后一致，网关 200/401 正常。
- 服务器阶段的域名、HTTPS、端口与服务器备份/重启未验收。详见 `docs/I批-I9-独立部署说明.md`，证据 `runtime/iso22/`（build-*.log、up.log、health.json、verify.json、restart-drill.json、logs/）。清单 22 勾选。隔离项目暂留运行供后续隔离/并发测试，交付前清理。

## 2026-12-18 凌晨 I9-04/21 并发与真实超时（隔离项目）

- 隔离项目 `aistock-iso22` 新建 20 个一次性普通账号与可控行情桩，直连隔离用户服务真实 HTTP/CSRF/MySQL，按 1/5/20 用户 × 正常(0ms)/延迟(500ms)/超时(4500ms) 共 9 场景各 1 轮，并做同账号 20 轮双会话并发结算。
- 发现并修复：用户服务 `application.yml` 的 Feign 超时只配置了服务名 `stock-market-service`，而 `RawDailyClient` 等使用 `contextId`（`simulationRawDailyClient` 等 5 个），导致 3s 读超时未生效——修复前 4500ms 慢响应仍返回成功并成交（20 用户超时组 P95 5555.1ms）；为 5 个 contextId 补 `connectTimeout=2000/readTimeout=3000` 后约 3.0s 真实超时，订单转 `NEEDS_REVIEW/MARKET_UNAVAILABLE`、冻结保留、恢复后每单成交 1 笔。
- 修复后结果（`runtime/iso22/load/load-report-after.json`，allOk）：1/5/20 用户事务 P95 7.68~16.99ms、>500ms 0 次；HTTP P95 正常 39.7/45.8/1057.3ms，延迟 530.0/523.0/1562.8ms，超时 3025.0/3029.0/4050.6ms（同机调度尖峰已注明）；独立用户行锁等待 0；桩请求数=用户数无重试；无重复成交/订单，超时冻结保留 110,501、552,505、2,210,020 分，恢复后 1/5/20 全部成交。同账号并发 20 轮：每轮 1 笔、锁等待 18 次/153ms、事务最大 18.45ms、HTTP 最大 538.5ms。资源峰值：用户服务 CPU 10.4%/内存约 348MB，MySQL CPU 24.2%/内存约 466MB。
- 对照：仅测试用的旧锁范围变体（`runtime/iso22/legacy/`，把行情读取移回事务内，其他同当前源码及超时配置）同负载：延迟组事务 P95 ~520ms、超时组事务 P95 ~3014ms、20 用户超时 HTTP P95 6058.9ms、同账号 20 轮锁等待 20 次/累计 10,202ms/事务 P95 512.87ms；正确性不变量均保持。测试专用镜像/容器已移除，隔离用户服务已恢复标准配置并重跑部署核验 0 ERROR；生产未改未部署。
- 详见 `docs/I批-04-21-并发与真实超时验证.md`，证据 `runtime/iso22/load/`。清单 04/21 勾选。

## 2026-12-18 凌晨 I批-21 账号隔离（隔离项目）

- 隔离项目 `aistock-iso22` 内以官方 `AISTOCK_ADMIN_BOOTSTRAP=1` 引导管理员，创建专用普通账号 A/B（仅隔离库）；经隔离网关真实 HTTP 执行 `runtime/iso22/isolation/isolation_check.py`，56 项全部通过（`report.json` `allOk=true`）。
- 覆盖：匿名读写 401/不落库；A/B 自选、同证券笔记、标签、分组、模拟账户、流水、归档与资料互相隔离（B 访问 A 归档 404）；反馈列表/详情/动作跨用户 404、管理员接受动作只对本人可见；普通用户 10 个管理端点 403 且无副作用；管理员用户/反馈/审计查询 200、审计写 405；实验权限授予/撤销只影响 A，`experimentAllowed` 在资料与 `/internal/v1/sessions/resolve` 中同步（预测训练接单标准隔离配置关闭，未另起容器）；停用 B 吊销其旧会话且不影响 A；退出后旧 Cookie 与伪造令牌读写均 401 且自选未写入；11 个 GET 响应 `Cache-Control: no-store`；无后端导出接口（导出为前端本地 CSV，读取的本人流水/归档接口已验隔离）。
- 前端补充单测 `auth.test.ts`/`stores/auth.test.ts`/`aiContext.test.ts`/`SimBook.test.ts` 48 项通过（`frontend-tests.log`），覆盖切换账号不重放旧写请求、等待 CSRF 时换账号不提交、401 不重发与上下文清理。
- 观察：带会话与 `XSRF-TOKEN` Cookie 的普通 GET 响应会清除该 XSRF Cookie；前端已有 403 刷新 CSRF 重试一次路径，脚本写前刷新 CSRF，未放宽服务端校验。仅隔离库补充 2 条测试证券供自选/分组验证；测试账号/凭据/证券仅存于隔离卷与 Git 忽略的 `runtime/iso22/isolation/accounts.json`，交付前随隔离项目清理。说明 `docs/I批-21-账号隔离验证.md`，清单 21 勾选，生产未动。

## 2026-12-18 凌晨 I6-10/11 回测覆盖披露与模型对照独立核对

- **10 回测**：行情服务新增只读 `/internal/v1/market/backtest-coverage`（`BacktestCoverageService`/`BacktestCoverageController`：上市状态与日期、公开退市目录、RAW 日线版本覆盖及区间正常/停牌日数、当前单期行业与历史行业不可还原、市场元数据计数、固定与条件中文披露含幸存者偏差；严格参数/令牌/400/404）；用户服务 `BacktestService` 在引擎成功后查询覆盖并由 `BacktestCoverageClient` 接入（新增 `backtestCoverageClient` 2s/3s 超时），`BacktestResult.coverage` 随 `result_json` 持久化，覆盖失败/非 OK/空数据 503 不落库；前端 `backtest.ts`/`BacktestPage.vue` 展示“覆盖范围与偏差披露”，旧记录无覆盖时提示重跑。
- **回测测试**：`BacktestEngineTest` 新增修改 2026-01-08 起未来行情不改变此前曲线/信号/成交（并验证该日前确有 01-05 金叉/01-06 成交且修改日曲线变化）与期末未平仓按最后收盘 11.00 估值 920,000、峰值回撤 14.8148%、未平仓胜率 `null`、逐笔复算；`BacktestMysqlTest` 新增 01-06 停牌剔除后 01-05 金叉顺延 01-07 开盘 13.00 成交 700 股、coverage 持久化读回一致、覆盖失败 503 不写；`BatchFControllersTest` 详情断言覆盖字段；`BacktestPage.test.ts` 断言披露区块与旧记录提示。`BacktestCoverageMysqlTest` 以临时发布 3 根日线（含 1 根停牌）与临时行业快照/成员/申万历史在隔离 MySQL 验证并在 finally 清理。目标测试行情 2+2、用户 12+3+6 通过；非 MySQL 全量回归用户 187、行情 237（1 跳过）通过；前端 176 文件 846 项、`vue-tsc`、`vite build` 通过；日志 `runtime/batch-i6/test-market-coverage.log`、`test-user-backtest.log`、`regression-market-user.log`、`regression-frontend-*.log`。
- **生产只读覆盖证据**：`runtime/batch-i6/live_coverage_probe.json`（`probe_live_coverage.py` 只读生产 `stock_market`）：SH600030 ACTIVE/IPO 2003-01-06、RAW 版本 `94638216…` 覆盖 2025-01-02～2026-12-17、区间 451 根全正常、行业 J67 资本市场服务（快照 2026-12-14）；SH688121 DELISTED/out 2026-12-04/无上市日期，在退市目录（上交所终止上市公司 2021-09-06/2026-12-04）但**无 RAW 版本头、无日线、非当前行业成员**（验证退市目录存在不代表历史行情齐全）；市场计数 5226 沪深股票/5223 上市日期/3 退市日期/371 退市目录/5223 当前行业成员/12944 行历史行业（5946 只）。
- **11 模型对照**：算法容器 `aistock-sdd001-algorithm-1` 只读执行 `runtime/batch-i6/audit_model_holdout.py`（`docker exec -i ... python -`），产物 `model_holdout_audit.json`、stderr 空。数据版本 `1c7745bc…` asOf 2026-11-13，快照 manifest SHA-256 一致，40 股（30 training/10 heldout）逐股 npz 字节与 sha256 核对；三滚动候选 seed42/43/44 与旧版 seed43 的 manifestHash/checkpointHash、训练验证留出切分和 `trainingCutoff==train.through` 一致；独立 npz 扫描与 `load_samples` 计数一致（train 2334 窗口/28 股/419 原点/423 目标日，最大标签日 2026-03-31 < validation 起点 2026-04-01；validation 308/28/55/59，最大 2026-06-30 < holdout 起点 2026-07-01；holdout 173/10/53/72，目标日 2026-07-02～2026-11-13 全在区间）。
- **模型误差与重复运行**：同一 865 点=173 窗口×5 步，基线（不变价）MAE 0.024399/RMSE 0.044234/实际不变 49/865；rolling seed42 MAE 0.024867/RMSE 0.043971/方向 423/865、seed43 0.024566/0.044095/404/865、seed44 0.024537/0.044117/394/865、旧版 seed43 0.024569/0.044339/396/865；**三候选 MAE 均高于基线，模型未胜出**（RMSE 略低于基线不足以称胜，方向不作为优劣依据），五步明细与每步分母 173 见审计 JSON；评估耗时 331.3/120.4/182.7/121.8ms。每候选与旧版 `compare()` 连跑两次结果与 SHA-256 完全一致（耗时 1.51～1.75s/次），数值与单独评估一致。公开对照仅展示 PUBLISHED 同留出口径，个人历史/验证口径与独立留出测试分列且禁止跨口径排名；本轮未重训、未改 `model_version`、未重测管理端对照 HTTP（沿用 `runtime/training/local-rollout-20261114/holdout-http-acceptance.json` 既有记录与代码校验）。
- 边界与清理：单标的路径回测存在幸存者偏差、不复权不处理分红送转配股、行业仅当前单期快照不可按日还原，已披露；覆盖接口尚未部署至隔离/生产；隔离测试 MySQL `aistock-sdd002-auth-test-mysql`（tmpfs）用后停止删除，临时凭据与测试库不进入交付；未 `git commit`。说明与清单 10/11 勾选见 [I批-10-11-回测与模型对照验证](I批-10-11-回测与模型对照验证.md)、[清单](I批-剩余工作与交付验收清单.md)。

## 2026-12-18 凌晨 I批-05～06 新手引导与首页

- **实现**：新增 `frontend/src/components/newUserGuide.ts`（按账号的引导键、关闭/恢复与恢复事件、最近分析路径解析）；重写 `NewUserGuide.vue` 为六步进度引导（偏好/自选/分析/预测/模拟/复盘），以 `Promise.allSettled([getPreferences, listWatchlist, predictionHistory, getSimulationTrades])` 只读判定，`SAVED` 才计偏好完成、仅 `SUCCEEDED` 预测、非 voided 流水与带 `prediction.predictionId` 的流水计复盘，接口失败显示“暂无法确认”并可重试，点击入口不直接标完成、不发起预测/AI/交易；`ReadingTools.vue` 在“使用指南与最近浏览”内新增“重新显示新手引导”按钮（不在首页时跳回）。`NewUserGuide.test.ts` 6 项重写，`MarketHomePage.preferences.test.ts`、`WatchlistCards.test.ts` 各补 1 项。
- **测试**：前端全量 176 文件 851 项通过（10/11 时 846），4 个相关文件 32 项；`vue-tsc --noEmit` 0；`vite build` 成功（16.14s）；日志 `runtime/iso22/i506/frontend-vitest-full.log`、`frontend-tsc.log`、`frontend-build.log`。
- **隔离环境**：仅在 `runtime/iso22/override.yaml` 为 6 个服务注入 `AISTOCK_AUTH_ALLOWED_ORIGINS`（含 25173 来源，通知另注 `AISTOCK_WEB_ALLOWED_ORIGINS`）解决前端经 25173 登录 403；`docker compose ... up -d` 重建（`compose-up.log`），前端部署本次构建产物；源码默认与生产未改。
- **浏览器验收**：修 `runtime/iso22/i506/ui_i506.cjs` 的 `sql()` 为 `execFileSync` 传入 SQL（避免 `execSync` 经 shell 引号冲突），补行情可用性/模型失败分行断言与截图前滚动到自选卡片；`python runtime/iso22/i506/run_i506.py` 输出 `I506_OK checks=13`，`report.json` 与 3 张截图（`guide-6of6-light.png`、`home-longname-hkd-model-failure-light.png`、`home-375-dark-longname-hkd.png`）齐全，页面 error 0，`finally` 清理该账号隔离数据。覆盖引导 0/6→1/6→2/6→3/6→4/6→6/6、关闭持久化与键盘 Enter 恢复、首页自选在预测前、长名称/港元/模型 503、搜索失败提示与重试、375px 深色无溢出与说明折叠展开。
- **边界**：隔离无 RAW 行情与已发布模型，长名称/港元报价以浏览器侧 `route` 替代 summaries 与 `HK00700/realtime`，成功预测与模型失败以替身响应，模拟/复盘流水由隔离库夹具提供并在结束后清理；未调用付费模型、未改生产、未执行 Git 提交。说明 `docs/I批-05-06-新手与首页验证.md`，清单 05～06 勾选。

## 2026-12-18 凌晨 I批-07～09 交易、风险与选股

- **07 模拟交易**：新增 `frontend/src/components/simulationOrderDraft.ts`（`ORDER_FEE_RATES` 固定费率、`maxBuyCapacity` 以限价金额+买入费用≤可用资金二分求最大整手、`buyRatioQuantity`/`sellRatioQuantity` 取整、`availableSellQuantity` 扣未完成卖出冻结）；`SimulationOrderCenter.vue` 股票输入改为名称/代码搜索（220ms 防抖、`searchInstruments` 联想、↑/↓/Enter/Escape、仅接受 SH/SZ 6 位代码、显示已选名称），新增 `order-available`（买入可用资金/扣冻结/该股模拟持仓，卖出可用数量/持仓/卖出冻结）、四个快捷比例（`order-ratio-quarter/third/half/all`、`order-ratio-max` 说明整手与费用上限，只写数量不提交）、费用预览明细（买入限价金额+费用上限=佣金+过户费并预计冻结；卖出成交费用=佣金+印花税+过户费）、未保存草稿（`useUnsavedDraft` 提示、`beforeunload`、路由确认、清空草稿、切账号清理）；`SimBook.vue` 传 `:overview="summary"`。`simulationOrderDraft.test.ts` 3 项、`SimulationOrderCenter.test.ts` 增 4 项（16 项）。
- **08 风险变化**：`PortfolioAnalyticsPanel.vue` 在归因区块前新增“两次估值核对与变化拆分”（`change-check-section`）：币种/日期/持仓版本/行业版本四项预检（行业仅当前快照且缺快照日期标准时“不可归因”，不做“分类调整”归因）；对账通过时价格、数量变化（期间买卖）、资金进出（外部净流入）分开列示并附口径，分类调整固定“不归因”；缺完整估值依据或对账差异≠0 时不输出拆分数值只说明原因；两次完整估值另列持仓数量变化表（期初/期末/变动）。`PortfolioAnalyticsPanel.test.ts` 增 4 项（12 项）。
- **09 选股解释**：后端 `MarketScreen.Hit` 增加 `facts`（仅命中条件输出实际值：rsi14、prevMa5/prevMa20/ma5/ma20、prevDif/prevDea/dif/dea、close/close5Ago、volume/avgVolume5、close/priorHigh20），`MarketScreenTest` 补断言 3 项通过；前端 `MarketScanner.vue` 命中行显示条件、阈值与实际值及行情日期，统计行分开显示命中/不命中/停牌/数据不足/读取失败并注明“参与=命中+不命中”与缺失原因，最近一次扫描的筛选、模型、页码、展开状态与结果按账号存 sessionStorage，命中链接带 `stockRoute(...,fromPath)`，从分析页返回恢复且不重扫。`MarketScanner.test.ts` 增 2 项（8 项）。
- **测试与部署**：前端全量 `npx vitest run` 177 文件 864 项通过（较 05～06 增 13 项，`runtime/iso22/i506/frontend-vitest-full.log`），5 个相关文件定向 66 项，`vue-tsc --noEmit` 0，`vite build` 成功（15.77s）；隔离后端 `mvn -q -Pcli-build -pl stock-market-service -am package -DskipTests` 与前端构建后 `docker compose ... build stock-market-service frontend`、`up -d --no-deps`（日志 `runtime/iso22/j09-*.log`，约 8.7s 注册 Nacos）。
- **浏览器验收**：`python runtime/iso22/j0709/run_j0709.py` 输出 `J0709_OK checks=13`、`cleanup: user data reset after run`（`ui.log`、`report.json`、4 张截图 `simulation-375-dark.png`、`portfolio-change-check-light.png`、`screening-hit-facts-light.png`、`screening-375-dark.png`）。覆盖真实保存初始资金+隔离持仓夹具、联想键盘选中、可用资金 87495.00/持仓 500、最多可买 3300 股与预计冻结 2591.03 元、四档比例只填表、草稿 beforeunload 与路由确认、真实卖出 200 股后可用 300 并冻结 200、375px 深色无溢出；08 开账本+入金+买入后估值接口隔离 503，验无完整依据分支（币种 ok/日期 warn/持仓 warn/行业 unavailable、不输出拆分）；09 真实扫描命中 0 分开统计，命中解释以浏览器侧替身验分开统计与 MA5/MA20 实际值/行情日期，返回后展开/筛选/结果恢复且未重新扫描。
- **边界**：08 带数值的拆分与数量变化、INSUFFICIENT、对账差异非 0 仅由单测替身覆盖（隔离无 RAW 行情，估值保存 503）；09 `facts` 仅部署隔离服务，生产镜像/容器/卷与账号未动；未真机、未执行 Git 提交。说明 `docs/I批-07-09-交易风险选股验证.md`，清单 07～09 勾选。


## 2026-12-18 凌晨 I批-12 AI 引用（模拟响应）

- **新增测试**：`MaasClientTest.truncatedExplanationOutputIsRejectedWithoutKeyLeak`（本地 HttpServer 返回 `finish_reason=length` 未闭合/尾随 JSON → `AI_OUTPUT_INVALID` 且异常不含密钥）；新增 `AiCitationSamplesTest`（包 `portfolioquestion`）用真实 `AnalysisFacts`/`ExplanationFacts`/`PortfolioQuestionFacts`/`ComparisonAiFacts` 与 `ExplanationTemplate`/`PortfolioAnswerTemplate`/`ComparisonAiTemplate` 生成 `runtime/iso22/i12/samples.json`：四类 AI 场景正常渲染文本/事实/上下文 + 失败 `AI_OUTPUT_INVALID`（写 26.8 元、上涨123元、收益12% 等），复盘标注为 `NON_AI` 模板生成。
- **测试结果**：后端 AI 相关 24 个测试类 **106 项**通过（Failures 0/Errors 0/Skipped 0，`runtime/iso22/i12/backend-ai-tests.log`），样本测试 1 项通过（`backend-samples-test.log`）；前端 12 个 AI/复盘相关测试文件 **87 项**通过（`frontend-ai-tests.log`）。
- **核对结论**：错误引用（正文字面量/未知占位符/refs 不匹配/方向交易词/HTML）、截断（未闭合/尾随/重复键/超大响应）、超时（`AI_TIMEOUT` 不重试）、隐藏记录（`hidden=false` 过滤，隐藏预测不能作新分析引用、隐藏只影响列表）、服务关闭（`AI_SERVICE_FROZEN`/`AI_NOT_CONFIGURED` 保留原结果）均有实现与测试；刷新/回放/导出不调用模型，请求只含必要 facts/问题/模型参数，日志与用量仅元数据，切换账号清空上下文由 `AiAssistantPage.test.ts`、`stores/aiContext.test.ts`、`stores/auth.test.ts` 等覆盖；全程未调用付费 MaaS、未动生产、未提交。
- **边界**：`@Tag("mysql")` 的 `ExplanationHttpTest`/`AnalysisHttpTest` 等未重跑；隔离浏览器补充脚本 `runtime/iso22/i12/ui_i12.cjs` + `run_i12.py` 已编写但因本时段 Docker Desktop 服务停止且无权启动未执行（后续 Docker 恢复后可运行验证 `/ai` 上下文显示/清除/切换账号与无 AI 写请求）。说明 `docs/I批-12-AI引用验证.md`，清单 12 勾选。

## 2026-12-18 凌晨 I批-I10 交付资料整理

- 新增 `docs/交付-启动升级回滚与已知限制.md`：启动（日常 `启动系统.cmd`/`start-system.ps1` 不重建；首次 `.env`+`start-local.ps1`；禁止 `down -v`）、升级（四库 UTF-8 无 BOM 备份+SHA-256、镜像切换顺序、Flyway 只追加不改校验/历史、旧 V21 归档+新建+ETL 脚本）、回滚（保留卷、旧镜像兼容新库可启动、不兼容时应用与库成套恢复、先关写入口/开关）、已知限制表（服务器/域名/HTTPS、远端 CI、I4 13～18、真机、真实 AI/邮件、历史行业不可还原、回测偏差、模拟不连券商、模型未胜出基线、审计 trace 索引、隔离环境清理、工作区 47 项未提交、论文暂缓）与交付前清理清单。
- 新增 `docs/交付-演示脚本.md`：按“新手入门→条件选股→五日预测与基线→模拟交易复盘→资产风险→管理员监控”六段给出操作/观察点/静态证据/边界，并声明模拟与替身边界，避免把模拟结果说成真实模型/交易。
- 新增 `docs/交付-核验记录样例.md`：完整记录为 21 账号隔离（隔离真实 HTTP 56 项全过 + 前端 48 项，`runtime/iso22/isolation/report.json`）；部分记录为 12 AI 引用（后端 106 项 + 前端 87 项模拟响应通过，`runtime/iso22/i12/samples.json`，列明 MySQL 集成/隔离浏览器/真实模型未执行）。
- 脱敏截图：从 `runtime/iso22/i506/screenshots` 与 `runtime/iso22/j0709/screenshots` 复制 7 张到 `docs/交付-脱敏截图/`，逐张查看确认仅隔离合成数据、无真实邮箱/姓名/密钥/持仓；`README.md` 增加交付资料入口。论文未改，未提交。

## 2026-12-18 凌晨 I批-24 冻结候选版本本地预检（未提交/未冻结）

- 版本：分支 `codex/i-batch-20261217`，HEAD `ce115f2`，无远端；工作区 52 项（29 modified + 23 untracked）未提交；依赖清单 `backend/pom.xml`、`frontend/package.json`/`pnpm-lock.yaml` 未变；`.security/` 已加入 `.gitignore`。扫描 52 个改动/新增文本文件无私钥/`sk-`/AWS 等模式，邮箱仅合成 `test@example.com`；新增 9 个源码/测试与文档/7 张脱敏截图；无构建产物与 `runtime/` 入库。
- 本地验证通过：后端全模块非 MySQL `mvn -B -f backend/pom.xml test` **1125 项，0 失败 0 错误 1 跳过**（`PublicContextTest.live`，`runtime/iso22/i24/backend-full-tests.log`）；候选工作区干净副本（`git ls-files -co --exclude-standard` 复制 1619 个 backend 文件、无 target）`mvn -Pcli-build package -DskipTests` BUILD SUCCESS；前端 `vue-tsc` 0、`vite build` 14.91s、vitest 177 文件 864 项；Python `unittest tests.test_futu_hk_daily` 2 项通过、升级脚本 `--help`/`py_compile` 通过。
- 未执行/跳过：本时段 `com.docker.service` 停止且无权启动 → MySQL 集成测试、镜像摘要比对、隔离同版 40 项回归与 `runtime/iso22/i12/ui_i12.cjs` 浏览器脚本未执行；当前 shell 无 `pnpm` 未重做干净前端安装（依赖清单未变）；无远端 CI。候选版本**未冻结、未 commit、未推送**，待用户审阅提交并决定冻结。
- 报告 `docs/I批-24-本地预检报告.md`，清单 24 保持未勾选并附加预检说明。

## 2026-12-18 凌晨 同版 40 项回归阻塞说明

- Docker Desktop 服务（`com.docker.service`）停止且当前会话无权启动，Docker API 不可用；未能在同一候选版本重跑 40 项浏览器回归，清单“同版 40 项回归”保持未勾选（已在清单与 `docs/I批-I8-40项验收记录.md` 追加 2026-12-18 补记与待重跑重点）。
- 待 Docker 恢复后可运行隔离脚本：`isolation_check.py`、`i506/run_i506.py`、`j0709/run_j0709.py`、`i12/run_i12.py`；G/H 批原脚本需适配隔离地址与账号后再跑。

## 2026-12-18 原业务 Docker 恢复与验收

- 按本轮授权恢复 aistock-sdd001。原 MySQL 与 Nacos 健康，调度、算法、预测、通知、网关启动，用户、行情、前端更新到 batch-dec18prod-20261218。配置检查未发现环境变量差异。15173 和 18080～18085 返回 200，未登录读取成绩单返回 401。
- I4 专用普通账号 d372df26-8bab-4fbe-b2ba-daca558e4d99 通过正常登录、个人中心、成绩单、自选、模拟资金、模拟委托、复盘订阅与退出流程。该账号为保留观察样本而建立，订阅 mail=0。两笔中信证券买入限价为 35.00 和 20.00 元，各 100 股，冻结分别为 350504 和 200502 分，均为 PENDING/WAITING_CALENDAR。目标日由系统下一交易日确认，成交与冻结释放待真实日线核对。订阅已保存，检查时尚未生成日报。
- 原业务历史查询发现 12 月 17 日 51 条预测核验 SOURCE_TIMEOUT。恢复后检查尚无 12 月 18 日核验任务记录，健康接口不可用来推断外部行情已恢复。技术订阅当前一条，最近结果 FAILED，尚无触发样本可复算。
- 本轮原业务端已验证登录、成绩单与模拟委托提交。仍待自然结算、技术预警触发、连续快照、完整周、真实邮件及付费用量对账。未编辑已有用户数据，也未重跑旧失败请求。隔离证据见 [40 项隔离回归](I批-I8-20261218隔离回归.md)。

## 2026-12-18 预测核验行情复验

- 采集器恢复后单条核验先返回 SOURCE_BUSY，空闲后快速返回 SOURCE_INVALID。定位到历史核验复用了新预测采集器，而新预测要求截止日后已知五个交易日。新增历史核验证据入口，只读取并校验到核验截止日，仍要求日历连续和 RAW 行情与既有快照一致。未提高等待时间或放开并发。12 月 17 日的 51 条 SOURCE_TIMEOUT 未逐笔重跑，无法据此断定全部同源。
- 原业务算法和行情已更新，保留原配置。Java 行情专项 5 项通过。宿主 pytest 因缺 httpx2 未运行全套，在算法容器实际执行了预测配对和历史核验截止日的两项测试。
- 使用贵州茅台 12 月 11 日预测快照，专用账号走真实行情核验，保存一个版本，登录后通过历史列表与详情接口取回 3 个核验点和 PARTIAL 状态。临时账号及复制的预测已清理。原记录 7cc87dab-0ad1-4215-982b-dad162466537 随后独立核验成功，版本 0d04ca4a-c5ee-4d29-a0eb-6b49bc5521b1 为当前版本，截止 12 月 16 日，部分核验 3/5。原预测值保留。
- I4 复查时专用账号两笔订单均 WAITING_CALENDAR，当日技术信号和该账号日报均未生成。已有订阅保持启用且邮件关闭。须等到收盘复盘窗口、下一交易日及完整周才能继续自然场景验收。
