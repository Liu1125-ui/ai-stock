# 2026-12-17 H13 当前业务统一 ACTIVE 口径（16/38）

按“选最科学的方法、最适合身份的方案”，确定并实施：**当前市场计算只统计 ACTIVE 证券；退市/历史行业独立保存；不切换申万、不追商业数据库、不做 146 代码映射核心工作；论文按用户指示暂缓同步。**

## 一、为什么选这个方案

- **科学性**：16 行业轮动是“当前可投资股票”的行业比较，38 是“当前市场数据覆盖”审计；把已退市证券算进期望/分母，会把已终止上市、不再要求有当前行情的证券记为缺失，低估覆盖率，也不符合当前可投资域。故当前 16/38 只统计 `listing_status='ACTIVE'`；退市证券单独在 `public_delisted_security` 中审计（371 只）。
- **身份适配**：本科毕业设计以“可解释、可复现、不越界”为准；继续用证监会当前快照、公开交易所/申万源，不依赖 CSMAR/Wind/Choice 账号，不贸然把 16/22 切到申万，不把 146 个未解析申万代码当核心任务；历史行业 as-of 查询保留为后续/边界，不宣称已接入。
- **稳定性**：只改 16/38 的“当前域”过滤，不改行业标准、不改预测/模型、不改历史表；22 持仓/行业风险不变。

## 二、改动与验证

- `MarketSnapshotService` 目录/最新日期/日线查询增加 `listing_status='ACTIVE'`；`AdminMarketReadRepository` 38 查询增加 `i.listing_status='ACTIVE'`。
- 后端 market 模块测试：`mvn -q -pl stock-market-service -am -DfailIfNoTests=false test` → exit 0（含 MarketScreen/数据质量相关测试；日志中 Tushare 调度/TLS 类告警为测试环境无关）。
- 部署：行情 `batch-h13-20261217`（`8e677…`），配置检查 `diffs={}`，`DEPLOY OK`；前端/用户/网关未变（H6/H2/H2）。
- **16 复核**：`runtime/item16/run_item16.py` → `ITEM16_UI_OK`；`scanned=5223`、`participated=5217`、`missing=6`、83 组、组内合计 5215、excluded=0；行业比较样本 5215/全目录 5223（99.8%）；临时账号清理 `accounts=2 tempLeftovers=0`。
- **38 口径**（ACTIVE，2026-12-16）：
  - 期望 **5228**（SH 2320 = STOCK 2318+ETF1+INDEX1；SZ 2906 = STOCK 2905+ETF1；HK 2）；
  - covered 仍 **5217**（SH 2313、SZ 2904、HK 0，来自 H6 实测）；missing **11**（SH 7、SZ 2、HK 2）；覆盖率 **99.79%**；
  - SH STOCK 2313/2318（99.70%）、ETF 0/1、INDEX 0/1；SZ STOCK 2904/2905（99.93%）、ETF 0/1；HK 0/2。
  - 3 只已退市 *ST 不再计入 38 当前期望；38 浏览器未重跑（H6 脚本的旧 2320/2906 断言已被本口径取代），以后端测试 + SQL 期望核对为准。
- **22**：持仓/行业快照未变，不受影响。
- 测试数：market 模块通过；未重跑全量 1116/前端 837；前端无改动；账号 2；无测试容器。

## 三、口径变化（相对 H6/H12）

- H6/H12 的 38 是“全部非演示”：SH 2322、SZ 2907、HK 2、missing 14；本批改为 ACTIVE：SH 2320、SZ 2906、HK 2、missing 11；covered 5217 不变。
- 16 从 scanned 5226/missing 9 改为 **5223/6**；participated 5217、83 组、5215 不变。
- H6 的历史记录保留为当时口径；**以 H13 为当前口径**；后续论文同步时需一并说明。

## 四、边界与后续

- 16/22 仍用 **证监会 2026-12-14**；申万历史仍只在独立表，未切标准；146 个未解析申万代码不阻塞当前业务；历史 as-of 查询未上线。
- 退市登记 371 只、申万历史 12,944 行、分类树 512、映射 407 保留；每日 20:30 刷新任务保持。
- 论文按用户指示未改；H13 只更新工程记录；后续论文同步时补 H13 口径变化。收尾：自动任务已串联导入、38/22 浏览器通过、全量 1116/837 通过。
- 若未来要按历史日期判断上市状态（as-of），需要另行设计 point-in-time；当前只按当前 ACTIVE。

## 五、收尾结果（2026-12-17 晚）

- **自动任务已闭环**：`scripts/refresh-public-sources.ps1` 现在先刷新快照、再执行 `scripts/import_public_sources.py` 写独立表；通过任务运行验证：`snapshot=20261217T102027Z`、`Last Result=0`、DB `public_delisted_security` 371、`sw_industry_history` 当前快照 12,944（版本表累计 25,888 = 2 个快照）、`sw_industry_node` 512/快照、`sw_industry_code_map` 407/快照；`imported_at` 已更新。当前任务下次 20:30。
- **38 浏览器验收**：`runtime/h13/ui_h13.cjs`（由 H6 脚本复制，断言改为 ACTIVE 口径）→ `H6_UI_OK`；SH 分项显示“股票 2313/2318（缺 5）、ETF 0/1、指数 0/1”，HK“港股 0/2”；截图 `runtime/h13/h13-quality-sh.png`；临时账号清理 `accounts=2`。
- **22 浏览器验收**：`runtime/item22/run_item22.py` → `ITEM22_UI_OK`；行业风险 AVAILABLE、证监会 2026-12-14、2 个行业、覆盖率 100%、375px 无溢出；清理 `accounts=2 portfolioRows=0`。
- **全量测试**：后端 `mvn -B -Pcli-build test` → `BUILD SUCCESS`，**1116 项、1 跳过**；前端 `vitest run` → **175 文件 / 837 项全部通过**；H13 改动只在 market 模块，16/22/38 浏览器均通过。
- **状态**：账号 2；无测试容器；未执行 `git commit`；论文按用户指示未同步 H13（仍 H12 60 页），后续需要时再补。
