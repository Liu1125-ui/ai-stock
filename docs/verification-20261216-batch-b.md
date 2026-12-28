# 2026-12-16 B 批模拟委托与订单中心验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》B 批完成了 **08 模拟买卖｜新增委托** 与 **09 委托订单中心** 的规格、源码、V15 迁移、网关精确路由、前后端测试、本机 Docker 部署与真实浏览器验收。08、09 已通过真实浏览器走查与隔离 MySQL 测试，本轮可按验收勾选；真实行情结算路径使用 **明确标注的夹具委托 + 真实行情服务** 验收，不写成自然到期订单的长期观察结果。论文正文未改动，已实现范围同步列入待办。

## 一、范围与口径

- **两种入口明确区分**：手工“添加模拟流水”仍由本人填写日期、成交价、费用，用于补记成交；订单中心“提交模拟委托”只填写方向、数量、限价，由服务端模拟成交并写入同一模拟账本，不连接券商、不自动交易、不修改真实持仓。
- **委托标的与数量**：只接受 `SH/SZ` 加 6 位数字代码；买入数量须为 100 股整数倍，卖出可为任意正整数（含零股）；限价与费用按整数分计算。未完成委托（`PENDING`/`NEEDS_REVIEW`）每账号最多 50 笔；账号流水 + 未完成委托 + 1 不超过 300 条。
- **交易日与目标日**：提交日按上海时区记录；目标交易日在结算时经行情服务内部交易日历 `GET /internal/v1/market/calendar`（`X-Service-Token`，不猜工作日、失败关闭）解析为提交日后的首个 `open=true` 交易日，提交时不解析（`target_date=NULL`）。
- **结算判定**：目标日未到保持待处理；目标日当日行情未发布保持 `WAITING_DATA`；晚于目标日仍缺行情转待核对 `DATA_MISSING`；停牌 `EXPIRED/SUSPENDED`；开盘价缺失或异常转 `PRICE_INVALID`；行情服务不可用转 `NEEDS_REVIEW/MARKET_UNAVAILABLE`，恢复后重试，不使用旧价格。买入 `open <= limit`、卖出 `open >= limit` 才成交，否则 `EXPIRED/LIMIT_NOT_MET`；成交价为目标日 RAW 开盘价四舍五入到分。
- **冻结与资产口径**：买入提交冻结 `限价金额 + 费用上限`（费用上限按佣金万分之 2.5 最低 5 元、卖出印花税万分之 5、过户费万分之 0.1，各分项取整到分相加）；卖出冻结可卖股数。成交在同一事务内写入 `simulation_trade`、更新持仓计算依据并释放冻结，按实际开盘价与实际费用扣减；撤销立即释放。模拟现金 = 可用现金（已扣除未完成买入委托冻结）；总资产 = 可用现金 + 冻结资金 + 持仓市值，冻结资金只计一次。
- **幂等与并发**：委托号由客户端生成，断网/结果未知重试复用原委托号；同账号同号同内容返回原委托（不重复冻结、不重复成交），同号不同内容或占用他人委托号返回 409 `REQUEST_CONFLICT`。提交、撤销、结算均锁用户账户行；撤销与结算并发只有一个生效。成交生成的流水 `request_id=orderId`、备注含“模拟委托成交”，不可手工作废；撤销已成交/已失效返回 409，已撤销重复撤销幂等返回。
- **开关与异常**：`aistock.simulation.orders.enabled`（`SIMULATION_ORDERS_ENABLED`，默认 `true`）关闭时拒绝新委托与结算、允许查询/撤销/原委托号重放；`settle-enabled` 控制结算；`auto-settle-enabled` 控制定时任务；关闭或暂停返回 503 `SIMULATION_ORDER_DISABLED`。定时结算与手工“检查到期委托”共用同一用户级事务；单用户异常记日志不中断其他用户。
- **手工账本守卫**：存在未完成委托时禁止修改/清除初始资金、作废被成交委托引用或导致冻结不足的流水、手工补记晚于冻结截止日的流水、归档重置、CSV 导入；手工补记买入后余额不得低于冻结资金，卖出须扣除已冻结股份。无未完成委托时保留原手工账本全部行为。

## 二、代码与数据变更

- **规格**：`docs/superpowers/specs/2026-12-16-simulation-orders.md`。
- **用户服务（V15）**：新增 `V15__simulation_order.sql` 建 `simulation_order` 表与 6 个检查约束、用户/到期索引、账户外键；新增 `SimulationOrderFee`、`MarketCalendarClient`、`SimulationTradingCalendar`、`SimulationOrderMarket`、`SimulationOrders`、`SimulationOrderController`、`SimulationOrderSettlementJob`；`PersonalStorage` 账户响应增加 `frozenCashFen`/`openOrderCount`，并接入资金/股份冻结与账本守卫；`application.yml` 增加订单开关与轮询配置；测试夹具清理表加入 `simulation_order`。
- **网关（B 批补齐）**：真实联通检查发现网关白名单未包含新路由，订单接口经网关返回 404；随后在 `ProxyHeaderPolicy` 精确放行 `GET/POST /api/v1/users/me/simulation-orders` 与 `POST .../cancel`、`POST .../settle`，禁止其他方法及额外子路径；`UserApiProxyController` 保留受控 503 `SIMULATION_ORDER_DISABLED`，不伪装成账号服务不可用；补网关路由与 503 测试后重建部署。
- **前端**：`api/simulation.ts` 增加委托类型与列表/提交/撤销/结算 API；`simulationReview.ts` 总览按冻结资金计算可用现金和总资产，卖出预检扣除冻结股数；新增 `SimulationOrderCenter.vue`（委托表单、预估冻结/费用、状态与原因、成交流水关联、撤销、检查到期委托、原委托号重试）并接入 `SimBook.vue`；总览新增冻结资金指标与口径说明，手工表单增加冻结守卫，新手引导补充补记成交与模拟委托区别、冻结、守卫、异常与重试说明。
- **部署配置**：`deploy/compose.yaml` 未改必填环境；新增开关均有默认值，旧部署可启动。相关 README 已同步 watchlist、迁移、simulation 页面、API 契约、用户服务、网关与部署说明。

## 三、迁移验证

在独立一次性 MySQL 8.0 测试容器（`127.0.0.1:13316`，库 `stock_user_test`，验收后已删除）中执行，日志 `runtime/batch-b/mysql-test.log`：

- **空库初始化**：`PersonalStorageMysqlTest` 等夹具从空 schema 迁移至最新，Flyway 应用 V1–V15；当前版本为 15。
- **旧库升级**：`SimulationOrderUpgradeMysqlTest` 清理并迁移到 V14，写入旧账号/账户/流水，再迁移到最新，Flyway 只应用 1 个迁移（V15），旧数据保留，6 个检查约束存在且拒绝无冻结买入与缺少成交字段的 `FILLED` 行，合法 `PENDING` 行可写。
- **重复启动**：迁移到 V15 后再次 `migrate()` 返回 0，日志为“Schema is up to date. No migration necessary”，旧数据与行数保留。
- **隔离 MySQL 测试合计 21 项通过**：`PersonalStorageMysqlTest` 10、`PersonalStoragePredictionMysqlTest` 3、`SimulationOrdersMysqlTest` 6、`SimulationOrderUpgradeMysqlTest` 1、`SimulationPredictionUpgradeMysqlTest` 1；覆盖买入冻结/幂等/同号不同数据/可用现金不足/整手/无持仓或超卖、跨账号隔离、未设初始资金、开关暂停与撤销、卖出冻结与零股、手工侵占/更晚日期/作废/重置守卫、实际开盘价成交与备注、限价未满足/停牌失效、日历未覆盖→未发布→缺行情→行情不可用→恢复成交一次、待核对撤销、并发撤销与结算、双结算并发只成交一次、重复调度不重复成交、旧库升级与检查约束。

## 四、测试与构建

- **后端用户服务非 MySQL 全量**：`mvn -f backend/pom.xml -pl stock-user-service -am test` 通过；`stock-common` 67 项、`stock-user-service` 86 项，0 失败 0 错误 0 跳过。日志 `runtime/batch-b/backend-test.log`。
- **后端网关全量**：`mvn -f backend/pom.xml -pl stock-gateway -am test` 通过；`stock-common` 67 项、`stock-gateway` 110 项，0 失败 0 错误 0 跳过（含新增委托精确路由与 503 保留测试）。日志 `runtime/batch-b/gateway-test.log`。
- **前端全量**：`npx vitest run` 129 个文件 575 项通过；`npm run build`（含 `vue-tsc --noEmit`）通过。日志 `runtime/batch-b/frontend-vitest.log`、`runtime/batch-b/frontend-build.log`。
- **新增前端测试**：`SimulationOrderCenter.test.ts` 11 项（列表与生命周期、失败重试、表单校验、买入预估冻结与提交、零股卖出费用、原委托号复用与确定失败清空、撤销确认与冲突、检查到期委托、切换账号重置）、`SimulationReview.test.ts` 增冻结口径与冻结卖出预检、`SimBook.test.ts` 增冻结总览、手工守卫、订单中心联动与指南更新、`api/simulation.test.ts` 增委托路由。
- **新增后端测试**：`SimulationOrderFeeTest` 5、`SimulationTradingCalendarTest` 5、`SimulationOrderMarketTest` 4、`SimulationOrderControllerTest` 4、`SimulationOrdersMysqlTest` 6、`SimulationOrderUpgradeMysqlTest` 1；网关 `UserApiProxyControllerTest` 增 2 项。
- **类型/构建修正**：前端订单表单客户端校验错误不再被通用网络错误分支追加“结果未知”；Nginx 静态构建仍生成 `SimBook-Bd40ppn6.js` 等产物。后端打包生成用户服务与网关可执行 JAR，用于镜像覆盖。

## 五、部署、备份与回滚

部署前后状态保存在 `runtime/batch-b/backup/before-state.json`、`runtime/batch-b/after-state.json`；脚本与日志在 `runtime/batch-b/`。

- **部署前备份**：`before_stock_user.sql`（54,113 字节，SHA-256 `3d902ee9d523b89c94e7342046730d5f5e69158f363793e4b86b445c98acb80f`，V14，账号 2 个，模拟账户/流水/归档/订单均 0 行且 `simulation_order` 表不存在）；`before_stock_prediction.sql`（2,067,391 字节，SHA-256 `17fbb8de83f4107cf5e5bc44c206686be4e24905fbc6e8dded31647fb6587346`，V25、21 条预测、80 条核验版本）。
- **旧镜像**：用户 `aistock/stock-user-service:batch-a-20261216`（`60f2705f3492`）、前端 `aistock/frontend:batch-a-20261216`（`2ea66c1e33a4`）、网关 `aistock/stock-gateway:sim2-20261216`（`f7fcbe5a8c19`）。旧镜像标签保留在本机 Docker。
- **新镜像与运行版本**：用户 `batch-b-20261216`（`f8a741cb946c`）、前端 `batch-b-20261216`（`be1af4247a0a`）、网关 `batch-b-20261216`（`5b7095b1e403`）。容器按用户→前端部署后，发现网关 404 问题，补网关路由后单独重建网关；预测、行情、通知、调度、算法、MySQL、Nacos 未替换。
- **部署后状态**：用户库从 V14 应用 V15（`simulation_order` 表存在、6 个 CHECK、0 行）；预测库保持 V25；账号仍 2 个，模拟账户/流水/归档/订单均 0 行，预测 21 条、核验 80 条，与部署前一致；10 个生产容器运行。网关未登录 `GET /api/v1/users/me/simulation-orders` 返回 401（修复前为 404），`POST` 缺来源返回受控 403；内部日历带令牌 200 `OK`、无令牌 401，内部 `raw-daily` 200 `OK`；前端 `/login`、`/simulation` 返回 HTML。
- **回滚步骤（未演练）**：保留 `runtime/batch-b/<service>/previous.txt` 与 `override.yaml`。推荐顺序：先回滚前端到 `batch-a-20261216`，再回滚网关到 `sim2-20261216`，最后回滚用户服务；用户旧镜像会因 Flyway V15 未来迁移校验拒绝启动，启动前须先用 `runtime/batch-b/backup/before_stock_user.sql` 恢复部署前用户库（会丢失部署后写入，当前生产模拟订单/流水为空，回滚成本低）。不要执行 `down -v`、不要删除数据卷、不要手工删除 V15 表或迁移记录。预测库无结构变更，备份仅作保全。

## 六、真实浏览器验收

脚本 `runtime/batch-b/acceptance/ui_acceptance.cjs`（Playwright + Edge，headless），临时账号由 `runtime/batch-b/acceptance/accounts.py` 创建并在验收后清理，密码不写入文档/脚本/日志；报告 `acceptance/ui-report.json`、日志 `acceptance/ui_acceptance.log`，截图在 `acceptance/screenshots/`：

- 桌面 1360px 浅色：登录后 `/simulation` 出现“模拟委托与订单中心”；买入 150 股被前端拦截；提交 `SH600030` 买入 100 股限价 25.50 元，预估冻结 2555.03 元；模拟首次网络中断后重试，断言多次 POST 复用同一委托号且最终仅 1 条订单；订单显示待处理、目标交易日待交易日历确认、冻结 2555.03 元；总览显示冻结资金 2555.03、可用现金 97444.97、总资产 100000.00、收益率 0.00%。
- 冻结守卫与键盘：存在买入冻结时手工补记 100 股 × 999.00 元被拦截并提示冻结金额；键盘聚焦“检查到期委托”按 Enter 执行成功；键盘聚焦撤销按钮按 Enter 并确认，状态变已撤销、冻结释放、现金恢复 100000.00。
- 真实行情结算（夹具标注）：向临时账号插入两笔到期日 2026-12-15 的待处理夹具委托（提交日 2026-12-14，页面与文档均标注验收夹具，非自然到期订单），由生产行情服务真实 `raw-daily` 读取 `SH600030` 2026-12-15 开盘价 25.29 元：限价 25.50 元买入成交，成交流水 #1、成交价 25.29、费用 5.03，流水备注含“模拟委托成交”；限价 25.00 元买单因开盘价高于限价失效并释放冻结；两笔冻结 5060.06 元归零。该路径验证真实行情、真实网关、真实数据库事务与页面展示，不宣称为自然待处理订单跨日观察。
- 卖出冻结：基于上一步真实持仓提交卖出 100 股限价 30.00 元委托，订单显示冻结 100 股可卖股份；手工卖出 100 股被前端以“卖出超过未冻结可卖数量 / 已冻结 100 股”拦截；撤销卖出委托后释放。
- 账号隔离：第二临时账号登录 `/simulation` 初始资金未设置、委托 0 条（显示空态）、流水 0 条，看不到第一账号数据。
- 375px 模拟视口：订单中心与订单卡片无横向溢出（`scrollWidth - innerWidth <= 1`），截图留存；非真实手机。
- 深色模式：通过页面“深色模式”复选框切换 `html.dark`，背景与订单中心徽标/文字正常，截图留存。
- 已查看 5 张截图（desktop-order-pending、desktop-order-cancelled、desktop-order-settled、mobile-375-order-center、dark-order-center），页面布局、状态徽标与冻结/成交信息正常。
- 未覆盖：新提交委托在自然次日由交易日历刷新后自动/手工结算的全流程（当前生产日历 head 仅覆盖至 2026-12-16，提交日无法解析下一交易日；该逻辑由隔离 MySQL 测试与真实行情夹具结算覆盖）；真实手机与完整回滚演练未执行。

## 七、清理与边界

- 临时账号两个及关联行（登录会话、模拟委托/流水/账户等）已清理；复查 `user_account` 恢复 2 个、临时账号 0、`simulation_order`/`simulation_trade`/`simulation_account`/`simulation_archive` 均 0 行、无孤立登录会话；隔离测试容器 `aistock-batch-b-test-mysql` 已移除；未保留临时密码文件。
- 本轮未更改既定 13 项正式业务边界、账号角色、五业务服务边界；不连接券商、不自动交易、不修改真实持仓，不自动调用 AI 或发起预测；不跨库联表。
- 未执行：自然次日订单结算浏览器观察、完整回滚演练、正式公网发布、远程 Git/CI、论文正文/答辩材料同步。验收后未执行 `git commit`。

## 八、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-simulation-orders.md`；计划：`docs/股票系统40项功能盘点与迭代计划.md`。
- 迁移与测试：`runtime/batch-b/mysql-test.log`、`backend-test.log`、`gateway-test.log`、`frontend-vitest.log`、`frontend-build.log`；测试类 `SimulationOrderFeeTest`、`SimulationTradingCalendarTest`、`SimulationOrderMarketTest`、`SimulationOrderControllerTest`、`SimulationOrdersMysqlTest`、`SimulationOrderUpgradeMysqlTest`、`UserApiProxyControllerTest`；前端 `SimulationOrderCenter.test.ts`、`simulationReview.test.ts`、`SimBook.test.ts`、`api/simulation.test.ts`。
- 部署：`runtime/batch-b/backup.py`、`build.py`、`deploy.py`、`verify_runtime.py`、`backup.log`、`build.log`、`deploy.log`、`verify_runtime.log`、`backup/`、`after-state.json`、各服务 `previous.txt`/`override.yaml`/`Dockerfile`。
- 浏览器验收：`runtime/batch-b/acceptance/ui_acceptance.cjs`、`ui_acceptance.log`、`ui-report.json`、`screenshots/`。
