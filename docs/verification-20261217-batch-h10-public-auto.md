# 2026-12-17 H10 A 方案第一阶段：公开数据源自动刷新快照与对账

按“实行 A 方案”的要求，保留 16/22 当前**证监会行业分类**口径，另建独立的公开数据源自动刷新：交易所退市清单 + 申万官方历史行业分类 + 申万分类树；保存不可变快照、hash 与对账结果。**未写业务表、未改 16/22 读取、未切行业标准；用户已同意公开源引用与每日刷新任务，已创建本机计划任务；未执行 `git commit`。**

## 一、本次执行

- 脚本：`runtime/h10/refresh_public_sources.py`；入口 `scripts/refresh-public-sources.ps1`；说明 `runtime/h10/README.md`。
- 快照目录：当前 `runtime/h10/snapshots/20261217T100239Z/`（另有 095425、095846 历史快照）；`latest.json`、`state.json`；日志 `runtime/h10/refresh.log`。
- 数据获取（AKShare 1.20.70，公开页面，无账号、无手工文件）：
  - 上交所 `stock_info_sh_delist` 163 行 + 深交所 `stock_info_sz_delist` 214 行 → 归一化 **377 行**（SH/SZ，含公司代码、简称、上市日期、终止/暂停上市日期、来源）；
  - 申万 `stock_industry_clf_hist_sw` → **12,944 行**、**5,946 个证券**、553 个行业代码；`start_date` 1990-01-01 至 2026-12-11，`update_time` 最晚 2026-12-16；
  - 申银万国行业分类树 `stock_industry_category_cninfo('申银万国行业分类标准')` → 512 个节点（代码/名称/分级/父类/终止日期），供后续代码→名称映射；
  - 对账：当前目录 5,226 只 STOCK 全部在申万历史中至少出现一次（overlap=5226，missing=0）；BaoStock H7 343、Tushare H8 347 仅作数量对照，未逐代码对齐。
- 首次快照文件 hash：`delisted.json` `e035a50d…`、`sw-history.json` `b9a0be15…`、`sw-classification.json` `0d9468e0…`、`reconciliation.json` `9cdfa52d…`；每次详见各自 `manifest.json`；重复运行只新增快照，不覆盖旧快照。

## 二、当前口径与边界

- **16/22 当前继续用证监会 2026-12-14 快照**；本次没有切换行业标准、没有改页面或论文现有 16/22 数字；退市/历史行业均未写 `instrument`/`market_*`/`industry_snapshot` 等业务表。
- 交易所两列日期名不同（上交所“暂停上市日期”、深交所“终止上市日期”），已保留原始列名 `delistDateColumn`，后续接入前需核对统一 `delist_date` 口径。
- 申万历史只有行业代码/开始日期/更新时间，没有名称/结束日期；名称需与分类树映射，结束日期需用同一股票下一条 `start_date` 推导；当前仅存快照，不做未经验证的映射。
- AKShare 是公开网页封装，不是交易所/申万正式 SLA API；存在 TLS 警告、页面改版和字段变化风险；正式接入需重试、超时、hash 对比、告警与人工复核；不转发原始数据，论文/答辩注明来源。
- H10 未写业务表、未改生产；测试数保持 1116/837；生产仍 H6（行情/前端 `batch-h6-20261217`、用户/网关 H2、V35；账号 2、公告 0、审计 1）。

## 三、用户确认与定时任务

- 用户已确认：**同意公开源引用**（引用 AKShare/交易所/申万官网，不转发原始数据）、**同意创建每天 20:30 的自动刷新任务**、16/22 继续用证监会（A 方案）。
- 已创建本机 Windows 计划任务：`AStock-PublicSources-Refresh`；触发：每天 20:30；动作：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File E:\aiStock\项目代码\stock-system\scripts\refresh-public-sources.ps1`；Status=Ready，Next Run=2026/12/17 20:30。
- 首次通过任务测试时失败（Last Result=1）：PowerShell 5 把 Python 的 TLS 警告 stderr 当 NativeCommandError；已改为 `PYTHONWARNINGS=ignore` + `cmd /c` 重定向；任务现已串联“刷新快照 → 导入独立表”，18:20 任务验证 Last Result=0（快照 `20261217T102027Z`、DB 导入成功），最新以 `runtime/h10/latest.json` 为准。
- 你不需要再提供文件/账号；无其他操作。

## 四、下一步（待确认后）

- 定时刷新已创建并测试通过；下一步建立独立历史表（退市登记、申万历史成员、分类树）与导入/对账，先只读验证，再决定 16/22 是否切申万；
- 每日刷新只新增快照，不覆盖旧快照、不写业务表；
- 不把申万历史与证监会当前混用；历史行业研究使用独立标准并注明。
