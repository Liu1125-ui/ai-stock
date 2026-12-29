# 我的投资策略页面（frontend/src/pages/strategies）

本目录承接 `docs/superpowers/plans/investment-strategy-40.md` 全部八个阶段（01—40）的策略中心前端实现：

- `StrategiesPage.vue`：路由 `/strategies` 的 5 标签中心（偏好与模板、策略管理、策略信号、执行与复盘、数据能力）。首次进入（`onboardingState === 'PENDING'`）自动弹出设置向导。
- `StrategyManagerPanel.vue`：策略 CRUD、不可变版本号展示、复制、启停、归档，两层 AND/OR 条件（含可选五日预测），分批/网格/定投/单笔建仓，退出及风控上限表单。
- `StrategySignalsPanel.vue`：收盘核对触发、按股票与状态筛选、依据与冲突详情、生成模拟买入/卖出草稿（跳 `/simulation` 仅预填不自动下单）、已读/忽略、邮件独立重试、AI 解释事实摘要确认。
- `StrategyReviewPanel.vue`：执行统计（无平仓显示样本不足、共享持仓归因提示）、按成交重建的建仓进度、持有逻辑复核记录、最近调度批次与复用 `/simulation?tab=review` 与 `/backtest` 的入口。
- `StrategiesPage.test.ts`：覆盖首次向导、标签切换、策略管理与估值能力受阻披露。
