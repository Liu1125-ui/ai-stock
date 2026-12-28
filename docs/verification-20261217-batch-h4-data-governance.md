# 2026-12-17 H4 数据治理验收记录（证券元数据、行业快照版本登记与跨源历史对账）

按用户“继续”的要求，在 H3 之后继续完成 P1 数据治理：补充证券目录的市场/证券类型/上市退市日期元数据并回填 BaoStock 上市日期；建立行业分类快照与成员表的版本登记并导入当前 2026-12-14 快照；对 Tushare 收盘暂存与 BaoStock 日线做 9 个交易日的跨源历史对账。**未新增退市样本或历史行业成分，未改变预测输入、模型实验、40 项业务边界和既有行情读取口径；未执行 `git commit`。**

## 一、升级内容

1. **证券目录元数据（V34）**：`instrument` 新增 `market`、`security_type`、`ipo_date`、`out_date`、`metadata_refreshed_at`。按代码前缀与类别回填：SH/SZ 股票 `STOCK`、`SHI000300` `INDEX`、`SHE510300`/`SZE159919` `ETF`、2 只港股 `HK_STOCK`、`DEMO-001` `DEMO`；`market` 为 SH/SZ/HK/DEMO。
2. **BaoStock 上市日期/状态同步**：`scripts/sync_stock_directory.py` 从 `query_stock_basic` 同时读取 `ipoDate`、`outDate`，活跃股票写入 `ipo_date`、`out_date=NULL`、`market`、`security_type='STOCK'` 和刷新时间；仅接受 `type=1,status=1` 的 A 股，仍不把退市股票写入活跃目录。
3. **行业分类快照版本登记（V34/V35）**：新增 `industry_snapshot` 与 `industry_snapshot_member`；`scripts/import_industry_snapshot.py` 校验 TSV、计算 SHA-256、生成确定性快照编号并导入快照/成员；旧 `CURRENT` 自动置为 `SUPERSEDED`。当前文件仍为 16/22 的读取源，数据库登记用于版本追溯，不改现有读取结果。
4. **跨源历史对账**：`scripts/reconcile_tushare_close.py` 对 `tushare_close_stage` 每个 STAGED 日期，将该日 Tushare 收盘与 BaoStock 同源历史中的当日 RAW 日线按证券对齐，比较 OHLC（绝对阈值 0.011 元）与成交量（相对 0.1%、绝对 1 股）；输出 `runtime/h4/reconcile-report.json`。
5. **无 Java 业务逻辑改动**：未改 `MarketSnapshotService`、选股/行业/排行/情绪、数据质量、预测或用户服务；只新增两份迁移资源与数据治理脚本。

## 二、验收结果（2026-12-17 06:40–06:55）

- **目录**：`instrument` 5232 只 = SH 2322 + SZ 2907 + HK 2 + DEMO 1；其中 `STOCK` 5226 只、`ETF` 2、`INDEX` 1、`HK_STOCK` 2、`DEMO` 1。BaoStock `query_stock_basic` 返回 5223 只活跃 A 股并全部更新 `ipo_date`（5223 只）；目录中另有 3 只 *ST（SH688121、SH688496、SZ002717）未在 BaoStock 当前目录返回，`ipo_date` 留空，不猜测；`out_date` 全为 NULL，**未加入退市样本**。本次目录同步新增 2 只活跃股票（目录由 5230 增至 5232）。
- **行业快照**：`industry-2026-12-14-48813fbdb6c8`，标准“证监会行业分类”，来源 baostock，`content_hash=48813fbd…e262224`，5223 行/5223 成员；目录 5232，匹配 5223，未分类 9 只（3 个基准/ETF、2 只港股、1 个 DEMO、3 只 *ST）；行业分类覆盖率 5223/5232（99.83%）；旧文件 5223 行全部匹配，不再有“文件代码不在目录”的 2 个失效项。**不提供历史快照成员回填**。
- **跨源历史对账**：9 个 STAGED 交易日（2026-12-04、12-07、12-08、12-09、12-10、12-11、12-14、12-15、12-16）；总重叠 **45,639** 个证券日，OHLC 超阈差异 **0**、成交量超阈差异 **0**。12/16 当日 BaoStock 已有 3895 只、重叠 3893 只、差异 0（随后 BaoStock 继续补采）；报告见 `runtime/h4/reconcile-report.json`。
- **16 行业轮动**（`runtime/item16/run_item16.py`，`ITEM16_UI_OK`）：扫描 5226、参与 5215、缺失 11、83 个行业分组、组内 5213 只、excluded=0；页面“行业比较样本 5213 / 全目录 5226（99.8%）”；375px 无横向溢出。H3 时点为 5215/5224（目录新增 2 只未上市/无行情股票后分母增加）。
- **38 数据质量口径**：SH 2313/2322（缺 9）、SZ 2904/2907（缺 3）、HK 0/2；H3 时点为 SH 2313/2321（缺 8）、SZ 2903/2906（缺 3）；分母变化来自新增 2 只目录股票与 3 只 *ST 目录差异，未改变覆盖/缺失对账规则。38 未重跑整页浏览器，按相同 SQL 口径复核。
- **12/16 全量覆盖**：H4 目录 5232 只、当日有日线 5219 只（99.75%）；H3 时点为 5230 目录/5216 只（99.73%）；新增 2 只无行情股票使分母增加，验收末段 BaoStock 补采又补入 3 只（覆盖数由 5216 增至 5219）。
- **兼容性**：V34/V35 在 H4 行情容器启动时成功；H3 的 Tushare 全市场收盘回退与快照逻辑未改；16 浏览器通过；`MarketDataQuality`/预测/用户服务代码未改。

## 三、测试与部署

- Python 元数据脚本：`python -m unittest scripts.test_sync_stock_directory` **4/4 通过**；行业导入、跨源对账以生产只读/受控写入实际运行并通过；新增 `scripts/import_industry_snapshot.py`、`scripts/reconcile_tushare_close.py` 与 `runtime/h4/reconcile-report.json`。
- 后端全量：沿用 H3 的 **1114 项（1 跳过）**；H4 未改 Java 业务代码，未重新跑全量；H4 仅新增迁移并在生产执行；前端沿用 H3 **175 文件 837 项**，未改前端；16 浏览器复跑通过。
- 部署：行情切换到 `aistock/stock-market-service:batch-h4-20261217`（`sha256:be612b85…`）；前端仍 H3（`88066…`），用户/网关仍 H2；行情服务健康；`MARKET_TUSHARE_CLOSE_PUBLISH_ALL=true` 保持。
- 备份/回滚：H4 前行情库备份 `runtime/batch-h4/backup/before_stock_market.sql`（989,948,593 字节，SHA-256 `d28e54b3…`）、`before-state.json`（V33、34707 版本、1673 Tushare、12/16 有 5217 只）；旧镜像 `batch-h3`（`1a08e…`）。回滚可切回 H3 镜像，但 V34/V35 已添加列/表，旧代码按 `SELECT *` 读取可兼容；如需完全回到 H4 前数据，需恢复备份（未执行完整恢复演练）。
- 实施记录：V35 首次上线因“父表先转排序规则、子表外键仍为旧排序规则”失败；已改为先删除成员外键、两张表统一转 `utf8mb4_unicode_ci`、再恢复外键，清理失败迁移记录后重新部署，V35 成功。最终无失败迁移残留。
- 清理：16 验收临时账号已清理（accounts=2）；未触发付费 MaaS、未外发邮件、未执行 `git commit`。
- **论文/文档**：论文 H4 同步后仍 **57 页、16 图、14 表**，目录 47 条与 PDF 页码 0 处差异；正文段落约 40,549 字符、中文汉字约 29,839 字（仅供参考）；同步记录 `论文/论文同步记录_20261217_H4批.md`，备份 `论文/历史版本/…_H4批同步前/稿_20261217`；H 批记录、40 项、pending、implementation-status、README、答辩准备要点已同步；AIGC/PaperOK/答辩表仍待重新检测后刷新。

## 四、保留边界

- **仍无退市股票/历史成分**：目录是当前活跃证券 + 3 个基准/ETF + 2 只港股 + DEMO；`out_date` 全空；3 只 *ST 无 `ipo_date`；不能据此做历史全市场无生存者偏差评价。本次只让未来具备承接退市/历史成分的字段，未伪造数据。
- **行业历史未回填**：数据库已有快照与成员表，但只有 2026-12-14 这一个 CURRENT 快照，16/22 仍读取静态文件；没有历史分类成员，不能回填历史行业归属；22 仍不做估值日与快照日新鲜度拦截。
- **跨源对账范围有限**：只覆盖 Tushare 已暂存的 9 个交易日（首个交易日 2026-12-04），并非全历史逐日双源对账；对账是离线只读脚本，未变成每日自动任务；Tushare 权限/配额、仅当前收盘回退的边界不变。
- 38/14/15 未重跑整页浏览器；16 已复跑；目录新增 2 只无行情股票使 16/38 分母变化已记录。数据许可/再分发、AIGC/PaperOK/答辩表、真实手机/完整回滚等边界不变。 H5 已将 16/22 行业读取切到版本化快照表；H5 记录见 [H5 行业快照切库验收记录](verification-20261217-batch-h5-industry-db.md)；H6 起 38 分项，H4 的 38 覆盖数按实际 covered 修正为 SH 2313/2322、SZ 2904/2907（行情库有日线仍 5219/5232）。
