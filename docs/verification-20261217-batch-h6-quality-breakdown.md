# 2026-12-17 H6 数据质量分口径验收记录

按“下一步”要求，在 38 数据质量中增加**按证券类型拆分**（股票/ETF/指数/港股/演示/其他/未知），保留原有总口径不变，并同步接口、前端展示、严格校验与测试；同时按 38 的实际 covered 口径（排除停牌）核对 12/16 覆盖，修正此前 H4/H5 记录中把行情库原始 bar 数当作 38 覆盖数的偏差。**未改预测、模型实验、行业读取、40 项业务边界；未新增迁移；未执行 `git commit`。**

## 一、改动

1. **后端 38**：`MarketDataQuality.Row` 增加 `securityType`（旧 7 参构造默认 `UNKNOWN`）；`calculate` 增加 `TypeCoverage` 列表 `bySecurityType`，按 `STOCK/ETF/INDEX/HK_STOCK/DEMO/OTHER/UNKNOWN` 固定顺序输出分项 `expected/covered/missing/coveragePercent`；总口径 `expected/covered/missing/coveragePercent` 与 `reasons/missing` 不变，分项之和与总口径对账。
2. **接口**：`QualityReport` 增加 `bySecurityType`；旧 13 参构造保留（空列表）供历史测试；`AdminMarketReadRepository` 查询补充 `i.security_type`。
3. **前端**：`marketQuality.ts` 严格校验分项（类型枚举/顺序/唯一、分项计数与覆盖率、分项合计=总数、空市场必须为空）；`DataQualityPage.vue` 增加“按证券类型拆分”列表（`data-test="quality-by-type"`、`quality-type-STOCK` 等），并加 `securityTypeLabel`。
4. **测试**：`MarketDataQualityTest` 新增分项对账用例；`marketQuality.test.ts` 增加未知类型/顺序/合计/覆盖率/缺数等拒绝用例；`DataQualityPage.test.ts` 增加股票/指数分项展示断言；原总口径用例全部保留。

## 二、38 实际口径（2026-12-17 生产库，2026-12-16）

- **SH**：期望 2322（STOCK 2320、ETF 1、INDEX 1）；覆盖 **2313**（STOCK 2313、ETF 0、INDEX 0）；缺失 **9**；总覆盖率 **99.61%**。
  - 按类型：STOCK 2313/2320（7 缺，99.70%）；ETF 0/1（1 缺，0.00%）；INDEX 0/1（1 缺，0.00%）。
- **SZ**：期望 2907（STOCK 2906、ETF 1）；覆盖 **2904**（STOCK 2904、ETF 0）；缺失 **3**；总覆盖率 **99.90%**。
  - 按类型：STOCK 2904/2906（2 缺，99.93%）；ETF 0/1（1 缺，0.00%）。
- **HK**：期望 2（HK_STOCK 2）；覆盖 0；缺失 2；覆盖率 0.00%。
- 说明：12/16 行情库“有日线”证券为 **5219/5232**（含停牌/基准等）；38 的 covered 要求 `trade_status=1` 且 OHLC 有效，因此 SH/SZ 的 38 覆盖合计为 **5217/5229**（SH 2313 + SZ 2904），与“有日线”不同；H4/H5 记录中 38 的 2314/2322、2905/2907 是行情库 bar 近似，**本记录以 38 API 实际口径为准**。H4/H5 记录的 12/16 原始覆盖 5219/5232 不变。

## 三、测试与部署

- 后端非 MySQL 全量 **1116 项**（1 历史跳过；market **235**，新增分项用例）；用户隔离 MySQL 370、前端 175 文件 837 沿用；`MarketDataQualityTest`/`AdminMarketQualityHttpTest` 定向通过。
- 前端 `marketQuality.test.ts`、`DataQualityPage.test.ts` 通过；`vue-tsc` 通过；`vite build` 成功。
- 38 页面浏览器验收：`runtime/h6/ui_h6.cjs` → `H6_UI_OK`；临时管理员登录后查询 SH 2026-12-16，`[data-test="quality-by-type"]` 显示“股票 2313/2320、ETF 0/1、指数 0/1”，再切 HK 显示“港股 0/2”；截图 `runtime/h6/h6-quality-sh.png`，报告 `runtime/h6/ui-report.json`；验收后账号清理（accounts=2）。
- 备注：另尝试复跑 G 批整页验收，但在 34 每日复盘生成处等待超时（数据/时间条件，与 38 无关），未到达 38 区块；该次清理正常（accounts=2、tempLeftovers=0），不据此宣称 G 全通过；38 以本次专门脚本与后端/前端测试为准。
- **口径更新（H13，2026-12-17）**：H6 当时 38 为“全部非演示证券”；H13 改为当前 **ACTIVE** 口径（SH 2320、SZ 2906、HK2；covered 5217、missing 11、99.79%）；16 改为 ACTIVE（5223/5217/6）。H6 数字保留为当时口径，当前以 [H13 记录](verification-20261217-batch-h13-active-universe.md) 为准；H6 的 `ui_h6.cjs` 旧 2313/2320 断言被 H13 取代。
- 部署：行情 `batch-h6-20261217`（`72ca1…`）+ 前端 `batch-h6-20261217`（`a2ba0…`）；用户/网关仍 H2；配置检查 `diffs={}`；无新迁移（V35 仍最新）。
- 备份/回滚：H6 不改数据库；回滚切回 H5 行情（`4f07c…`）/H6 前前端（`88066…`）；无数据库恢复。
- 验收后清理：临时账号/公告/组合数据按 G/16/22 既有清理；无测试容器；未触发付费 MaaS/真实邮件；未执行 `git commit`。

## 四、保留边界

- 分项口径不改变总口径与原因分类；`UNKNOWN` 仅用于旧数据/测试缺省，不用于生产已知证券。
- 38 仍是“该市场全部非演示证券”；股票/ETF/指数/港股分项用于解释，不把基准/ETF 从总口径剔除。
- 14/15 未重跑整页浏览器；H6 未改行业读取；退市/历史行业源仍未接入；H7 重试探测结论见 [H7 探测记录](verification-20261217-batch-h7-delisted-probe.md)。AIGC/PaperOK/答辩表仍待重新检测。
