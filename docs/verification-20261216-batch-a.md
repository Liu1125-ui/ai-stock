# 2026-12-16 A 批模拟账户与预测复盘验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》A 批完成了 **07 模拟资金账户（独立入口回归）**、**10 模拟交易复盘**、**30 预测表现统计差额**、**31 历史预测回放** 的源码、迁移、测试与本机 Docker 部署；07 已做真实浏览器入口、跨入口数据一致性、账号隔离与键盘检查，07 可按本轮验收勾选。10、30、31 已通过单元/组件测试（失败用例使用明确标注的测试夹具）和隔离 MySQL 测试；**本结论形成时 5/5 与部分核验记录的真实浏览器验收尚未执行，当时不勾选任何一项**。后续追加验收见本文第九节：30、31 已用本人真实记录完成浏览器验收并在 40 项清单中勾选；仅 10 仍不勾选，保留“同一临时账号的 5/5 与部分核验记录在浏览器完成提交、刷新、回看”的待办。本轮未修改论文正文，论文已实现范围同步保留待办。

## 一、范围与规则

- 模拟流水关联可选预测：只保存预测编号与个人理由（必填、去首尾空白、最多 200 码点、拒绝控制字符）；原点日、模型版本与登记时间由服务端回填，客户端伪造这些字段返回 400。旧流水、旧格式归档允许无关联。
- 权限与一致性由用户服务调用预测服务只读内部接口核验：记录必须属于当前用户（跨账号或不存在统一 422 `SIMULATION_PREDICTION_INVALID`）、成功预测且快照完整、未隐藏、股票一致、预测创建日与原点日（上海时区）不晚于成交日；隐藏/不完整/股票不一致/晚于成交分别返回 422 专用错误码；预测服务不可用、令牌缺失或返回异常返回 503 `PREDICTION_SERVICE_UNAVAILABLE` 或门禁 503，均不落库。幂等重放（相同 `requestId` 与数据）不再次访问预测服务；相同 `requestId` 不同数据为 409 `REVISION_CONFLICT`；过期 `expectedRows` 为 409。
- 账本/复盘口径：同一预测编号的多笔有效流水合并计算模拟盈亏；模型误差与价格不变基线误差只比较同一批同时具备两种误差的已核验日期；未核验不估算盈亏，显示 5 日核验进度；登记日晚于首个目标交易日时页面明确标注“事后补记预测关联，不构成事前预测决策”，成交日早于登记日标注补记成交。
- 独立入口：新增 `/simulation`（导航“模拟账户”），复用 `SimBook`、现有账户/流水/归档接口与持仓页入口，独立入口默认展开账本；两入口同一账号数据一致，切换账号不保留上一账号视图。
- 历史回放：只列本人未隐藏、五日预测且已核验的记录；支持暂停/继续、上一步、重播，逐步揭示原点、参考价、实际价、误差与基线误差；停牌/行情缺失/日历变更留空并注明，未揭示步骤不进入 DOM 和图表；仅只读已有接口，不新建预测或核验。

## 二、代码与数据变更

- 用户服务：V14 `simulation_trade_prediction_link.sql` 新增五个可空列与 `ck_sim_trade_prediction`；`PersonalStorage` 保存/读取/幂等比较预测引用，归档快照保留引用；`SimulationPredictionGate` 与 `PredictionReferenceClient`（Feign，独立 `contextId`，令牌 `SERVICE_TOKEN`，地址 `PREDICTION_SERVICE_URL`）；`application.yml` 增加预测服务超时与地址。
- 预测服务：`InternalPredictionReferenceController` 与 `ForecastRepository.findOwnedForReference` 提供只读内部核验接口，不写 `forecast_user_guard`、不触发推理；`ModelRequestFilter` 令牌校验不变。
- 前端：`SimBook` 增加 `initialOpen`（持仓页默认折叠不变）；新增 `/simulation` 页面（账本/复盘页签）、`SimulationReview.vue`、`RecordPredictionTrade.vue`、`predictionReview.ts`；预测详情成功记录增加“记录模拟交易”；`PredictionScorecard` 增加有效样本数与 T+1..T+5 分项、分页失败“统计不完整”提示；新增 `PredictionReplay.vue` 并在预测历史页渲染。
- 配置：`deploy/compose.yaml` 用户服务增加 `PREDICTION_SERVICE_URL=http://stock-prediction-service:8080`。相关 README 已同步用户服务、迁移、预测服务 forecast、模拟页面、预测页面、预测历史页面与 API 契约。

## 三、迁移验证

在独立一次性 MySQL 8.0 测试容器（127.0.0.1:13316，库 `stock_user_test`，验收后已删除）中执行：

- 空库初始化：Flyway 从空 schema 应用 V1–V14 成功。
- 旧库升级：`SimulationPredictionUpgradeMysqlTest` 先清理并迁移到 V13，写入旧格式流水（无预测列），再迁移到最新版本，Flyway 只应用 1 个迁移（V14），旧流水五行预测列保持 NULL，检查约束存在且拒绝只填部分预测列。
- 重复启动：迁移到 V14 后再次执行 `migrate()` 返回 `migrationsExecuted=0`，日志为“Schema is up to date. No migration necessary”，旧流水保留。
- 关联功能 MySQL 测试：`PersonalStoragePredictionMysqlTest`（3 项）与既有 `PersonalStorageMysqlTest` 通过，覆盖关联保存、幂等重放不二次调用、同请求不同数据/过期版本 409、跨账号与股票不一致不写入、上游不可用 503 不写入且无关联流水可保存、归档保留引用及旧归档可读。

## 四、测试与构建

- 后端非 MySQL 测试：`mvn -q -pl stock-user-service,stock-prediction-service -am test` 通过；`stock-user-service` 187 项、`stock-prediction-service` 199 项，0 失败 0 错误 0 跳过。日志：`runtime/batch-a/backend-test.log`。覆盖预测门禁 8 项、内部接口权限/参数/隐藏与坏快照 6 项、账本预测字段与序列化等。
- 前端全量：`npx vitest run` 128 个文件 557 项通过；`npm run build`（含 `vue-tsc --noEmit`）通过。日志：`runtime/batch-a/frontend-vitest.log`。
- 新增前端测试覆盖复盘分组/误差比较/盈亏/时点标注、记录模态的校验与重试、复盘页预测/核验独立失败重试与隐藏、独立入口与账号切换、成绩单分项与分页失败、历史回放逐步揭示（断言未揭示实际值不在 DOM 中）。
- 类型检查修正：成绩单测试中误用 `date` 字段（应为 `targetDate`），已修正后重新构建通过。

## 五、部署、备份与回滚

部署前后数据与配置清单保存在 `runtime/batch-a/backup/before-state.json`、`after-state.json`；脚本与日志在 `runtime/batch-a/`。

- 备份：`before_stock_user.sql`（52,915 字节，SHA-256 `376ea99d…e567f7b3`，部署前 V13、2 个账号、模拟表 0 行）与 `before_stock_prediction.sql`（2,067,391 字节，SHA-256 `25451a7b…e89670`，V25、21 条预测、80 条核验版本）。
- 旧镜像：预测 `aistock/stock-prediction-service:migration1216`（abebcf9b0324）、用户 `aistock/stock-user-service:sim2-20261216`（1a87b1e4eaa2）、前端 `aistock/frontend:sim2-20261216`（57d45fc42204）。旧镜像标签保留在本机 Docker。
- 新镜像与运行版本：预测 `batch-a-20261216`（8f636f5ba76c）、用户 `batch-a-20261216`（60f2705f3492）、前端 `batch-a-20261216`（2ea66c1e33a4）。容器按预测→用户→前端重建，网关/行情/通知/调度/算法/MySQL/Nacos 未替换。
- 部署后状态：用户库迁移 V14（5 个预测列），预测库保持 V25；账号仍 2 个，模拟账户/流水/归档仍 0 行，预测 21 条、核验 80 条，与部署前一致；10 个生产容器运行。
- 真实联通：内部引用接口带服务令牌与本人预测返回 200（11 个字段、5 个目标点），无令牌 401，他人用户编号 404，非法预测编号 400；未登录访问模拟流水 401；前端 `/login` 与 `/simulation` 返回 200 HTML。
- 部署中发现并修复两处问题：其一是 `SimulationPredictionGate` 有两个构造器但公开构造器缺少 `@Autowired`，首次启动用户服务在 Bean 创建阶段失败；补充注解后重新打包镜像并从原 `sim2-20261216` 基础镜像重建，用户服务健康启动并完成 V14。其二是浏览器验收发现独立入口的“模拟买卖与盈亏复盘”沿用持仓页折叠状态、首屏看不到账户；为 `SimBook` 增加 `initialOpen` 并在独立入口传 `true`，补测试后重建前端镜像并重跑验收。
- 回滚步骤（未演练）：保留 `runtime/batch-a/<service>/previous.txt` 与旧 override；按前端→用户→预测恢复旧镜像标签并重建对应容器，不执行 `down -v`、不删除数据卷。预测与前端无不可逆结构变更，直接回滚镜像即可；用户旧镜像因 Flyway 未来迁移校验会拒绝启动，回滚前需用 `before_stock_user.sql` 恢复部署前用户库（当前生产模拟表为空，回滚成本低，但会丢失部署后任何新写入的数据）；不要手工删除 V14 列或迁移记录。

## 六、真实浏览器验收（空数据/入口场景）

脚本 `runtime/batch-a/acceptance/ui_acceptance.cjs`（Playwright + Edge，headless；临时账号验收后已删除，密码不写入文档/脚本），日志 `ui_acceptance.log`，截图在 `acceptance/screenshots/`：

- 桌面 1360px 浅色：登录→`/simulation` 独立入口和导航可见；设置初始资金 100000.00 元→`/portfolio` 同一账号看到同一数值→返回独立入口仍一致；刷新保留页签；键盘聚焦复盘页签按 Enter 可切换并进入空态。
- 第二临时账号在独立浏览器上下文登录：独立入口初始资金显示“未设置”、无流水，复盘为空，与第一账号隔离。
- 375px 模拟视口（非真实手机）：账本与复盘两个页签均无横向溢出（`scrollWidth - innerWidth <= 1`），截图留存。
- 深色模式：通过页面“深色模式”复选框切换（本系统深色模式由 `html.dark` 类控制，不跟随系统 `prefers-color-scheme`），验证 `html.dark` 与深色背景生效并截图。
- 已查看四张截图（desktop-review-empty、mobile-375-book、mobile-375-review、dark-review-empty），布局与对比度正常。
- 未覆盖：完整“预测详情→记录模拟交易→复盘定位→5/5 与部分核验显示→历史回放”的真实浏览器流程，未取得属于临时账号的真实已核验预测；该部分目前由组件/单元测试夹具（明确标注的测试数据）覆盖，真实数据浏览器验收保留待办。

## 七、清理与边界

- 临时账号两个及关联行已删除，复查 `user_account` 恢复 2 个、临时账号 0、模拟流水/账户 0；隔离测试 MySQL 容器 `aistock-batch-a-test-mysql` 已移除；临时密码哈希文件已删除。
- 本轮未更改 13 项正式业务、两角色、五业务服务与跨服务 REF 边界；不自动交易、不自动发起预测或 AI 调用、不跨库联表；预测服务不可用时不保存带关联的新流水并提示重试，已有无关联流水不受影响。
- 未执行：真实数据 5/5 与部分核验浏览器验收、完整回滚演练、正式公网发布、远程 Git/CI、论文正文同步。

## 八、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-simulation-prediction-review.md`；升级前脱敏盘点：`docs/verification-20261216-batch-a-baseline.md`。
- 部署：`runtime/batch-a/backup.py`、`build.py`、`deploy.py`、`deploy.log`、`verify_runtime.py`、`verify_runtime.log`、`backup/`、`after-state.json`。
- 测试：`runtime/batch-a/backend-test.log`、`runtime/batch-a/frontend-vitest.log`；测试类 `SimulationPredictionGateTest`、`PersonalStoragePredictionTest`、`PersonalStorageControllerTest`、`PersonalStoragePredictionMysqlTest`、`SimulationPredictionUpgradeMysqlTest`、`InternalPredictionReferenceControllerTest`；前端 `predictionReview.test.ts`、`RecordPredictionTrade.test.ts`、`SimulationReview.test.ts`、`SimulationPage.test.ts`、`PredictionReplay.test.ts`、`scorecard.test.ts`、`PredictionScorecard.test.ts`、`PredictionResult.test.ts`。
- 浏览器验收：`runtime/batch-a/acceptance/ui_acceptance.cjs`、`ui_acceptance.log`、`screenshots/`。

## 九、2026-12-16 本机登录账号追加验收

- 第 30 项通过。近 90 天可见 20 条记录，45 个有效预测点，分项 10、9、9、9、8，与 8 条完整和各一条 4/5、1/5 的分布一致。模型平均误差 2.82%，不变价 2.74%，方向命中 16/45。恒瑞医药筛选为 6 点，近 30 天为 1 点，切换至无匹配模型时 0 点无均值。
- 第 31 项通过。中信证券 5/5 从原点逐日揭示，上一步回到 4/5，重播、暂停回到 0/5。末日参考价 25.404244 减实际价 26.190000 对应 -0.785756。招商银行 4/5、恒瑞医药 1/5 的缺失日实际价及误差均为空。播放进度与已核验数分别读取。
- 第 10 项部分通过。中信证券、恒瑞医药的真实详情均能打开模拟表单，股票、预测编号、原点和版本对应。两次均取消，未写本人账本。组件和数据库分别验证提交与读取，尚未用同一真实记录在浏览器确认保存、刷新及回看，保留待办。
- 前端 7 文件 33 项通过。临时 MySQL 首轮关联测试 3 项通过，旧升级测试因新增 V15 多执行一项而失败。调整为核对首项 V14 以及实际待执行数量，保留旧数据、约束和重复启动断言。 重跑 4 项全部通过，临时库已随容器清理。

## 十、2026-12-17 第 10 项真实账号浏览器验收

- 使用本机既有管理员账号的真实已核验预测：8 条 5/5 完整、2 条部分核验（4/5 与 1/5），满足“同一账号真实 5/5 与部分核验”的样本要求；未改写既有预测、核验或账号数据。验收脚本 `runtime/item10/run_item10.py`、`ui_item10.cjs`，日志/报告 `runtime/item10/run-report.json`、`ui-report.json`，截图 `item10-full-review.png`、`item10-partial-review.png`、`item10-review-375.png`。
- 过程：临时替换该账号密码哈希登录（保留原会话与哈希，验收后原样恢复并删除本次新增会话）→ `/simulation` 设置初始资金 100000.00 元→真实 5/5 预测 SH600030 详情“记录模拟交易”（成交日 2026-12-16、100 股、25.00 元、费用 5.00 元，个人理由必填）→ 自动进入 `/simulation?tab=review&predictionId=…`；再对真实 4/5 部分核验预测 SH600036 记录 100 股、42.20 元、费用 5.00 元。
- 观察：5/5 记录显示模型平均误差 1.81%、价格不变基线 1.95%、模拟盈亏 +114.00 元、进度“已核验 5/5 个交易日，核验完成”；4/5 记录显示模型 0.52%、基线 0.36%、模拟盈亏 -7.00 元、进度“已核验 4/5 个交易日，剩余 1 天暂不计入模型误差与模拟盈亏”；两条均按预测编号分组，均显示“事后补记预测关联，不构成事前预测决策”标注（登记日 2026-12-17 晚于首个目标日，成交日 2026-12-16 为最近已发布 RAW 日线日；未把补记写成事前决策）。375px 视口复盘页横向溢出 0px。
- 清理：脚本 finally 恢复原密码哈希（校验 `hashRestored=true`）、删除本次登录新增会话 1 条、删除本次管理员模拟账户/流水（复查 5 张模拟表均为 0 行）、删除本次产生的管理员审计行并恢复 `last_active_at`；管理员登录会话由 57 条恢复为 57 条，账号总数仍 2 个；验收用临时密码哈希备份文件已删除，未写入文档。**第 10 项现可勾选**；A 批未覆盖的真实样本浏览器验收已补齐。未执行真实手机与完整回滚演练等既有边界不变。
