# 个性化投资策略模块（stock-user-service）

本目录承接 `docs/superpowers/plans/investment-strategy-40.md` 全部八个阶段（01—40）的用户侧策略能力：

- 第一阶段（01—05）：`InvestmentPreferenceRecords.java`、`InvestmentStrategyTemplates.java`、`InvestmentPreferenceService.java`、`InvestmentPreferenceController.java`（模板、周期、左右侧/混合预算、指标目录、通知偏好、`revision` 乐观锁与邮箱验证校验）。
- 第二阶段（06—10）：`StrategyEntryEngine.java`（分批建仓、网格买入跨档汇总与下限暂停、定期定额月末顺延与同日合并、左右侧条件、三层资金池核对）。
- 第三阶段（11—17）：`StrategyExitEngine.java`（固定止盈、分批止盈、移动止盈及除权异常暂停、固定止损、技术卖出、时间退出、持有逻辑复核）。
- 第四阶段（18—22）：`StrategyRiskEngine.java`（总仓位与现金保留、缺价禁按零估值放行、单股与行业集中度、每日预算/次数/冷静期、冲突优先级合并）。
- 第五至八阶段（23—40）：`StrategyConditionEvaluator.java`（两层 AND/OR 三值逻辑 + Transformer 五日预测联动）、`StrategyService.java`（不可变版本、执行关联与进度重建、复盘统计、AI 确认摘要、估值能力受阻披露）、`StrategyEvaluationService.java`（幂等去重、周末跳过、批次记录、邮件独立重试）、`StrategyController.java` 及 `InternalStrategyEvalController.java`（供调度服务 21:00 调用，服务令牌鉴权）。
