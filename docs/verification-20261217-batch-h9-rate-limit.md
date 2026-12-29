# 2026-12-17 H9 退市清单对账尝试记录（Tushare 1次/小时限制）

按计划执行“限速重试 `stock_basic(D/P/L)` + BaoStock 全量退市代码 + 逐代码对账”。本次**未能完成逐代码对账**，原因是 Tushare 当前 Token 的 `stock_basic` 实际限制为 **1 次/小时**（H8 首次 D 调用已用掉小时配额）；**没有写入业务表、没有改系统、没有打印 Token、没有编造数量**。

## 一、实际执行

- **Tushare**：`runtime/h9/tushare_limited.py` 按 65 秒间隔尝试 D/P/L；16:56、16:58、17:00 三次 D 均返回 `40203 频率超限(1次/小时)`；17:01 单独重试 D 仍为 40203；**17:18 再次按“再试一次”重试仍为 40203**。H8 首次 D 成功时间为 **16:51:28**，按 1 次/小时推断最早约 **17:51** 才能再试。未取得 D/P/L 新行；H8 的 347 行仍是唯一可用样本，但未保存全量行，因此 **SH/SZ 过滤后退市数量仍为 null**。
- **BaoStock**：`runtime/h9/baostock_delisted.py` 尝试重新取全量退市清单，运行数分钟未完成（网络/查询阻塞），已停止；H7 的 343 只仅来自 8000 行响应，仍不能当完整库存。
- **对账**：未执行；`report.json` 中 `reconciliation.executed=false`，未把 347 与 343 直接对齐。
- **状态**：无业务表写入、无代码/迁移/部署变化；H6 生产状态与测试数（1116/837）不变。

## 二、修正 H8 的频率结论

- H8 首次记录为“1次/分钟”；H9 复核实际返回 **“1次/小时”**（Tushare 对当前 Token 的 `stock_basic` 限制）。H8 的 40203 消息在首次 D 成功后已显示为小时限制；H8 记录与论文中的“1次/分钟”已更正为“频率限制（H9 复核为1次/小时）”。
- 结论：`stock_basic(P/L)` 不是无权限，而是同受小时限额；`index_classify`/`index_member_all`/`index_member` 的“无接口权限”是权限问题，与频率不同。

## 三、下一步

1. H8 的 D 调用约在 16:50，小时窗口最早约 **17:50** 重置；届时只做 **一次** `stock_basic(D)`，保存全量行、过滤 SH/SZ（排除 BJ/T），再与 BaoStock H7 的 343 及当前目录核对；不要连续重试。
2. 若需要更快的退市清单/历史行业：使用学校 CSMAR/Wind/Choice 或申万官方数据，或提升 Tushare 积分/权限；当前 Token 不能提供历史行业成员。
3. 在拿到完整退市清单前，不把 347 或 343 写成完整 A 股退市库存；不接入退市样本或历史行业成员。

## 四、产出

- 报告：`runtime/h9/report.json`；日志：`runtime/h9/tushare-limited.log`、`runtime/h9/delisted.log`；失败响应：`runtime/h9/tushare-D.json`、`runtime/h9/delisted.json`。
- H8 PoC 记录与论文已更正频率表述；H9 作为“受限未完成”记录，不改变生产。
