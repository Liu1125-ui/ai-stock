# 工程骨架验证记录（2026-09-30）

依据：`E:\aiStock\需求与设计\SDD\SDD-001_五服务工程骨架与首批联调规格.md`。

## 已完成与证据

- Java 17.0.9、Maven 3.9.9；在 `backend/` 执行 `mvn -q test` 和 `mvn -q package`，均退出 0。
- 六个独立 Java 进程（网关加五个业务服务）依次启动。各自 `/actuator/health` 返回 `UP`，`/api/v1/system/status` 返回与模块匹配的 `component` 和 `ENGINEERING_SCAFFOLD`；随后逐一停止。
- 前端运行 `pnpm typecheck`、`pnpm build`，均通过。构建提示主包约 1 MB，后续正式页面开发时做按路由拆包。
- Python 测试使用隔离安装的 FastAPI 0.119.1、pytest 8.4.2 和 httpx 0.28.1；`python -m pytest -q -p no:cacheprovider`：2 passed。推理端点在未配置模型时返回 503。

## 仍待验证

- 当前目录只是工程骨架，尚无 MySQL 五库与各库账号、Nacos/Feign/Sentinel、行情内部接口及真实跨服务调用。
- Docker Desktop 进程已启动，但 `docker version` 无法连接 Linux engine；Compose 未执行。
- 前端只通过类型检查和构建；浏览器端到端调用尚未记录。
- 已再次通过 CodeArts Agent CLI 打开本工程并提交 SDD-001 补齐任务；CLI 返回 0 不能证明 Agent 已实际生成代码。需检查实际文件差异与运行证据后才能认定完成题目要求的 CodeArts 代码生成/重构。

## 下一步顺序

1. 先在 CodeArts 会话中核实提示是否真正执行、有无文件差异；若无，记录工具障碍，不伪称 CodeArts 完成。
2. 行情服务加仅用于联调的数据库证券资料、受服务身份保护的内部读取 API，先写拒绝未授权和查无记录测试。
3. 预测服务通过 Feign/Nacos 读取行情服务，测试正常值来自对方服务、停机时受控 503、恢复后再次成功。
4. 建立五个 MySQL 逻辑库与独立账号，用 Compose 验证只读本库和越权拒绝；再接 Sentinel、网关和前端浏览器联调。
5. SDD-001 验收完成后转入账号/自选股、行情版本、模型发布、五日预测快照各业务规格。
