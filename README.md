# 股票时序分析与辅助决策系统

正式工程，依据 `E:\aiStock\需求与设计\SDD\SDD-001_五服务工程骨架与首批联调规格.md` 逐步实施。

当前是工程骨架：五个业务服务、网关和算法组件可分别启动；行情服务的虚构联调证券经 Feign 可被预测服务读取，并验证停机时受控报错。MySQL 8 五库、Nacos/Compose、Sentinel 和浏览器联调已通过。真实行情、五日预测和 MaaS 尚未实现，不将工程状态和联调样本当作业务结果。

## 结构与验证

- `backend/`：Java 17 / Spring Boot 多模块；执行 `mvn test`、`mvn package`。
- `frontend/`：Vue 3 工程联调页；执行 `pnpm install`、`pnpm typecheck`、`pnpm build`。
- `backend/algorithm/`：FastAPI 组件；执行 `python -m pytest`。
- `deploy/`、`contracts/`、`docs/`：后续逐项补齐部署、接口和运行证据。

任何单个服务的 UP 只代表该进程健康，不表示预测业务可用。

本机部署：PowerShell 7 执行 `pwsh -File scripts/start-local.ps1`；详见 deploy/README.md 和 docs/verification-20260930.md。
