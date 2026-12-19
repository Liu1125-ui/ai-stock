# I 批 I9 备份、迁移与部署演练

日期 2026-12-17；环境：生产只读；恢复使用独立 MySQL `aistock-i9-restore`（13317）与独立容器 `aistock-i9-market`；未覆盖现用卷/库、未发真实推送/邮件。

## 一、备份（问题 19）

- **重要发现**：H12 的 `runtime/h12/market-before.sql` 及本次最初用 PowerShell `>` 生成的备份为 **UTF-16LE（FF FE）**，直接导入报 `ASCII '\0'`，**不能作为可恢复 SQL**；这是之前“备份存在但不可恢复”的隐患。
- 改为 `cmd /c` 原始字节重定向 + mysqldump（`--single-transaction --routines --triggers --default-character-set=utf8mb4`），生成：
  - `runtime/i9/stock_market.sql` 1,027,838,073 字节，SHA-256 `C5133A50…`；
  - `stock_user.sql` 88,378 字节，`0AA21552…`；
  - `stock_prediction.sql` 2,085,280 字节，`0A56B179…`；
  - `stock_notification.sql` 48,974 字节，`6E2C79CF…`。
- 敏感配置未进入仓库；`.env`/Token 未写入报告。H12 旧备份保留为失败证据，不删除。

## 二、隔离恢复与核对

- 恢复耗时：market **142.7s**，user 2.4s，prediction 2.9s，notification 1.0s；均 exit 0、无错误。
- 恢复后与生产一致性（关键计数）：
  - `instrument` 5232、ACTIVE 5228、ACTIVE STOCK 5223、`public_delisted_security` 371、`industry_snapshot_member` 5223、`sw_industry_history` 25,888（2 快照）、`industry_snapshot` 1；
  - `user_account` 2；`forecast_request` 21、`prediction_explanation` 8；`simulation_order` 0、`simulation_trade` 0、`position` 2；
  - Flyway：market 36、user 22、prediction 26、notification 12。
- 独立恢复的 `stock-market-service`（H13 镜像）连 `aistock-i9-restore` 启动 **两次**：Flyway 均 `Successfully validated 36 migrations`、`Current version ... 36`、`Schema is up to date. No migration necessary.`，`Started MarketApplication`；第二次无新增迁移，`flyway_schema_history` 仍 36、`MAX(installed_on)=2026-12-17 10:02:17`。
- 说明：服务内部 `SERVER_PORT=8082`，外部探活用了 8080 返回 ERR；以启动日志与 Flyway 结果为准，**健康端点未按正确端口复核**。

## 三、V21 兼容（问题 23）

- 当前 prediction V21 为 `V21__hk_forecast_input_binding.sql`；历史旧副本 `runtime/stock-sync-1212/.../V21__forecast_akshare_input_reference.sql` 曾用于 AKShare 引用；market V21 为 `V21__stock_valuation_snapshot.sql`，user V21 为 `V21__feedback.sql`。
- 旧 V21 数据库副本未找到，但用 `runtime/stock-sync-1212` 旧迁移链（V1–V21）在隔离库 `aistock-i9-v21` 构造了旧库并实测：
  - 旧链成功到 V21（`21 - forecast akshare input reference`），当前 prediction 镜像按正常路径启动时 **Flyway 校验失败**：`Migration checksum mismatch for migration version 21`；库仍停在 21，未被修改；
  - 结论：旧 V21 库**不能直接升级**；不得改校验和/删历史；需专项方案（推荐备份/归档旧库后按当前链新建库并 ETL 保留业务数据；若必须原地升级，需经审批的兼容迁移/保留 akshare 字段并处理 V21 历史，不得静默 repair）；
  - 本轮未执行专项迁移，旧 V21 升级标记**阻断/未验收**。
- 空库/现有副本/旧 V21 三场景：现有副本=恢复库验证通过；空库=4 服务迁移成功（36/22/26/12）；旧 V21=实测校验冲突并阻断。

## 三补：空库迁移实测（19:30）

- 新建空 MySQL `aistock-i9-empty`，四个业务库为空；以当前镜像启动：
  - market（H13）：空库**成功应用 36 个迁移**（`Successfully applied 36 migrations ... v36`），`Started MarketApplication`；
  - prediction（G）：空库**成功应用 26 个迁移**（`... v26`），`Started PredictionApplication`；
  - user（I1）：Flyway 将空库迁到 **22**（`flyway_schema_history` 22 行），随后应用启动失败：`HMAC key requires at least 32 bytes`（隔离环境未提供运行时测试密钥，**不是迁移失败**）；
  - notification（G）：Flyway 将空库迁到 **12**（12 行），应用启动失败：`Mail keys require 32 bytes`（同样为隔离环境缺少运行时密钥，**不是迁移失败**）。
- 结论：**空库迁移本身 4 个服务均成功**（36/22/26/12）；user/notification 的应用完整启动未在隔离环境验证（缺测试密钥）；生产密钥未复制到隔离环境。
- 旧 V21 数据库副本仍未找到/未恢复；旧 V21 升级与回退未验收；不得改校验和/删历史。

## 四、部署（问题 22）

- 生产当前：market H13、user/frontend `batch-i1-20261217`、gateway H2、prediction/notification G、算法/调度/Nacos/MySQL 未变；I1/I2 已用现有部署方式更新并 config check `diffs={}`。
- 未执行独立 Docker 项目全新构建启动（因时间/资源）；服务器/域名/HTTPS/端口/重启恢复无验收环境，**标记未验收**。
- 清理：`aistock-i9-restore` 与临时 `aistock-i9-market` 关闭/删除（保留证据文件与备份）；未动生产卷。

## 五、2026-12-17 晚间：旧 V21 兼容升级已验收（更新上文三、三补状态）

- 结论更新：上文「旧 V21 升级标记阻断/未验收」为当日下午状态；晚间已在隔离 MySQL `aistock-i9b-mysql` 完成旧 V21 库的**归档 + 现行链重建 + ETL**兼容升级并三场景复核，详见 [I9 旧 V21 升级说明](I批-I9-旧V21升级说明.md)。
- 要点：现行镜像直连旧 V21 库仍按预期失败（`Migration checksum mismatch for migration version 21`）且库未变；归档旧库（`runtime/i9b/legacy_old-archive.sql`，2,077,229 字节，SHA-256 `7a9d3224…`，无 UTF-16 BOM）后，在空目标库由现行镜像应用 V1–V26，再用 `scripts/upgrade-legacy-prediction-v21.py` 拷贝 31 张表 536 行（旧 AKShare 引用 2 行保留，新增 hk 列保持 NULL），连续两次启动均校验 26 条、`up to date`、无新增迁移；现有库副本与空库同样二次启动零新增迁移。
- 未改校验值、未删历史、未改现用卷；生产预测库仍为 26 条、21 条预测。证据目录 `runtime/i9b/`。

## 六、2026-12-18 凌晨：19 完整恢复与回退演练（第二轮隔离恢复）

环境：新建隔离 MySQL `aistock-i9c-mysql`（13318，内存 1GB，tmpfs 800MB），仅挂载备份目录；隔离三服务容器经 `aistock-i9c-net` 启动（用户/预测/网关均关闭 Nacos、通知、MaaS、AI、训练、真实行情等下游，未用下游指向 `http://127.0.0.1:9`）；生产库只读对照。演练结束后全部隔离容器、网络、临时凭据已清理（`aistock-i9c-*` 已无残留，生产 10 个容器仍运行）。证据目录 `runtime/i9c/`（备份与模型核验在 `runtime/i9b/`）。

### 6.1 隔离恢复与耗时

- 首次在 `aistock-i9b-mysql`（768MB 限制）恢复 4 库时，行情库 `stock_market.sql`（1,027,838,073 字节）导入 58.1s 后容器被 OOM 杀掉（exit 137，其余三小库均成功），未损坏生产。
- 改为在新隔离 MySQL 恢复四份备份：`stock_user.sql` 0.65s、`stock_notification.sql` 0.37s、`stock_prediction.sql` 0.75s（均 exit 0、stderr 空）；行情库按 `runtime/i9` 完整备份抽取 7 张行业/标的相关表子集（提取 1.87s、`runtime/i9c/market_subset.sql` 4,120,830 字节、插入 1.07s）恢复进 `stock_market_subset`。完整行情库未在隔离环境重跑（资源限制），其完整性由 12-17 第一轮隔离恢复（142.7s）与备份哈希核验覆盖。

### 6.2 备份、部署配置与模型制品核验

- **备份编码/哈希**：4 份 `runtime/i9/*.sql` 均为 UTF-8、无 UTF-16 BOM、带 `-- MySQL dump` 头，sha256/字节数与 12-17 记录一致（`runtime/i9b/backup-files-verified.json`）。
- **部署配置**：渲染配置与运行环境比对 6 个服务 `True []`、差异 0（`runtime/digest1215/check.py`，日志 `runtime/i9b/config-render-check.log`）。
- **模型制品**：库内 `model_version` 13 条（7 条 PUBLISHED）与 `runtime/model-artifacts/` 磁盘制品比对：7 条已发布全部通过（`manifest.json` 哈希=`manifest_hash`、`checkpointHash`=`checkpoint_hash`、weights 逐文件 sha256 一致），6 条未发布亦 0 问题；库内 `manifest_json` 与磁盘差异仅为 MySQL JSON 浮点尾数重序列化及登记补充键 `checkpointHash/status`；`catalog.json` 3 项 CANDIDATE 一致（`runtime/i9b/model-artifacts-verification.json`）。
- **行业快照**：恢复库行情子集与生产逐表比对：`industry_snapshot/member`、`instrument` 完全一致；`public_delisted_security` 同内容新快照（仅 snapshot_id/imported_at 更新）；`sw_industry_code_map/history/node` 为更新快照的严格超集（`runtime/i9c/compare-restored.json` → `marketSubset.allEqual=true`）。

### 6.3 恢复一致性与完整性

- **与生产逐表对照**（只读生产，备份时间 2026-12-17 19:00 CST，生产后续增量逐行归因为观察账号或备份后活动，`unmatched=0`）：
  - `stock_user`：生产 166 行 / 恢复 142 行；增量全部属观察账号 `f13d95f1…`（注册于备份后）或备份后活动（auth_rate_bucket、login_session、position、position_book、simulation_account/order、portfolio_ledger/tx/valuation 等），unexplained 0。
  - `stock_notification`：79 / 70 行；增量为观察账号的通知/评估操作/收盘偏好/技术订阅，unexplained 0。
  - `stock_prediction`：563 / 563 行；仅 `weekly_training_plan` 1 行在备份后自然更新，其余表一致。
- **完整性 15 项 SQL 全通过**（`runtime/i9c/integrity.json`，`allOk=true`）：预测归属/模型外键、快照 JSON 合法、核验头与版本关联、evidence/evaluation JSON 与 64 位 content_hash、持仓→仓位簿/账户、position_operation_receipt 归属等；基线：forecast FAILED 3 / SUCCEEDED 18、verification head 17、version 80、模型 13（发布 7）、account_notice 6、position 2、position_book 1、legacy AKShare 引用 0、HK 绑定 1。`account_notice` 的 6 条历史孤立行与备份基线一致（非恢复引入）。

### 6.4 恢复后登录回看（隔离栈经网关 18095）

- 新建隔离临时用户（仅存在于隔离库）登录成功（CSRF+登录 200），读取：
  - 模型列表 7 个（含 3 个 Transformer、LSTM/Chronos/Kronos/ensemble 港股模型）；
  - 模型对照 `model-comparison-v1`：items 4、excluded 5、scope `STOCK_EXPANSION/STOCK_POOL`；
  - 模型适用范围 `model-applicability-v1`：groups 6、verified 11、classified 11、unclassified 0、状态 DOWN/RANGE/UP；
  - 预测列表 200（新账号 0 条）；内部预测引用（服务令牌只读）返回 `SUCCEEDED`、SH600276、5 个点、originDate 2026-12-03、模型 `transformer-s3-2023-seed43-9a96167ecb00234d`；内部核验接口 200（realizationVersionId/result/ruleVersion/verificationVersionId）；
  - 持仓、模拟账户、模拟委托、组合账本、资金流水接口均 200 返回空态结构（`runtime/i9c/login-view-report.json`）。
- 恢复库持仓/委托/流水/模型关联数据以 SQL 核对：`position` 2、`position_book` 1、`position_operation_receipt` 2、模型关联 0 孤儿；观察账号的委托与账本（`simulation_order` 2、`portfolio_ledger` 1、`portfolio_tx` 1 等）为备份后新增，不在本次恢复范围（已在上节归因）。副本未配置真实推送/邮件/MaaS（相关开关均关闭）。

### 6.5 回退演练（旧镜像 vs 恢复库 / 配套备份）

配对基线：`runtime/batch-f/backup/` 为 batch-f 上线前备份，库内 Flyway 停在用户 V19、预测 V25；对应旧镜像为用户 `batch-e-20261216`、预测 `batch-a-20261216`（before-state 记录当时网关/前端均为 `batch-e-20261216`）。现行恢复库为用户 V22、预测 V26。

- **场景 A（旧镜像直连现行恢复库，schema 较新）**：
  - 用户旧镜像：Flyway `Successfully validated 22 migrations`，警告 `Schema stock_user has a version (22) that is newer than the latest available migration (19)`，未阻断，`Started UserApplication`（12.04s）；health 200 UP（10.37s）；库不变（历史仍 22 行、MAX installed_on 不变）。
  - 预测旧镜像：校验 26 条，警告 `version (26) newer than latest available migration (25)`，`Started PredictionApplication`（11.88s）；health 200 UP（10.41s）；库不变（仍 26 行）。
  - 结论：附加式迁移下旧镜像可能“带警告启动”，不代表功能回退完整（旧镜像缺回测/反馈/公告、AI 用量等新功能/表）；若存在校验冲突（如旧 V21）则按 23 项被 Flyway 拒绝。
- **场景 B（旧镜像 + 配套 batch-f 前备份库）**：
  - 恢复旧备份：`before_stock_user.sql` 0.67s、`before_stock_prediction.sql` 0.75s（exit 0）。
  - 旧用户镜像：校验 19 条、`Schema stock_user_before is up to date. No migration necessary.`，启动 11.80s，health 200 UP（10.43s），历史 19 行无新增。
  - 旧预测镜像：校验 25 条、`up to date`，启动 12.02s，health 200 UP（10.30s），历史 25 行无新增。
- **增量差异（旧备份 → 现行恢复库，`runtime/i9c/rollback-delta.json`）**：
  - 用户库新增 7 表：`announcement, announcement_action, backtest_run, backtest_strategy, feedback_action, feedback_message, feedback_ticket`；共享表行数增量：`auth_rate_bucket` +7、`login_session` +1、`user_account` +1（该 +1 为隔离恢复库内临时核验账号，生产 19:00 备份与旧备份均为 2 个账号；未改生产）。
  - 预测库新增 1 表：`ai_usage_event`；共享表增量：`forecast_user_guard` +2、`forecast_verification_head` +6、`forecast_verification_operation` +51。
  - 回退至旧备份会丢失上述结构与数据（含 12-16 22:00 至 12-17 19:00 的预测核验记录）；如需完整回退应按批次配套恢复备份并使用同批旧镜像，且需同时回退网关/前端（本轮未启动旧网关/前端做浏览器端到端，仅验证数据库耦合的 user/prediction 服务）。
- 证据：`runtime/i9c/rollback-drill.json`、`rollback-health.json`、`rollback-delta.json`、`rollback-*.log`、`rollback-health-*.log`。

### 6.6 清理与结论

- 隔离容器（`aistock-i9c-mysql/user/prediction/gateway`）、网络 `aistock-i9c-net`、临时环境文件/密码/临时账号文件均已删除；未连接生产写入、未覆盖现用卷、未发真实推送/邮件/付费调用；生产四库保持原状。
- 清单 19 可验收项：备份编码/校验、配置、模型制品、行业快照、恢复对照与完整性、恢复后登录回看、旧镜像回退与成套恢复演练、耗时与增量差异均已记录；边界：完整行情库未在 1GB 隔离实例重跑、旧网关/前端未组合启动、真实推送/邮件保持关闭。清单 19 勾选并保留上述边界说明。
