# 持仓测试
验证输入、本人的持久记录、真实MySQL并发与Mapper/JDBC事务。只使用13316隔离库。

持仓 CSV 导入测试：`PositionCsvParserTest` 覆盖 BOM、引号、CRLF/LF、空行、行号、错误表头和未闭合引号；`PositionImportServiceMysqlTest` 覆盖预检计划、保留项、逐行错误、重复代码、证券未核验、市场 503、只增改不删除、版本冲突、请求指纹冲突、导入上限、幂等重放、回执查询、回执插入失败回滚和导入后手工维护；`PositionImportControllerTest` 覆盖认证、严格 JSON、查询拒绝和请求体上限；`PositionControllerTest` 额外验证导入的 CSRF/Origin 与会话归属。

## 本人授权快照
内部 snapshot/revision 接口先验证服务凭据，再严格解析最多1024字节的 token-only 请求，并由真实会话确定本人身份。复用完整持仓一致性读取，ADMIN 同样只能读取本人记录。快照请求 toString 隐藏会话。隔离 MySQL/MockMvc 测试覆盖双角色隔离、撤销、过期、正文边界与认证顺序；不修改用户库结构。
