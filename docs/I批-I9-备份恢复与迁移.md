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
