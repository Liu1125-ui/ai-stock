# 开发脚本

init-local-env.ps1：使用密码学随机数生成被 Git 忽略的本机 .env，已有文件不覆盖，不打印凭据。

start-local.ps1：PowerShell 7 下执行 Maven 测试打包、pnpm 安装与类型检查构建、Compose 启动和连接检查，失败时终止。

stop-local.ps1：只停止当前固定 Compose 项目的容器，保留数据库卷。
