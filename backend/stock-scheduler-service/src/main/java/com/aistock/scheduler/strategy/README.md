# strategy

每日收盘后策略自动检查调度任务（功能 26）：

- `StrategyEvalPlan`：在上海时间每日 `21:00`（`aistock.strategy.eval-hour`，默认 21）后运行，跳过周末，并先核对 `stock-market-service` 交易日历（休市日自动跳过）；确认开市后携带 `X-Service-Token` 调用 `stock-user-service` 的 `POST /internal/v1/strategies/eval-batch?date=YYYY-MM-DD`。
- 若返回 `PENDING_DATA` 或网络异常，不标记当日已完成，下一个轮询周期（默认 5 分钟）自动重试；重复调用由 `stock-user-service` 的信号唯一约束保证幂等。
