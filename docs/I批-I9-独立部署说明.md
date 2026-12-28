# I9-22 独立部署核验说明（隔离 Docker 项目）

记录时间：2026-12-18 凌晨（上海时间）。工程：`E:/aiStock/项目代码/stock-system`。证据目录：`runtime/iso22/`（含构建、启动、健康、核验、重启演练日志与 JSON）。本说明只覆盖本地独立 Docker 项目阶段，服务器、域名、HTTPS、端口与服务器备份未验收。

## 一、隔离方式

- Compose 项目名 `aistock-iso22`，与生产 `aistock-sdd001` 容器、网络、MySQL 数据卷相互独立；数据卷为 `aistock-iso22_mysql-data`，未挂载或连接任何生产卷。
- 端口仅绑定本机：网关 28080、用户 28081、行情 28082、预测 28083、调度 28084、通知 28085、算法 28090、前端 25173、Nacos 28488。覆盖文件 `runtime/iso22/override.yaml` 使用 `ports: !override` 避免与生产端口冲突。
- 独立镜像标签 `aistock-iso22/*:iso22`，未改动生产使用中的现有镜像标签。
- 密钥与环境变量写入 `runtime/iso22/iso.env`（位于被 Git 忽略的 `runtime/` 下，不进入公开仓库）：MySQL root 与各业务库密码（24 字节随机 hex，48 字符）、`SERVICE_TOKEN`（48 字符）、`AUTH_DIGEST_KEY`、`AUTH_PAYLOAD_KEY`、`MAIL_DIGEST_KEY`、`MAIL_PAYLOAD_KEY`（32 字节随机 hex，64 字符），均与本机生产容器不同。核验报告只记录是否存在、长度、是否与隔离环境一致及差异标记，不保存明文。
- 关闭真实外发与训练任务：通知/告警/技术邮件、训练扫描与执行/登记、组合问答与对比 AI、MaaS、付费模型、预测通知、组合估值与模拟结算、行情回填/计划任务等开关为 `false`；仅保留 `SMTP_SSL_ENABLED`（无 SMTP 主机，不会外发）与 `MARKET_INDEX_REFRESH_ENABLED`（仅拉取并写入隔离库的指数快照）。核验脚本从容器实际环境变量计算，确认没有其他 `*_ENABLED=true`。

## 二、从源码新建

- 后端：`cd backend && mvn -Pcli-build clean package -DskipTests`，Reactor 8 个模块（`stock-system`、`stock-common`、`stock-gateway`、`stock-user-service`、`stock-market-service`、`stock-prediction-service`、`stock-scheduler-service`、`stock-notification-service`）全部 SUCCESS，日志 `runtime/iso22/build-backend.log`。
- 前端：`vue-tsc --noEmit` 类型检查与 `vite build` 均成功，日志 `runtime/iso22/build-frontend.log`。
- 镜像：`docker compose -p aistock-iso22 ... build` 从源码构建 8 个镜像（用户、行情、预测、调度、通知、网关、算法、前端），日志 `runtime/iso22/build-images.log`。
- 启动：`docker compose -p aistock-iso22 ... up -d`，10 个容器（MySQL、Nacos、5 个业务服务、网关、前端、算法）运行，日志 `runtime/iso22/up.log`。
- 修复项：隔离网关以非 root 运行且无 home 目录，首次启动时 Nacos 客户端提示无法写缓存目录。通过在 `override.yaml` 为网关增加 `JAVA_TOOL_OPTIONS=-Dcsp.sentinel.log.dir=/tmp/sentinel -Duser.home=/tmp` 后重建网关容器，复测网关日志 0 条 ERROR，`/actuator/health`、`/api/v1/auth/csrf` 返回 200，未登录 `/api/v1/users/me`、`/api/v1/models` 返回 401（预期）。

## 三、部署核验结果（`runtime/iso22/verify.json`）

- 健康检查：10 个容器全部 running；MySQL、Nacos 健康检查 healthy；网关/用户/行情/预测/调度/通知 `/actuator/health`、算法 `/health`、前端首页均返回 200。
- 网关与 Nacos：经 28080 网关访问 `/actuator/health` 200、`/api/v1/auth/csrf` 200、未登录接口 401；Nacos 中用户、行情、预测、调度、通知 5 个服务各 1 个健康实例。
- 数据库：空库首次启动分别应用 22（用户）、36（行情）、26（预测）、17（调度）、12（通知）条迁移，日志记录 `Successfully applied ...`；`stock_user` 账号仅能看到 `stock_user` 库（最小权限生效）；隔离库种子含 6 只证券。
- 定时任务：调度服务在 Nacos 注册且日志正常启动；`MARKET_INDEX_REFRESH_ENABLED` 触发的指数快照刷新在隔离库写入 1 条记录（日志 `Market index snapshot updated`）；推送、邮件、训练、告警、行情回填等计划任务全部关闭。
- 模型文件：算法容器挂载只读 `runtime/model-artifacts:/model-artifacts`，列出 16 个模型制品目录；样例 `transformer-s3-2023-seed43-9a96167ecb00234d` 的 `manifest.json` 在宿主机与容器内 SHA-256 一致（`6894c7d5…`）；调用算法 `/internal/v1/model-artifacts/inspect` 返回 `state=AVAILABLE`、`checkpointHash=7d90bc81…`、`inspectionOnly=true`。全新库尚无 `model_version` 登记记录（0 条），生产模型库升级与制品对应关系已在 I9-19/23 另行核验。
- 日志：10 个容器日志已采集到 `runtime/iso22/logs/`，6 个 Spring 服务均无 ERROR 行；仅有 Spring Cloud LoadBalancer 默认缓存提示等常规 WARN。

## 四、重启恢复（`runtime/iso22/restart-drill.json`）

- 步骤：`docker compose -p aistock-iso22 ... down`（不带 `-v`，移除容器与网络、保留命名数据卷）→ 确认无残留容器且 `aistock-iso22_mysql-data` 仍存在 → `docker compose ... up -d` 重新创建并启动。
- 耗时：`up -d` 29.64 秒；全部 HTTP 端点恢复 200 用 70.8 秒（`recovery.secondsToHealthy`）。
- 迁移：5 个服务重启后仅校验 22/36/26/17/12 条迁移，`Successfully validated`，无 `Migrating schema`，新增迁移 0；各服务 ERROR 0。
- 数据：重启前后 `flyway_schema_history` 最大版本、时间与条数一致；种子与运行数据一致（`instrument` 6、`index_market_snapshot` 1、账号/预测 0、证券代码集合一致）。
- 网关：重启后 `/actuator/health` 200、`/api/v1/auth/csrf` 200、未登录用户与模型接口 401。

## 五、边界与未验收项

- 没有目标服务器、域名与证书，服务器阶段的域名、HTTPS、端口对外开放、服务器备份与服务器重启恢复**未验收**；本文只证明本地独立 Docker 项目可从源码构建、启动、核验与停机重建恢复。
- 算法与前端镜像无 Compose healthcheck，采用 HTTP 端点人工轮询验证；网关/调度/业务服务除 MySQL、Nacos 外未配置 Compose healthcheck。
- 全新隔离库没有业务账号与预测数据，未在隔离新库注册正式账号或执行完整预测流程（模型制品加载已通过只读检查端点核验）。
- 隔离项目当前保留运行供后续隔离/并发测试使用；交付前需清理 `aistock-iso22` 容器、网络、数据卷以及 `runtime/iso22/iso.env` 等临时凭据。

## 六、后续代码变更后的复验

- 04/21 并发验证中发现用户服务 Feign `contextId` 超时配置未生效并修复 `backend/stock-user-service/src/main/resources/application.yml` 后，从源码重建了隔离镜像 `aistock-iso22/stock-user-service:iso22`，恢复标准覆盖配置并重跑本核验：10 容器运行、8 端点 200、密钥注入与生产不同、日志 ERROR 0（`runtime/iso22/verify.json` 已更新）。原记录中的镜像构建时间/摘要早于本次重建；交付镜像需按最终源码重新构建。
