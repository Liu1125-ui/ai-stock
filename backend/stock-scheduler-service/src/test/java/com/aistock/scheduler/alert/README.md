# 预警调度测试
作用：验证独立任务、共享证据准备、阶段切换、租约恢复和有界重试。实现：仅允许13316隔离调度库；客户端使用受控替身或本地HTTP，不调用业务数据库或外部行情。

Task4覆盖：CalendarPlan纯逻辑核验、ScanMysql游标/CAS/原子发布/预算/刷新租约、ScanPlanMysql积压事件与缺数据恢复、MarketClient本地HTTP字段和分页契约。自建日期和按星期生成的日历只作确定性测试夹具，不是交易所真实休市表；生产计算只读取已核验来源的open字段，不按星期猜测交易日。模拟源/API在本地，未调用真实Baostock、Tushare、MaaS或SMTP。
