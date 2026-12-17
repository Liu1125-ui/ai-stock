# 2026-12-17 H3 数据获取升级验收记录（Tushare 全市场收盘回退与全市场覆盖标识）

按用户“帮我升级吧”的要求，在 H/H2 之后针对股票数据获取做了 P0 级升级：把已有的 Tushare 收盘暂存从 6 只金丝雀扩展为**可配置的全市场收盘回退/提速**，并让全市场快照读取 BaoStock/Tushare 的最新当前头；同时给 16 行业轮动增加“比较样本/全目录”覆盖率与“部分快照”标识。**未改变模型实验、预测输入必须使用 BaoStock 同源头、40 项业务边界、用户库 V22、行情库 V33；未执行 `git commit`。**

## 一、升级前的问题（实测）

- 12/16 收盘后 BaoStock 限速补采：`MARKET_CATALOGUE_BACKFILL_BATCH=9`、`PENDING=12`、20:00 开始，2026-12-17 05:30 左右 12/16 只有约 3526 只有日线（约 67%）；SH 约 994/2321、SZ 约 2465/2906；缺 SH600（740）、SH601（224）、SH603（359）、SZ301（434）等。
- 显式每日计划只有 `MARKET_PLAN_INSTRUMENTS` 6 只；其余靠后台补采；`TaskWorker` 单线程领取，提高 batch 不能直接提速。
- Tushare 收盘暂存已有 `tushare_close_stage`（12/16 暂存 5215 行），但 `TushareClosePublisher` 的 scope 只来自 `MARKET_TUSHARE_READ_CANARY`（6 只），且 `closeHead` 只接受 `provider='tushare'` 的当前头；因此 Tushare 只有 54 个版本（9 个交易日 × 6 只），不是全市场备源。
- 选股/行业/排行/情绪使用的 `MarketSnapshotService` 只读 `h.provider='baostock'` 的当前头；即使 Tushare 补齐收盘，全市场功能看不到。
- 16 行业轮动在 12/16 只有 82 组、2745 只可比，`excluded=0` 容易被理解为全市场；实际参与 2747/5224（52.5%）。

## 二、升级内容

1. **Tushare 全市场收盘发布（可配置）**：`TushareClosePublisher` 新增 `MARKET_TUSHARE_CLOSE_PUBLISH_ALL`（默认 false，保持金丝雀）；启用后从 `instrument` 中读取 `demo_only=false`、`listing_status=ACTIVE`、`name_verified=true` 的 SH/SZ 证券作为 scope（升级时 5224 只）。
2. **跨源收盘回退**：`TushareCloseLedger.closeHead` 接受 `baostock` 或 `tushare` 当前头（优先 Tushare）；当某股只有 BaoStock 头时，以 BaoStock 完整历史为 base 追加已验证的 Tushare 当日收盘，创建新的 Tushare RAW 头；Tushare 头已存在时按其 revision 追加。新 Tushare 头的 `expectedRevision=0`；原 canary 路径不变。该路径仅用于**收盘回退**，历史基座仍是 BaoStock。
3. **跨源一致性校验**：升级前先用 12/16 暂存与当日已发布 BaoStock 12/16 同日对比：重叠 **3562 只**，开盘/最高/最低/收盘差异 >0.011 元 **0 只**，成交量差异 >0.1% **0 只**；暂存批次 5215 行、字段/单位/日期由既有 `TushareDailyBatchClient` 校验。
4. **全市场快照读取最新当前头**：`MarketSnapshotService` 对每只证券按“覆盖日新→发布时间新→Tushare 优先→revision 新”选**唯一**当前头（Baostock 或 Tushare，不混入同一条序列）；选股、行业轮动、排行、情绪共用该快照。
5. **覆盖率与部分快照标识**：`MarketScanner.vue` 增加“行业比较样本 X / 全目录 Y（Z%）”，低于 95% 时显示“当前为部分快照，未覆盖股票不参与行业轮动比较”；`item16` 浏览器验收增加该说明的断言。
6. **配置/无迁移**：行情服务增加 `MARKET_TUSHARE_CLOSE_PUBLISH_ALL=true`；无数据库迁移（仍 V33/V22）；Tushare 密钥仍只读挂载，未写入代码/日志。

## 三、升级后实测（2026-12-17 05:43–05:50）

- Tushare 全市场发布：scope 5224 只；`Tushare` 版本由 54 增至 **1673**；12/16 有日线证券 **5216/5230（99.73%）**：SH **2313/2321**、SZ **2903/2906**；仍缺 14 只 = 2 只港股、1 只 DE、3 个行业/ETF 基准（SHE510300、SHI000300、SZE159919）、以及若干停牌/新上市/ST 类股票（如 SH600180、SH603183、SH603213、SH603359、SH688121、SH688496、SZ002717、SZ301611 等）。
- `instrument_data_head` 当前头：BaoStock 5223 + Tushare 1623（部分股票双头；全市场读取按规则取一个，不拼接）。
- 16 行业轮动（`runtime/item16/run_item16.py`，`ITEM16_UI_OK`）：**83 个行业分组、5213 只可比、参与 5215/5224、缺失 9、excluded=0、覆盖率 99.8%**；页面新显示“行业比较样本 5213 / 全目录 5224（99.8%）”；375px 无横向溢出；截图 `runtime/item16/screenshots/item16-industry-rotation.png`。
- 数据质量口径：SH 2313/2321（缺 8）、SZ 2903/2906（缺 3）、HK 0/2；缺口由 1328 降至 8（沪市）；行业分类仍为 5221/5230（9 只无分类、2 个失效文件代码），分类口径未变。
- 预测输入/历史预测仍只认 BaoStock `provider='baostock'` 当前头（`ForecastInputRepository` 未改），因此 Tushare 回退只服务全市场收盘查看/选股/行业/排行/情绪与数据质量，不改变模型输入、模型实验与历史核验。

## 四、测试与部署

- 后端非 MySQL 全量：common 67、gateway 122、user 185、market **233**（1 历史跳过）、prediction 260、scheduler 152、notification 95，共 **1114 项，0 失败、1 跳过**（`runtime/batch-h3-backend-full-tests.log`；H2 1112，新增 `TushareClosePublisherTest` 的全市场 scope 与 BaoStock base 用例）。
- 用户隔离 MySQL：沿用 H2 全量 **370 项通过**；H3 未改用户服务/未新增用户迁移，未重复启动隔离 MySQL。
- 前端全量：**175 文件 837 项**（`runtime/batch-h3-frontend-full-tests.log`；H2 836，新增 MarketScanner 覆盖率/部分快照用例）；`vue-tsc --noEmit` 通过；`vite build` 成功。
- Tushare 既有外部夹具边界保留：行情全量 MySQL 中 3 个 Tushare 外部夹具类仍为 4 失败/3 跳过，不计入本次功能回归；本次全市场发布会话另由生产 12/16 真实暂存与 5216 覆盖验证。
- 部署：`batch-h3-20261217` 行情（最终 `sha256:1a08e…`）与前端（`sha256:88066…`）；用户/网关仍 H2（`c03d2…`/`74297…`），行情之外的业务服务未动；配置检查 `diffs={}`（行情仅新增 `MARKET_TUSHARE_CLOSE_PUBLISH_ALL=true`）；健康检查通过。
- 备份/回滚：升级前行情镜像 `aistock/stock-market-service:batch-h-20261217`（`b0edb…`）、行情库备份 `runtime/batch-h3/backup/before_stock_market.sql`（933,409,575 字节，SHA-256 `117b780a…`）、状态 `before-state.json`（V33、32716 版本、54 Tushare、12/16 有 3526 只）。回滚可先设 `MARKET_TUSHARE_CLOSE_PUBLISH_ALL=false` 或切回 `batch-h` 镜像并移除该 env；需要撤销 Tushare 版本/头时恢复行情库备份；未执行完整恢复演练。H3 只新增版本/头，旧 BaoStock 版本保留可读。
- 清理：16 验收临时账号已清理（accounts=2）；未触发付费 MaaS、未外发真实邮件、未执行 `git commit`。
- **论文/文档**：论文 H3 同步后 **57 页、16 图、14 表**，目录 47 条与 PDF 页码 0 处差异；同步记录 `论文/论文同步记录_20261217_H3批.md`，备份 `论文/历史版本/…_H3批同步前/稿_20261217`；H 批记录、40 项、pending、implementation-status、README、答辩准备要点已同步；AIGC/PaperOK/答辩表仍待重新检测后刷新。

## 五、保留边界

- Tushare 仍是受权限/配额约束的数据源；全市场收盘回退依赖每日 20:00 前后 `tushare_close_stage` 成功暂存（12/16 已暂存 5215 行）；BaoStock 仍是历史基座与日常增量主源，Tushare 失败时退回 BaoStock 限速补采，不能保证当日全市场一定在盘前齐。
- 仅当前/近期收盘；不提供盘中实时；跨源仅做当前收盘追加与同日价格/成交量核对，未做全历史逐日双源对账；新 Tushare 头的历史来自 BaoStock，来源字段分别保留。
- 行业分类仍是 2026-12-14 静态快照、仅当前 83 组/5221 覆盖；9 只无分类、2 个失效代码；不提供历史行业成分；16/22 不做历史回填；22 仍不做估值日与分类快照日的新鲜度拦截。
- H4 已在数据库中登记当前行业快照与 5223 条成员（`industry-2026-12-14-48813fbdb6c8`）并补充证券类型/上市日期；但 16/22 仍读静态文件、历史成员未回填，详见 [H4 数据治理验收记录](verification-20261217-batch-h4-data-governance.md)。
- 共享快照也用于排行/情绪（14/15）与数据质量（38）；本次仅重跑选股/行业（16）整页浏览器，14/15/38 未重跑整页浏览器，由后端全量测试与行情库口径复核；C 批/G 批原浏览器记录保留为当时时点值。
- 仍无退市股票/历史成分，当前目录存在生存者偏差；目录仍是当前 ACTIVE 证券，数据质量期望包含 3 个基准/ETF、2 只港股和 1 个 DE 演示。
- 数据许可/再分发、AIGC/PaperOK/答辩表刷新、完整回滚演练、真实手机等边界不变；未执行 `git commit`。
