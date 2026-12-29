# A 批（模拟交易复盘）升级前现状盘点（脱敏）

版本 V1.0 · 2026-12-16 · 只读盘点，未改动数据

盘点对象：`项目代码/stock-system` 的模拟账户（07）、模拟交易复盘（10）、预测成绩单（30）、历史预测回放（31）相关实现。本记录只保留接口、路由、表结构、版本号和汇总数量，不含邮箱、昵称、密码、令牌、Cookie、会话编号或任何个人流水内容。

## 1. 版本控制核实

| 项 | 结果 |
|---|---|
| 仓库根 | `E:/aiStock/项目代码/stock-system/.git`（`E:/aiStock` 本身不是 Git 仓库） |
| 当前分支 | `codex/sdd004-market-refresh` |
| 最近提交 | `8d30582 docs: 记录自选自动取数联调起点` |
| 未提交修改 | 大量 `M`（含预测、用户、网关、算法与前端既有修改） |
| 未跟踪文件（`??`） | 297 项 |
| 模拟账本核心源码 | `frontend/src/components/SimBook.vue`、`simulationReview.ts`、`api/simulation.ts`、`backend/.../PersonalStorage.java` 等均为 **未跟踪（未纳入版本控制）** |
| 用户服务迁移 | 已跟踪 6 个迁移；`V7__personal_storage.sql`、`V10`–`V13`、`V9` 等模拟/持仓迁移为 **未跟踪** |

结论：A 批改动前模拟账本相关源码和迁移文件尚未纳入 Git 跟踪，提交由项目负责人后续统一完成（本轮不执行 `git commit`）；变更前以本记录 + 文件副本留证。

## 2. 现行接口（升级前）

### 用户服务（经网关 `/api/v1`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/users/me/simulation-account` | 模拟账户：初始资金、版本、流水数、是否可改 |
| PUT | `/api/v1/users/me/simulation-account` | 设置/清除初始资金（仅空账本） |
| GET | `/api/v1/users/me/simulation-trades` | 本人全部模拟流水（含作废标记） |
| POST | `/api/v1/users/me/simulation-trades` | 追加流水（`requestId`+`expected` 幂等，单条追加/空账本可多条） |
| POST | `/api/v1/users/me/simulation-trades/void` | 作废最后一笔有效流水 |
| POST | `/api/v1/users/me/simulation-ledger/reset` | 归档并重置 |
| GET | `/api/v1/users/me/simulation-archives`、`/{archiveId}` | 归档列表与只读明细 |
| POST | `/api/v1/users/me/simulation-trades/imports/preflight`、`/imports` | CSV 预检与导入（仅空账本） |
| GET | `/api/v1/users/me/simulation-market-history` | 复盘用行情历史（按需加载） |

### 预测服务（经网关 `/api/v1`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/predictions/{id}` | 本人预测详情（含快照，未按 `hidden` 过滤） |
| GET | `/api/v1/predictions/{id}/verifications?page=` | 本人核验历史、当前版本、逐日核验点 |
| GET | `/api/v1/predictions/{id}/verifications/{version}` | 指定核验版本 |
| POST | `/api/v1/predictions/{id}/hide` | 从本人历史隐藏 |

内部接口（`/internal/**`，`X-Service-Token`）：预测服务当前没有按用户+预测编号查询的只读接口，用户服务没有预测服务 Feign 客户端与 `aistock.prediction.url` 配置。用户服务现有 `RawDailyClient`、`IndexDailyClient`、`MarketIdentityClient`（行情）为本次新增客户端参照。

### 前端入口与路由

| 路由 | 页面 | 模拟账本入口 |
|---|---|---|
| `/portfolio` | `PortfolioPage.vue` | 页面底部内嵌 `<SimBook :owner>`，无独立路由 |
| `/predictions` | `HistoryPage.vue` | 历史过滤、行内详情、成绩单、融合预览；支持 `?predictionId=` 深链 |
| `/market/:id/predict` | `PredictionPage.vue` | 预测提交与结果 |
| — | 无 `/simulation` 路由、无主导航入口 | 需新增 |

`App.vue` 主导航当前为 `/ /watchlist /portfolio /comparisons /predictions /ai /training /alerts /messages`；`App.test.ts` 精确断言该数组。

## 3. 数据表与迁移（升级前）

- 用户服务 Flyway 到 **V13**；`simulation_trade(user_id,seq_no,request_id,instrument_id,trade_date,qty,price_fen,fee_fen,note)` 无预测引用列、无创建时间列。
- `simulation_archive.snapshot_json` 保存旧 `Trade` JSON（`seq/id/date/qty/price/fee/note/voided`），无预测字段；升级后必须能读取旧归档。
- 预测服务 Flyway 到 **V25**；`forecast_request(prediction_id,user_id,operation_id,request_hash,model_id,instrument_id,horizon,state,error_code,model_json,snapshot_json,hidden,execution_generation,fencing_revision,created_at,expires_at,...)`；快照 `snapshot_json.input.originDate/originRawClose/rawVersionId/targetDates`，`snapshot_json.prediction.points[{step,targetDate,ratio,referencePrice}]`。
- 测试夹具 `AuthDatabaseFixture` 清表清单已含 `simulation_*` 五表；本批不新增表，无需改清单。

## 4. 部署环境快照（脱敏汇总）

| 项 | 值 |
|---|---|
| 运行栈 | `aistock-sdd001`（gateway / user / market / prediction / notification / scheduler / algorithm / nacos / mysql / frontend） |
| 镜像标签 | user/market/gateway/frontend `sim2-20261216`；prediction `migration1216`；notification `final1216`；algorithm `comparison-calendar-20261212`；scheduler `sdd001` |
| 用户库 | Flyway V13；`user_account` 2 行；`simulation_account/trade/trade_void/archive/import_operation` 均 0 行 |
| 预测库 | Flyway V25；`forecast_request` 21 行（SUCCEEDED 18 / FAILED 3）；`forecast_verification_version` 80 行 |

## 5. 现状能力与缺口（对照 A 批 07/10/30/31）

| 编号 | 已有 | 缺口 |
|---|---|---|
| 07 | 账户、流水、作废、归档、CSV、持仓页嵌入 | 无独立入口与主导航；跨账号隔离测试分散 |
| 10 | 预测快照与逐日核验、模拟账本流水 | 流水不能关联本人预测；无预测原点/版本/理由/登记时间；无复盘页；无模型误差/基线/模拟盈亏并列；无事前/补记标注 |
| 30 | 成绩单按股票/模型/天数/T+i 筛选，失败标注“统计可能不完整” | 无 T+1…T+5 分项与有效样本数；模型/基线未显式限定同批有效日期（当前各行自身两值均非空时计算） |
| 31 | 核验图、逐日明细 | 无逐日回放（原点→逐日实际与误差）、无暂停/上一步/重播，不满足“只读旧记录、缺失留空、禁止提前展示” |

## 6. 基线测试（升级前）

- 前端：`vitest run src/components/SimBook.test.ts src/pages/prediction-history/PredictionScorecard.test.ts src/pages/prediction/VerificationPanel.test.ts` → 3 文件 39 项通过。
- 本次未重跑全量 Maven；后端以新增/相关单测与隔离 MySQL 测试为准（见验收记录）。
