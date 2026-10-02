# 跨服务测试

`check-cross-service.ps1` 是本机联调脚本：先在 `backend/` 执行 `mvn package`，然后在 PowerShell 运行它。脚本启动行情与预测服务，检查数据库联调样本、Feign 返回值、缺少内部服务凭据时的 401、行情停机时的受控 503 和重启恢复，最后停止由它启动的进程。当前使用本机固定地址和 H2；Nacos 与 MySQL 8 的正式验收另做。

check-compose.ps1 使用 PowerShell 7 验证实际容器。默认短暂停止行情验证故障并恢复，-SkipFault仅检查连接。算法容器可执行 docker compose --env-file .env -f deploy/compose.yaml exec -T algorithm python -m pytest -q -p no:cacheprovider。

check-market-business.ps1：核验行情登录边界、三股版本行数；可选-Faults逐一停启算法、行情、用户服务，并在finally恢复。
