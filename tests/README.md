# 跨服务测试

`check-cross-service.ps1` 是本机联调脚本：先在 `backend/` 执行 `mvn package`，然后在 PowerShell 运行它。脚本启动行情与预测服务，检查数据库联调样本、Feign 返回值、缺少内部服务凭据时的 401、行情停机时的受控 503 和重启恢复，最后停止由它启动的进程。当前使用本机固定地址和 H2；Nacos 与 MySQL 8 的正式验收另做。
