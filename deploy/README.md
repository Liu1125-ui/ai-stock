# 本机部署

作用：Compose 启动五业务服务、网关、算法、前端、MySQL 和 Nacos。仅暴露回环端口。五服务使用五个独立数据库账号，通过 Nacos 调用，不直接跨库查询。

前提：Docker Desktop 的 Linux 引擎运行，Java 17、Maven、Node、pnpm、PowerShell 7 可用。工程根目录执行 `pwsh -File scripts/start-local.ps1`，依次生成本机凭据、构建后端、构建前端、启动容器和验证连接。预览地址 http://127.0.0.1:15173 。

执行 `pwsh -File tests/check-compose.ps1` 会短暂停止行情服务以验证 Sentinel，然后自动恢复。普通连接检查使用 `-SkipFault`。执行 `pwsh -File scripts/stop-local.ps1` 停止本项目容器，保留数据库卷。不要使用 `down -v`。

MySQL 初始化脚本只在空卷初次运行。已有卷修改 .env 不会自动修改数据库密码；先保留原凭据，按数据库迁移流程更新。Nacos 为本机 standalone 开发实例，认证关闭，禁止将其直接用于公网部署。当前没有完整登录和业务权限控制。
