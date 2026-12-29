# 2026-12-16 后续体验与安全改进验收记录

日期：2026-12-16。范围：首屏性能与构建体积、找回密码与邮箱/验证码自助说明、预测完成与核验更新站内通知、预测页动态模型评价摘要、持仓 CSV 导入、模拟账本新手引导，以及需求/设计/实施状态同步。本轮是 13 项业务之外的体验与安全扩展，不新增业务、角色或微服务。

## 一、结论

- 六项改进均完成规格、测试、干净构建和本机容器部署；五个变更服务已切换到 `final1216` 镜像并通过健康检查。用户库 V8/V9、通知库 V10、预测库 V24/V25 已应用；生产预测库已有 V21–V23 校验和保持不变。
- 通过真实网关和本机运行服务完成受控验收：临时账号登录、CSV 导入、密码重置、SH600519 五日预测、预测发件箱投递、站内通知、模型评价摘要页面、模拟账本引导和找回密码页面均通过；验收后临时账号及其业务数据已清理。
- 本轮未做公网/正式生产上线，未做远程 Git/CI 执行；港股预测历史分支与当前源码的差异、真实收件箱人工复核、市场 Tushare 探针夹具等边界见第六节。
- 证据目录：`docs/evidence/20261216-*`（含汇总 JSON 和截图/日志）；部署与备份原始记录：`runtime/final1216/`（不纳入版本库）。

## 二、规格、计划与实现

- 首屏性能：[规格](superpowers/specs/2026-12-16-first-screen-performance.md)、[计划](superpowers/plans/2026-12-16-first-screen-performance.md)。前端按需注册 Element Plus，入口 JS gzip 357.40 kB → 174.04 kB；新增模板组件扫描测试。
- 找回密码：[规格](superpowers/specs/2026-12-16-password-reset.md)、[计划](superpowers/plans/2026-12-16-password-reset.md)。用户服务 V8、验证码邮件复用、统一 202 申请响应、10 分钟有效/5 次错误、重置后更新凭据版本并注销会话；网关放行两个公开 POST；登录/注册/帮助页增加自助说明。
- 预测通知：[规格](superpowers/specs/2026-12-16-prediction-notifications.md)、[计划](superpowers/plans/2026-12-16-prediction-notifications.md)。预测库 V24 发件箱、通知库 V10 账号通知、内部幂等接口、消息中心预测通知区与未读数合并、网关放行公开通知与已读路径。
- 模型评价摘要：[规格](superpowers/specs/2026-12-16-prediction-model-evaluation-summary.md)、[计划](superpowers/plans/2026-12-16-prediction-model-evaluation-summary.md)。公开模型卡片增加安全展示字段，前端按评价类型展示样本数、相对 MAE、价格不变基线 MAE、相对基线改善和评价日期。
- 持仓 CSV 导入：[规格](superpowers/specs/2026-12-16-position-csv-import.md)、[计划](superpowers/plans/2026-12-16-position-csv-import.md)。用户库 V9 导入回执、预检/确认/回执查询、逐行错误、整体版本校验、幂等重放、默认只新增/更新且未列出保留；前端导入面板与手工维护互锁。
- 模拟账本引导：[规格](superpowers/specs/2026-12-16-simulation-book-onboarding.md)、[计划](superpowers/plans/2026-12-16-simulation-book-onboarding.md)。默认展开且可收起的新手引导，说明边界、记法、费用、移动平均成本、已实现/浮动盈亏、旧本地流水导入限制和示例；不新增自动交易或接口。
- 需求/设计同步：需求正文 V1.9 → V1.10、用例与逻辑设计 V1.3 → V1.4、需求确认清单 V1.4 → V1.5；同步前文档归档到 `需求与设计/历史版本/20261216_后续改进同步前/`。13 项业务、两角色、五服务、REF 边界不变。

## 三、自动化回归

- 前端：Vitest 全量 **120 文件 / 500 项通过**；`vue-tsc --noEmit` 通过；生产 Vite 构建通过。
- 后端（隔离测试库 13316）：
  - `stock-common`：**67 项通过**。
  - `stock-gateway`：**105 项通过**。
  - `stock-user-service`：**139 项通过**（含 CSV 解析 3、导入服务 7、导入控制器 4、CSRF/Origin 集成新增 1）。
  - `stock-notification-service`：**150 项通过**。
  - `stock-prediction-service`：**364 项通过，2 项跳过**（原有需外部训练产物用例）；迁移对账后重新在隔离库应用 V21–V25。
  - `stock-scheduler-service`：**302 项通过，1 项跳过**。
  - `stock-market-service`：首次全量 405 项中 4 项失败、3 项跳过，失败均因缺少独立 Tushare 探针库/夹具环境变量；排除三个环境门禁测试类后 **400 项通过、2 项跳过、0 失败**。
- 说明：上述模块测试分别通过；`stock-market-service` 的 Tushare 探针库位于 13326 端口并使用 `AISTOCK_TUSHARE_*` 夹具，不是本轮变更模块，也未在隔离测试容器中配置，因此不将 4 项环境缺失计为业务回归失败，也不将其伪造成通过。

## 四、本机部署、迁移与备份

- 部署顺序：通知 → 用户 → 预测 → 网关 → 前端；对应容器由 `aistock-sdd001-*` 管理，均健康运行。旧镜像保留，未重建 MySQL、Nacos、算法、行情和调度服务。
- 新镜像：通知 `aistock/stock-notification-service:final1216`（e91838a3e319）、用户 `aistock/stock-user-service:final1216`（647789de1583）、预测 `aistock/stock-prediction-service:final1216`（0c0279e8a535）、网关 `aistock/stock-gateway:final1216`（07fb67cc038e）、前端 `aistock/frontend:final1216`（a951433b5ff4）。
- 预测服务新增运行环境 `NOTIFICATION_SERVICE_URL=http://stock-notification-service:8080`、`PREDICTION_NOTICE_ENABLED=true`；其余变更服务未新增必填环境变量。
- 已应用迁移：
  - 用户库：V8 `password reset`（checksum 661988375）、V9 `position import`（443384689）。
  - 通知库：V10 `account notice`（1667244297）。
  - 预测库：V24 `prediction notice outbox`（343666328）、V25 `forecast akshare input reference`（-50009870）。
- 预测库迁移对账：运行库原历史 V21 `hk forecast input binding`（1913431124）、V22 `hk prediction verification`（2039934005）、V23 `quick comparison`（-1512817441）保持不变，并从旧运行镜像恢复 V21/V22 两份文件；当前源码原 AKShare 迁移 V21 顺延为 V25。隔离库中 V21–V23 校验和与生产一致，V24/V25 由本轮应用。
- 部署前备份：五个业务库在 `runtime/final1216/backup/before_*.sql`；旧镜像/旧 Compose 配置身份在 `old-images.json`，旧迁移历史在 `history_before_*.tsv`。`before_stock_market.sql` 约 718 MB，仅为应急保全；本轮未修改行情库结构。
- 服务日志中发现既有 Nacos 本地缓存目录告警/错误（`failed to write cache for dom:...`）；不影响服务启动、健康检查和本轮验收，记录为环境既有告警，未在本轮改动 Nacos。

## 五、真实/受控验收

验收使用新建临时本机账号，完整走网关、会话、CSRF 与真实运行服务；验收后账号、持仓、导入回执、预测、通知和测试邮件记录已清理，临时密码状态文件已删除。

- **登录与账号**：临时账号经真实 `/api/v1/auth/csrf` + 登录取得会话；API 与浏览器均登录成功。
- **找回密码**：真实请求 `POST /auth/password-reset-challenges` 返回 202；通知服务创建邮件投递并通过 SMTP 发送，投递状态为 `SENT`（测试收件地址，未验证人工收件箱）。从通知库加密载荷中恢复 6 位验证码并完成 `POST /auth/password-reset`，随后新密码登录成功；SMTP TLS/认证检查输出 `SMTP_TLS_AUTH_OK; no email sent`。浏览器打开 `/forgot-password` 页面并确认“找回密码/发送重置验证码”呈现。
- **持仓 CSV 导入**：API 以 `SH600030,100,25.86` 预检并导入，整体版本 0 → 1；浏览器在持仓页选择 `SH600276,5,40`，预检显示新增 1、保留 SH600030，确认后成功导入并显示“持仓导入已保存”，当前持仓同时显示两只；页面截图见 [持仓与引导证据](evidence/20261216-portfolio-csv-guide.png)。
- **预测完成与站内通知**：以 SH600519、模型 `transformer-s3-expansion-sh600519-6071ba8490b09809` 发起真实五日预测，返回 `SUCCEEDED`；预测发件箱记录 `PREDICTION_COMPLETED`、`DELIVERED`（attempts=1），通知库生成对应账号通知，`/messages/unread-count` 返回 1；浏览器消息中心显示“五日预测已完成”并可查看原预测。截图见 [通知证据](evidence/20261216-messages-notice.png)。
- **模型评价摘要**：浏览器打开 `/market/SH600519/predict`，自动选中模型后显示模型评价摘要：扩展股票回测、评价期 2025-01-02 至 2026-11-18、78 个五日窗口、相对 MAE 1.6158%、价格不变基线 MAE 1.6350%、相对基线改善 1.18%、评价截止日 2026-11-18；截图见 [模型摘要证据](evidence/20261216-prediction-model-summary.png)。未展示方向命中率或收益。
- **模拟账本新手引导**：浏览器持仓页显示默认展开的引导，校对边界、记法、费用、已实现/浮动盈亏、示例和旧本地流水限制；主模拟区域仍默认收起；未新增自动交易按钮。截图见 [持仓与引导证据](evidence/20261216-portfolio-csv-guide.png)。
- **验收日志与汇总**：[部署日志](evidence/20261216-deploy.log)、[API验收日志](evidence/20261216-api-acceptance.log)、[浏览器验收日志](evidence/20261216-ui-acceptance.log)、[结构化汇总](evidence/20261216-remaining-improvements.json)。

## 六、边界、遗留与未做事项

- **港股预测分支差异**：生产预测库此前已经部署港股试点分支（迁移 V21/V22、旧预测服务和港股模型/历史预测）；当前源码分支不含港股五日预测扩展，前端现有设计也将港股作为“仅行情”展示。本轮恢复 V21/V22 迁移以保持 Flyway 历史和旧数据，并应用当前分支的 V24/V25；当前正式预测接口只支持沪深代码。旧港股记录/表保留，但港股预测 API 与旧核验 worker 未在本次源码中保留；如后续需要恢复该实验能力，应单独合并旧分支并验收，不能只依赖旧表。
- **市场服务测试环境**：三个 Tushare 探针测试类需要独立的 13326 数据库和 `AISTOCK_TUSHARE_*` 夹具；本轮全量运行中 4 项失败/1 项跳过均为缺少该环境。未修改行情服务，也未将其记为通过。
- **真实邮件收件**：SMTP TLS/认证与测试地址投递状态为 `SENT`，密码重置码通过通知库加密载荷读取；未以真实收件箱人工读取验证。正式对外发信仍需收件人与封数授权；预警生产邮件工作器仍为默认关闭。
- **导入规模/超时**：预检对每个唯一证券逐只调用既有行情身份接口，网关对用户服务读超时为 5 秒；本轮小规模导入成功，未对接近 100 只新证券的场景做压力验收；需要时再评估批量/并行接口或超时配置。
- **未做**：公网/正式生产发布、远程 Git 与 GitHub Actions 实际执行、完整备份恢复/旧镜像回退演练、CodeArts真实源码差异证据、论文正文与答辩材料对新增功能的同步。旧镜像、数据库备份和回滚说明已准备，见下一节。

## 七、回滚说明

- 旧镜像：用户/通知/网关/前端为 `digest1215`，预测为 `digest1215hk`；旧镜像 ID、旧 Compose 配置文件列表在 `runtime/final1216/backup/old-images.json`，各服务旧 override 和 `previous.txt` 保留在 `runtime/final1216/`。
- 应用回滚优先按旧配置恢复对应容器（顺序建议前端→网关→预测→用户→通知），保留已应用迁移及旧数据；不要执行 `down -v`，不要直接删除用户库 `position_import_operation`、通知库 `account_notice`、预测库 `prediction_notice_outbox` 等新表，除非已确认旧代码兼容且业务接受遗失。
- 数据库如发生不可接受损坏，可从 `runtime/final1216/backup/before_*.sql` 恢复；本轮未执行完整还原演练，正式依赖前应另行验证备份恢复。
- 重启入口仍为根目录“启动系统.cmd”/`scripts/start-system.ps1`，它只复用既有容器、不重建；本轮镜像替换和迁移已写入运行容器，不能用旧启动脚本假称已完成本轮部署。

## 八、后续动作

1. 若答辩需要恢复港股五日预测，单独立项合并旧预测分支；否则在论文和答辩中明确港股仅行情、预测支持沪深。
2. 对真实邮箱做一次授权的找回密码收件验收；对自然预警邮件链路仍按原待办执行。
3. 为市场服务 Tushare 探针测试准备独立夹具环境或明确其测试覆盖范围。
4. 将本轮需求 V1.10、设计 V1.4、清单 V1.5 及验收结论同步到最终提交的论文/答辩材料（本轮未改论文正文）。
