# 本人持仓
作用：保存用户手动维护的数量与平均成本。实现：MyBatis-Plus映射、owner条件及集合版本事务；估值由预测服务另行编排。禁止直接对外暴露Mapper。

## CSV 导入
`PositionImportController` 提供预检、确认导入和回执查询；`PositionImportService` 复用现有股数与成本规则，`PositionCsvParser` 严格解析 `instrumentId,quantity,averageCost`（UTF-8 BOM、引号、CRLF/LF、源行号）。`PositionImportRepository` 与手工操作共用 `position_book` 行锁，在同事务内新增/更新持仓并保存 `position_import_operation` 回执。

导入采用只新增/更新语义：CSV 未列出的现有持仓保持不变，不执行删除；手工维护和估值快照均不被修改。预检只读并返回当前 `bookRevision`、逐行当前/导入后值、逐行错误和保留持仓；确认导入必须携带预检版本，冲突时返回 409 并重新预检。证券身份逐只复用自己的 `MarketIdentityClient` 核验；市场不可用返回 503。导入回执按 `(user_id,request_id)` 幂等，指纹覆盖规范化目标行和预检版本，网络未知时只允许先核对原操作再原编号重试。

## 本人授权快照
内部 snapshot/revision 接口先验证服务凭据，再严格解析最多1024字节的 token-only 请求，并由真实会话确定本人身份。复用完整持仓一致性读取，ADMIN 同样只能读取本人记录。快照请求 toString 隐藏会话。隔离 MySQL/MockMvc 测试覆盖双角色隔离、撤销、过期、正文边界与认证顺序；不修改用户库结构。
