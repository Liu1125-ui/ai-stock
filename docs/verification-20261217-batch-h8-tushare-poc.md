# 2026-12-17 H8 Tushare 退市/历史行业接口只读 PoC 记录

按“可以，执行吧”的要求，用生产行情服务挂载的 **Tushare Token**（从容器 `/run/aistock-tushare/token` 只读读取，未打印、未写入报告）对退市清单和历史行业成员接口做只读 PoC。**未写入任何业务表、未改系统/目录/行情/行业读取；未执行 `git commit`。**

## 一、调用与结果

脚本：`runtime/h8/tushare_poc.py`；报告：`runtime/h8/tushare-report.json`；日志：`runtime/h8/tushare-poc.log`；端点 `https://api.tushare.pro`，POST `api_name/token/params/fields`，30 秒超时，不跟随重定向，报告与日志均脱敏 Token。

1. **`stock_basic(list_status='D')`**：**成功**（code=0），返回 **347 行**、`has_more=false`，字段 `ts_code/symbol/name/area/industry/market/list_date/delist_date`。
   - 样本：`T600018.SH` 上港集箱(退)（delist_date 20061020）、`920680.BJ` 广道退(退)（20260105）、`920305.BJ` 云创退（20260730）。
   - **注意**：347 行包含北交所 `.BJ` 与 `T` 前缀代码；不能直接等同于当前 SH/SZ A 股退市清单。
2. **`stock_basic(list_status='P')`、`stock_basic(list_status='L')`**：本次均返回 **code=40203（1次/小时频率限制）**，未取得行数；不代表无权限。
3. **频率限制复核**：等待 70 秒后单独重试 `stock_basic(D)`（`runtime/h8/tushare_delisted.py`、`delisted.json`）仍为 40203；**SH/SZ 过滤后的退市数量未取得**，因此不能把 347 当作当前 SH/SZ 退市数。
4. **行业历史成员接口**：`index_classify`、`index_member_all`、`index_member` 均返回 **code=40203“您没有接口访问权限”**（当前 Token 无申万行业分类/成分权限）；无法取得历史行业成员或 `in_date/out_date`。

## 二、结论

- **退市清单（Tushare 方向）**：`stock_basic(D)` 可访问且字段含 `list_date/delist_date`，是潜在的第二来源；但本次受 **1次/小时频率限制**，且返回含 BJ/T 前缀，必须做交易所/代码过滤、限速重试与分页/全量核对后才能与 BaoStock 的 343 只（H7：8000 行响应中的 type=1,status=0）比较；**本次未完成 SH/SZ 过滤计数与逐代码核对**。
- **历史行业成员（Tushare 方向）**：当前 Token **无权限**（三个接口均 40203）；因此 Tushare 目前不能作为历史行业来源；需要 **CSMAR/Wind/Choice 或申万官方** 等带生效日期的数据源，或提升 Tushare 权限后再验证。
- **现有数据源不动**：BaoStock 继续作为活跃/退市历史日线主源；Tushare 继续作为收盘回退/校验；当前行业快照（2026-12-14、5223 成员）继续作为 16/22 当前口径与回退；不覆盖、不混用、不伪造历史。
- **不接入**：本次无任何目录/行情/行业写入；不将 Tushare 347 行或 H7 343 只加入当前目录，不回填历史行业成员。

## 三、验证与边界

- 只读 API 调用；Token 未打印/未写入报告；无数据库/服务变更；H6 生产状态不变（行情/前端 `batch-h6-20261217`、用户/网关 H2、V35；账号 2、公告 0、审计 1；无测试容器）。
- **论文/文档**：论文 H8 同步后 **59 页、16 图、14 表**，目录 47 条与 PDF 页码 0 处差异；正文段落约 42,471 字符、中文汉字约 30,589 字（仅供参考）；同步记录 `论文/论文同步记录_20261217_H8批.md`，备份 `论文/历史版本/…_H8批同步前/稿_20261217`。
- 测试数保持后端 1116（1 跳过）、前端 175 文件 837；无代码/迁移/部署变化。
- 数据许可/再分发、Tushare 频率/积分、退市前历史/复权/停牌、历史行业成员生效日等边界仍需在正式接入前验证；AIGC/PaperOK/答辩表仍待重新检测。

H9 复核：Tushare 实际返回 1次/小时，H8 记录的 1次/分钟 已更正；H9 未完成对账，见 [H9 记录](verification-20261217-batch-h9-rate-limit.md)。

## 四、建议下一步

1. 若走 Tushare 退市清单：把 `stock_basic(D)` 按小时限额（H9 复核为 1 次/小时）抓取一次并保存原始响应（含 `delist_date`），过滤 SH/SZ（排除 BJ/T 前缀），与 BaoStock H7 的 343 只及当前目录核对，再决定是否建独立退市登记。
2. 历史行业成员：先确认学校 CSMAR/Wind/Choice 权限或 Tushare 提升积分/权限；无来源前维持“仅当前快照、不回填历史”。
3. 不把本次 347 行或 H7 343 只写成完整 A 股退市库存；报告中已明确不确定性。
