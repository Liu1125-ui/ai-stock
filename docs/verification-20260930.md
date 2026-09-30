# 工程骨架验证记录（2026-09-30）

依据：`E:\aiStock\需求与设计\SDD\SDD-001_五服务工程骨架与首批联调规格.md`。

## 已完成与证据

- Java 17.0.9、Maven 3.9.9；在 `backend/` 执行 `mvn -q test` 和 `mvn -q package`，均退出 0。
- 六个独立 Java 进程（网关加五个业务服务）依次启动。各自 `/actuator/health` 返回 `UP`，`/api/v1/system/status` 返回与模块匹配的 `component` 和 `ENGINEERING_SCAFFOLD`；随后逐一停止。
- 前端运行 `pnpm typecheck`、`pnpm build`，均通过。构建提示主包约 1 MB，后续正式页面开发时做按路由拆包。
- Python 测试使用隔离安装的 FastAPI 0.119.1、pytest 8.4.2 和 httpx 0.28.1；`python -m pytest -q -p no:cacheprovider`：2 passed。推理端点在未配置模型时返回 503。
- 行情服务 H2 内存库应用 Flyway 迁移，读出 `DEMO-001 / DEMO.XX` 虚构联调样本。预测服务以本机 `MARKET_URL` 经 Feign 获取相同代码及 `sourceService=stock-market-service`；无凭据直调返回 401。停止行情进程后预测服务返回 HTTP 503、`DEPENDENCY_UNAVAILABLE`、`data=null`、原 traceId；重启行情后同一调用恢复。

## 仍待验证

- 当前目录只是工程骨架，尚无 MySQL 8 五库与各库账号、Nacos 注册发现、Sentinel。Feign 固定地址联调已通过，不能据此声称 Nacos 已验收。
- Docker Desktop 进程已启动，但 `docker version` 无法连接 Linux engine；Compose 未执行。进一步诊断：CPU 的 `VirtualizationFirmwareEnabled=True`、SLAT=True，WSL 2.7.11 已安装；Windows `HypervisorPresent=False`，启动 `docker-desktop` WSL2 虚拟机返回 `HCS_E_HYPERV_NOT_INSTALLED`。因此故障位于 Windows 虚拟机平台/Hypervisor 启动环节，而非项目代码。当前会话无 Windows 管理员权限，不能确认 `VirtualMachinePlatform` 组件和 `hypervisorlaunchtype` 的具体状态，也未修改系统启动配置。
- 前端只通过类型检查和构建；浏览器端到端调用尚未记录。
- 已再次通过 CodeArts Agent CLI 打开本工程并提交 SDD-001 补齐任务；它创建了本地 `.arts` / `.codeartsdoer` 工作文件，但截至本次检查没有产生源码差异。CLI 返回 0 不能证明 Agent 已实际生成代码；题目要求的 CodeArts 代码生成/重构仍未验收。

## 下一步顺序

1. 先在 CodeArts 会话中核实提示是否真正执行、有无文件差异；若无，记录工具障碍，不伪称 CodeArts 完成。
2. 接入 Nacos 注册发现与 Sentinel，复测行情服务停机、超时和恢复；保留 Feign 固定地址联调作本机诊断。
3. 建立五个 MySQL 8 逻辑库与独立账号，用 Compose 验证只读本库和越权拒绝；再完善网关和前端浏览器联调。
5. SDD-001 验收完成后转入账号/自选股、行情版本、模型发布、五日预测快照各业务规格。
