# 自选股测试
校验个人归属、MySQL幂等与网关动词。测试使用隔离用户库。B 批新增 `SimulationOrderFeeTest`、`SimulationTradingCalendarTest`、`SimulationOrderMarketTest`、`SimulationOrderControllerTest`，以及隔离 MySQL 的 `SimulationOrdersMysqlTest`（冻结/幂等/成交/失效/日历与行情异常/并发撤销与结算/账本守卫）和 `SimulationOrderUpgradeMysqlTest`（V14→V15 升级）。
