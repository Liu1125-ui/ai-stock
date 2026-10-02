# SDD ledger — plan: docs/superpowers/plans/2026-10-02-sdd004-market-refresh-plan.md
2026-10-02，BASE 80ae6c4；先设计计划和自查，再实现。
Ruling: 根据用户“你想好之后可以开始干了”“先计划，再检查，最后开始做”，规格和计划由本会话自查后实施，不重复设置人工批准门；不改变业务范围。错误成本：用户可要求回退该阶段。
Pre-flight Task1→2：calendar自然日连续、范围一致，Refresh验证完整性；Python返回字符串Decimal，Java BigDecimal。
Pre-flight Task2→3：operationId=尝试ID，leaseUntil不可续期、90秒；AVAILABLE/LEGITIMATE_EMPTY/FAILED映射SUCCEEDED/EMPTY/重试或FAILED。
Pre-flight Task3→4：默认worker/计划关闭，验收显式启用；测试库隔离，不操作业务库测试数据。
Ruling: 本阶段内部运行闭环先落地，管理员任务页面随后实现，原FR-11/13保留。错误成本：本阶段尚不能通过页面管理更新。
Tasks 1-4 pending.
Task 1: complete — SDK源码核对query_trade_dates字段；容器RED 4failed/12passed → GREEN16passed。宿主机FastAPI依赖不兼容，测试改用固定容器，未安装新依赖。
Task 2: complete — 新契约缺失测试RED（编译缺类/重载）→ GREEN市场模块34/34、公共模块6/6；6个刷新MySQL用例覆盖去重、错误、日历和截止事务。
Task 3: complete — 调度契约缺失RED→GREEN；6项MySQL任务/并发/恢复用例与2项认证测试通过，原状态测试保留；独立scheduler测试库和CI已纳入。
Task 4 diagnostic: 三只真实刷新均未发布；SDK连接失败发生在login，官方100020xx为传输错误，原分类SOURCE_INVALID不适合重试。分类回归RED1/16→GREEN17/17；保留质量校验。本机TCP同样超时，不能归因Docker或模型。
