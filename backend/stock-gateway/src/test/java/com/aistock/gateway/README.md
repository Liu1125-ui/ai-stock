# 工程入口 测试

验证工程状态返回结构与组件标识，不代替业务测试。在 `backend/` 运行 `mvn -pl stock-gateway -am test`。

NotificationProxyTest：预警路由精确白名单，内部端点不可转发、身份头/查询过滤、请求体上限。

UserApiProxyControllerTest：除账号代理契约外，覆盖模拟委托精确路由（GET/POST 基础路径与 POST cancel/settle 允许，PUT/PATCH/DELETE、错误子路径、query 拒绝）及用户服务 503 `SIMULATION_ORDER_DISABLED` 保留受控文案、不泄露上游 detail。
