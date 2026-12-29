# 本机部署

作用：Compose 启动五业务服务、网关、算法、前端、MySQL 和 Nacos。仅暴露回环端口。五服务使用五个独立数据库账号，通过 Nacos 调用，不直接跨库查询。

日常启动已有部署：双击根目录“启动系统.cmd”，或执行 `pwsh -File scripts/start-system.ps1`。此入口不构建、不重建、不初始化配置；缺少原容器则停止。下述 start-local 是开发构建流程。

前提：Docker Desktop 的 Linux 引擎运行，Java 17、Maven、Node、pnpm、PowerShell 7 可用。工程根目录执行 `pwsh -File scripts/start-local.ps1`，依次生成本机凭据、构建后端、构建前端、启动容器和验证连接。预览地址 http://127.0.0.1:15173 。

执行 `pwsh -File tests/check-compose.ps1` 会短暂停止行情服务以验证 Sentinel，然后自动恢复。普通连接检查使用 `-SkipFault`。执行 `pwsh -File scripts/stop-local.ps1` 停止本项目容器，保留数据库卷。不要使用 `down -v`。

MySQL 初始化脚本只在空卷初次运行。已有卷修改 .env 不会自动修改数据库密码；先保留原凭据，按数据库迁移流程更新。Nacos 为本机 standalone 开发实例，认证关闭，禁止将其直接用于公网部署。账号注册、会话及管理员权限已接入；股票业务具体进度以docs/implementation-status.md为准。

## 账号业务使用

访问 /register，以邮箱接收验证码并注册；/login 登录；/profile 查看本人资料、修改昵称和密码。验证码与SMTP授权码不写入Git。SMTP通过 scripts/配置QQ邮箱.cmd 在本机隐藏输入配置。

首次管理员由工程根目录运行 pwsh -File scripts/init-admin.ps1，按提示隐藏输入密码；普通注册不会生成管理员，也不会自动提升现用账号。后台仅管理普通用户及其独立实验授权。

本阶段验收见 docs/verification-sdd002.md。执行 tests/check-user-business.ps1 -Fault 或 -GatewayFault 会短暂停止对应服务并在finally恢复，不能与用户正在操作的请求同时运行。

管理员任务查询由调度服务逐请求校验管理员会话，使用USER_SERVICE_URL定位账号服务；不开放内部任务创建/重试/取消。

## 管理员任务受控操作部署

SDD-009B新增调度库V9版本字段与操作记录表。ADMIN_TASK_ACTIONS_ENABLED默认false；ADMIN_TASK_RETRY_COOLDOWN_SECONDS默认60。先备份调度库和旧镜像，部署时保持新入口关闭，完成只读检查；真实重试/取消需另行限定具体任务及供应商调用预算，验证后才开放。关闭入口不会阻止原回执/历史读取，不修改既有worker开关。回退旧调度镜像前先关闭入口，不能混跑不维护revision的旧worker，不自动删除新增表列或倒灌旧备份。

## 2026-10-28：行情版本引用检查（SDD010B2A）

本机已按owner预测/调度/通知→行情聚合→网关/前端顺序部署，无schema迁移。保留原账户/算法/数据库卷。仅新增三个内部引用服务地址（容器DNS），网关market-reference-public专用18秒传输不改变既有行情5秒配置；不对公网暴露内部Token接口。

部署前五库和六旧镜像在runtime/sdd010b2a/backup-20261028保全。若回滚，按old-images.json与镜像归档恢复这六个旧镜像并重建相应容器，不还原或删除数据库卷；本次无结构变更，因此不为回滚覆盖现存业务记录。恢复演练尚未执行。后台暂停仅用于只读指纹比对，结束后原八项开关已恢复；人工行情重取开关false。核验见docs/verification-sdd010b2a.md。

## 2026-10-29：版本审核记录（SDD010B2B）

新增市场库V14（market_version_review及market_version_review_operation），仅保存审核修订和追加历史，不改变行情状态。市场迁移成功后再部署网关及前端；七应用健康及运行产物匹配。暂停只读核验期间后台八项开关，结束恢复原值，人工行情重取开关仍false。

当前行情库备份在runtime/sdd010b2b/backup-20261029/before.sql；旧市场/网关/前端镜像身份与runtime/sdd010b2b/backup-20261028/old-images.tar匹配。回滚只恢复旧镜像，保留V14及审核历史，不drop新增表、不覆盖业务库；旧程序忽略这些新表。恢复演练未做。原数据库卷不得删除。验收详见docs/verification-sdd010b2b.md。

## SDD010B3 Task3A协议暂存配置（未部署）

MARKET_VERSION_USE_PROTOCOL_ENABLED、MARKET_VERSION_USE_RECONCILE_ENABLED、MARKET_VERSION_USE_ENFORCED均默认false；环境模板与Compose仅预留，不修改已有.env。当前构建不允许强制enforcement开启，管理员动作仍不可用。新接口仅在/internal/v1/market-version-uses下使用服务认证，不新增公共网关路由。

Task3A只有内部协议和固定owner核对底座；真实证据入口/发布路径门禁及全部owner尚未接入，不将本阶段单独部署或开启flag用于演示停用保护。后续按原维护窗口与在途清理规则受控上线，不因表迁移有代码就提前启用。

Task3B新增MARKET_VERSION_EVIDENCE_GATES_ENABLED=false，保持原实际.env和运行容器不变。代码已保护原计算证据路由并固定RAW，但未完成转发这些头的全部owner；只能在隔离测试中显式开启，不能提前用于现有系统。全局enforced仍拒绝开启，管理员动作始终关闭。

Task4B仅新增PREDICTION_MARKET_USE_ANALYSIS_ENABLED与PREDICTION_MARKET_USE_RECOVERY_ENABLED，模板均false。不要在生产单独开启MARKET_VERSION_EVIDENCE_GATES_ENABLED或只启分析owner，预测/验证/Python和其余owner尚待接入。证明接口即使停止新分析登记仍可核对原已绑定终态；迁移和部署须在Task8统一维护窗口验收。

Task4C新增PREDICTION_MARKET_USE_FORECAST_ENABLED、PREDICTION_MARKET_USE_VERIFICATION_ENABLED、ALGORITHM_MARKET_VERSION_USE_REQUIRED，模板均false。Java各owner及Python正式推理只在完整消费者部署与维护窗口验收后统一启用；不能只凭三个目的已接入就开启管理员停用。Python健康报告版本支持与required实际配置，不表示模型准确率。

Task5A新增PREDICTION_MARKET_USE_COMPARISON_ENABLED，模板false。仍未齐备持仓、通知和市场本地生产者，不单独打开全局门禁或管理员动作。部署前必须等完整Task5—8检查。

Task5B PREDICTION_MARKET_USE_PORTFOLIO_ENABLED默认false；全局尚未完成消费者检查，不部署开启。

Task5C新增通知侧使用登记与恢复开关，默认false；独立固定MARKET_USE_URL映射容器行情服务，不能提前开启全局动作。

Task5D2 MARKET_LOCAL_COMPARISON_USE_ENABLED/RECOVERY_ENABLED默认false；开启前必须同版本启用protocol和evidence gates。其他本地派生尚未完成，全局enforced仍拒绝开启，当前不部署。

## 周训练部署

使用 `deploy/compose.training.yaml` 叠加主 Compose 配置。构建前打包预测服务和调度服务。部署时为训练配置独立环境文件，并与项目原环境文件一起传给 Compose。

- `TRAINING_INPUT_DIR` 指向训练输入目录。其 `current` 保存 calendar.json 和 readiness.json，`presets` 按配置 SHA-256 命名 JSON 文件，`snapshots` 按数据 SHA-256 命名子目录。保留已接单任务引用的全部历史快照和预设。算法执行入口还需要存在 `legacy/manifest.json`；只使用滚动预设时可用经校验的冻结快照填充 legacy。
- `TRAINING_ARTIFACT_DIR` 指向已有模型制品目录，保留原制品。算法容器 UID 10001 需要写权限，以便候选制品能落盘并由同一算法服务验签。执行回执写入独立持久卷。
- `TRAINING_WEEKLY_OWNER` 配置固定 UUID，`TRAINING_WEEKLY_SCAN_ENABLED` 默认 false。调度端仍处理已接单任务。首次部署先核对快照和推荐模型，再打开扫描。停用新接单时将该开关设为 false 并重建预测服务。

在仓库根目录使用 `docker compose --env-file .env --env-file <训练环境文件> -f deploy/compose.yaml -f deploy/compose.training.yaml config --quiet` 检查配置。通过后使用相同参数执行 `up -d --build algorithm stock-prediction-service stock-scheduler-service`。候选登记为待审核，由管理员决定是否发布。

### 定时采集入口

周训练目录的 `seed` 下提供 `archive/index.json`、同目录的 40 股原始归档、`cohort.json` 及 `preset-template.json`。预设模板包含 configurationId、seed、epochs、train、validation 和 holdout。训练与验证区间各包含 from 和 through，留出区间提供 from，through 由最近交易日生成。启用前在训练环境文件中填写 TRAINING_SEED_INDEX_SHA256、TRAINING_COHORT_SHA256、TRAINING_SEED_START。最近的成功归档会作为下一批的起点。容器 UID 10001 需要写入训练输入目录。

先按上节构建算法镜像，再用相同 Compose 配置执行 `up -d training-refresh`。首次启动即尝试，默认每小时轮询，已完成同一截止日后跳过重复取数。每轮在容器日志记录 PUBLISHED、UNCHANGED 或失败状态。验证输出后配置 TRAINING_WEEKLY_SCAN_ENABLED=true。可用 `docker compose ... stop training-refresh` 停止采集，已发布报告和历史快照保存在挂载目录。

## 2026-12-16：后续体验与安全改进部署

本次将 `stock-notification-service`、`stock-user-service`、`stock-prediction-service`、`stock-gateway` 和 `frontend` 切换到 `aistock/*:final1216` 镜像，按通知→用户→预测→网关→前端顺序部署；行情、调度、算法、MySQL、Nacos 未替换镜像。旧镜像（用户/通知/网关/前端为 `digest1215`，预测为 `digest1215hk`）和旧 Compose 配置保留；完整配置、旧镜像身份、数据库备份和验证记录见 `runtime/final1216/` 与 [验收记录](../docs/verification-20261216-remaining-improvements.md)。

迁移已应用：用户库 V8（密码重置约束）、V9（持仓导入回执）；通知库 V10（账号站内通知）；预测库 V24（预测通知发件箱）和 V25（AKShare 预测输入引用，原开发分支 V21 对账后顺延）。预测库生产历史原有 V21/V22 港股试点和 V23 快速对比保留，V21–V23 校验和经隔离测试库核对一致。预测服务新增环境变量 `NOTIFICATION_SERVICE_URL=http://stock-notification-service:8080` 和 `PREDICTION_NOTICE_ENABLED=true`；通知服务未新增必填环境变量。

注意：当前源码分支不包含运行库既有的港股五日预测扩展，本次仅保留 V21/V22 迁移和港股历史数据；当前正式预测接口/界面按沪深支持、港股仅行情展示。部署前已备份五个业务库到 `runtime/final1216/backup/before_*.sql`；其中 `before_stock_market.sql` 体积较大，仅作应急保全，未修改行情库结构。回滚时优先按 `old-images.json` 和旧 override 恢复五个服务镜像/容器，保留已应用的加表迁移和旧数据；不要使用 `down -v`，不要在未核对备份与回滚演练结果前手工删除新表。

## 2026-12-16：模拟账本 2.0 阶段 5 部署

本次将 `stock-market-service`、`stock-user-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:sim2-20261216` 镜像，按行情→用户→网关→前端部署；行情 old 为 `digest1215`，用户/网关/前端 old 为 `final1216`。通知、预测、调度、算法、MySQL、Nacos 未替换。用户库由V9应用V10–V13（模拟账户、备注/作废、归档、回导回执）；行情库无结构变更（V33）。新增内部只读 `raw-daily`/`index-daily` 与本人复盘历史接口，网关只放行 `/api/v1/users/me/simulation-market-history`；内部行情端点不暴露公网。

部署前用户/行情库备份及旧镜像、迁移、数据基线在 `runtime/sim2/backup/`，脚本、配置检查、镜像、部署与验收日志在 `runtime/sim2/`；完整证据、真实API/浏览器验收、清理、回归和回滚边界见 [模拟账本2.0验收记录](../docs/verification-20261216-simulation-account.md)。失败降级验收后网关保留 `MARKET_SERVICE_UNAVAILABLE` 受控503安全文案，并将用户服务读超时由5秒调整为20秒；最终网关镜像为`sim2-20261216`（f7fcb…）。回滚时优先恢复 `runtime/sim2/<name>/previous.txt` 记录的旧镜像与旧覆盖配置；保留V10–V13新表和业务数据，不要 `down -v`。若旧用户镜像因Flyway未来迁移校验无法启动，先用 `before_stock_user.sql` 恢复部署前用户库再回滚；回滚演练尚未执行。

## 2026-12-16：A 批模拟账户与预测复盘部署

本次将 `stock-prediction-service`、`stock-user-service`、`frontend` 切换到 `aistock/*:batch-a-20261216` 镜像，按预测→用户→前端顺序部署；网关、行情、通知、调度、算法、MySQL、Nacos 未替换镜像。预测服务新增只读内部接口 `GET /internal/v1/predictions/{predictionId}?userId=`（服务令牌，不经网关）；用户服务新增环境变量 `PREDICTION_SERVICE_URL=http://stock-prediction-service:8080` 并应用用户库 V14（`simulation_trade` 五个可空预测引用列与全空/全非空约束）。旧镜像为预测 `migration1216`、用户 `sim2-20261216`、前端 `sim2-20261216`；部署前备份用户库与预测库、旧镜像身份和配置清单保存在 `runtime/batch-a/backup/`，构建/部署脚本与日志在 `runtime/batch-a/`。验收、未测项与回滚步骤见 [A批验收记录](../docs/verification-20261216-batch-a.md)。回滚时先恢复前端/用户/预测旧镜像；用户旧镜像会因 V14 未来迁移校验拒绝启动，需先用 `before_stock_user.sql` 恢复部署前用户库（会丢失部署后写入，当前生产模拟表为空且无新业务数据）。不要执行 `down -v` 或删除数据卷；回滚演练尚未执行。

## 2026-12-16：B 批模拟委托与订单中心部署

本次将 `stock-user-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:batch-b-20261216` 镜像（用户 `f8a741cb946c`、网关 `5b7095b1e403`、前端 `be1af4247a0a`），按用户→前端顺序部署；真实联通检查发现网关白名单缺少新路由（订单接口返回 404）后，补 `ProxyHeaderPolicy` 精确放行与 503 受控文案并单独重建网关。预测、行情、通知、调度、算法、MySQL、Nacos 未替换。用户库由 V14 应用 V15（`simulation_order` 表与 6 个检查约束）；预测库保持 V25，数据计数与部署前一致。旧镜像为用户 `batch-a-20261216`（`60f2705f3492`）、前端 `batch-a-20261216`（`2ea66c1e33a4`）、网关 `sim2-20261216`（`f7fcbe5a8c19`）。部署前备份与前后状态在 `runtime/batch-b/backup/before_stock_user.sql`、`before_stock_prediction.sql`、`before-state.json`、`after-state.json`，脚本与日志在 `runtime/batch-b/`。验收、未覆盖项与回滚步骤见 [B批验收记录](../docs/verification-20261216-batch-b.md)。回滚建议顺序：前端→网关→用户服务；用户旧镜像会因 Flyway V15 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复部署前用户库（部署后模拟订单/流水为空，回滚成本低）。不要执行 `down -v`，不要删除数据卷或手工删除 V15 表/迁移记录；回滚演练尚未执行。新增订单开关有默认值，旧部署无需新增环境变量。

## 2026-12-16：C 批自选、发现与异动部署

本次将 `stock-market-service`、`stock-user-service`、`stock-notification-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:batch-c-20261216` 镜像（行情 `c0d0feab…`、用户 `ac4c44a6…`、通知 `e88b84c5…`、网关 `7347cdb1…`、前端最终 `82cd1541…`），按行情→用户→通知→网关→前端顺序部署；预测、调度、算法、MySQL、Nacos 未替换。旧镜像为行情 `sim2-20261216`（`17253d9e…`）、用户 `batch-b-20261216`（`f8a741cb…`）、通知 `final1216`（`e91838a3…`）、网关 `batch-b-20261216`（`5b7095b1…`）、前端 `batch-b-20261216`（`be1af424…`）。用户库应用 V16/V17（选股方案/执行历史、自选多组与笔记，旧标签迁移为分组并保留置顶），通知库应用 V11（技术结果码扩为 64），行情仍 V33。部署前备份用户/通知库与旧镜像身份在 `runtime/batch-c/backup/before_stock_user.sql`（SHA-256 `50319fa6…`）、`before_stock_notification.sql`（`0a18651b…`）、`before-state.json`，部署前后状态与验证日志在 `runtime/batch-c/`；完整证据、浏览器验收、清理与边界见 [C批验收记录](../docs/verification-20261216-batch-c.md)。回滚建议顺序：前端→网关→通知→用户→行情；用户/通知旧镜像会因 V16/V17/V11 未来迁移校验拒绝启动，须先用对应部署前备份恢复用户库/通知库再回滚（当前新业务表为空，回滚成本低）；前端/网关/行情可直接切旧镜像（行情无结构变更）。不要执行 `docker compose down -v`，不要删除数据卷或手工删除新表/迁移记录；新增功能无必填环境变量。回滚演练尚未执行，本轮未执行 `git commit`。

## 2026-12-16：D 批组合账本、资产估值与分析部署

本次将 `stock-user-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:batch-d-20261216` 镜像（用户 `sha256:cac41f80…`、网关 `sha256:6fc210ff…`、前端首次 `sha256:ab165a47…`，因验收发现 375px 下 CSV 文件输入 10px 横向溢出修复后重建为最终 `sha256:2b35a259…`），部署顺序用户→网关→前端；行情、通知、预测、调度、算法、MySQL、Nacos 未替换（行情仍 `batch-c-20261216` V33、通知仍 `batch-c-20261216` V11、预测仍 `batch-a-20261216` V25）。旧镜像为 `batch-c-20261216`（用户 `ac4c44a6…`、网关 `7347cdb1…`、前端 `82cd1541…`）。用户库应用 V18（`portfolio_ledger`、`portfolio_tx`、`portfolio_valuation`），部署前后数据保留（2 账号、5 自选、1 position_book、2 持仓，新表 0 行）。部署前备份 `runtime/batch-d/backup/before_stock_user.sql`（62,928 字节，SHA-256 `651df640…`）、旧镜像与配置身份在 `backup/before-state.json`，部署配置检查 `diffs={}`，运行核对日志 `runtime/batch-d/verify_runtime.log` 与修复部署后的 `verify_runtime_final.log`（V18 已应用、数据保留、四 GET 未认证 401 `AUTH_REQUIRED`、POST 未认证 403 `ACCESS_DENIED`、前端 `/login` 与 `/portfolio` 返回 HTML），完整证据与浏览器验收见 [D批验收记录](../docs/verification-20261216-batch-d.md)。回滚建议顺序：前端→网关→用户；前端/网关可直接切旧镜像，用户服务旧镜像会因 V18 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库再回滚（会丢失部署后写入）。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V18 表/迁移记录；无新增必填环境变量，新增可选配置 `aistock.portfolio.concentration-threshold-percent`（默认 50）与 `aistock.portfolio.valuation.*`（默认开启）。完整回滚演练尚未执行，本轮未执行 `git commit`。

## 2026-12-16：E 批使用偏好、学习中心与通俗解读部署

本次将 `stock-user-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:batch-e-20261216` 镜像（用户 `sha256:655dd4…`、网关 `sha256:5b527e…`、前端 `sha256:62e59…`），按用户→网关→前端顺序部署；行情、通知、预测、调度、算法、MySQL、Nacos 未替换（行情仍 `batch-c-20261216` V33、通知仍 `batch-c-20261216` V11、预测仍 `batch-a-20261216` V25）。旧镜像为 `batch-d-20261216`（用户/网关/前端）。用户库应用 V19（`user_preference`、`risk_quiz_attempt`、`learning_favorite`、`learning_quiz_attempt`），部署前备份 `runtime/batch-e/backup/before_stock_user.sql`（67,593 字节，SHA-256 `5efa4c08…`），旧镜像与配置身份在 `backup/before-state.json`，部署日志 `runtime/batch-e/deploy.log`（`CONFIG CHECK OK`、`DEPLOY OK`），运行核对 `verify_runtime.log`（V19 已应用、数据保留、四 GET 未认证 401 `AUTH_REQUIRED`、写路由未认证 403 `ACCESS_DENIED`、前端 `/learn` 返回 HTML、其余服务未变）。完整证据与浏览器验收见 [E批验收记录](../docs/verification-20261216-batch-e.md)。回滚建议顺序：前端→网关→用户；前端/网关可直接切回旧镜像，用户服务旧镜像会因 V19 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库再回滚（会丢失部署后写入）。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V19 表/迁移记录；无新增必填环境变量。完整回滚演练尚未执行，本轮未执行 `git commit`。

## 2026-12-16：F 批策略回测与模型研究部署

本次将 `stock-user-service`、`stock-prediction-service`、`stock-gateway`、`frontend` 切换到 `aistock/*:batch-f-20261216` 镜像（最终用户 `sha256:8ee0aab9…`、预测 `sha256:718ded0c…`、网关 `sha256:2744231a…`、前端 `sha256:401eb087…`，用户与前端因验收修正各重建一次），按用户→预测→网关→前端顺序部署；行情、通知、调度、算法、MySQL、Nacos 未替换（行情仍 `batch-c-20261216` V33、通知仍 `batch-c-20261216` V11、调度仍 `sdd001`）。旧镜像为用户/网关/前端 `batch-e-20261216`、预测 `batch-a-20261216`。用户库应用 V20（`backtest_strategy`、`backtest_run`），预测库无新增迁移（仍 V25）；部署前备份 `runtime/batch-f/backup/before_stock_user.sql`（72,885 字节，SHA-256 `fa9aa68b…`）与 `before_stock_prediction.sql`（2,067,637 字节，SHA-256 `292efd1d…`），旧镜像与配置身份在 `backup/before-state.json`，部署配置检查四服务 `diffs={}`，部署日志 `runtime/batch-f/deploy.log`（`CONFIG CHECK OK`、`DEPLOY OK`），运行核对 `verify_runtime.log`（V20 已应用、用户与预测数据保留、新表 0 行、五个读接口未认证 401 `AUTH_REQUIRED`、三个写接口未认证 403 `ACCESS_DENIED`、模型研究带 query 400、前端 `/backtest` 与 `/training` 返回 HTML、其余服务未变）。部署前已比对运行中 jar 与新 jar 的类清单，确认未带入范围外改动。完整证据与浏览器验收见 [F批验收记录](../docs/verification-20261216-batch-f.md)。回滚建议顺序：前端→网关→预测→用户；前端/网关/预测可直接切回旧镜像（预测库无新迁移），用户服务旧镜像会因 V20 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库再回滚（会丢失部署后写入）。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V20 表/迁移记录；无新增必填环境变量。完整回滚演练尚未执行，本轮未执行 `git commit`。
