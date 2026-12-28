# 模拟账本 2.0 阶段 2 实施计划：作废、归档重置、CSV 回导与备注

日期：2026-12-16。依据：[阶段 2 规格](../specs/2026-12-16-simulation-account-phase2.md)、[总体实施计划](2026-12-16-simulation-account-optimization.md)。本文件为阶段 2 实施顺序与测试清单。

## 实施顺序

### 1. 迁移与夹具

- 新增 V11（`simulation_trade.note` + `simulation_trade_void`）、V12（`simulation_archive`）、V13（`simulation_import_operation`）；先写迁移并让隔离库迁移/旧数据兼容测试通过。
- 更新 `AuthDatabaseFixture` 清理顺序（void → trade → account；archive/import operation 在 account 前；todo 检查外键）。
- 测试只使用隔离 MySQL 13316；不写生产库。

### 2. 后端作废/归档/导入基础

- `Trade` 视图增加 `seq/note/voided`（保留旧 5 参构造兼容）；读取含作废标记；有效流水计算/导出只取非作废。
- 作废最后一笔：严格 `requestId+seq`；用户行锁；幂等/冲突/非最后/已作废拒绝；写 `simulation_trade_void`；返回全部流水视图。
- 重置归档：校验 expectedRows/revision/account revision；归档快照 JSON 与摘要；删除当前作废/流水；清空初始资金并推进 revision；幂等重放不二次清空；归档列表/明细；跨账号 404。
- CSV 解析：独立 `SimulationCsv`（UTF-8/BOM、5/6 列、引号、备注/金额/日期/代码校验）；与 `PersonalStorage` 校验/现金校验对接。
- 回导：预检；确认事务；幂等回执/指纹冲突/操作查询；只允许空账本；并发追加/导入串行；失败不落库；操作回执记录。
- 严格 JSON 控制器：新增作废/重置/归档/CSV 预检/确认/回执读取路由；CSRF/鉴权沿用现有配置；网关精确放行。

### 3. 后端测试

- 单元：`PersonalStorageTest` 备注/现金/有效流水过滤/CSV 解析；作废/重置/导入的纯函数或服务测试。
- MySQL：备注、作废、并发、重置归档、快照、清空顺序、回执、CSV 预检/确认/幂等/非空/现金不足/超卖/日期/上限、跨账号。
- 控制器与网关：严格 JSON/查询参数/大小/鉴权/冲突/404；网关路径精确放行。
- 已有阶段 1 用户服务 149、网关 106 项回归必须继续通过（新增测试后总数增加）。

### 4. 前端

- `userTools.Trade` 扩展 `seq/note/voided`；有效流水计算、曲线/导出过滤已作废。
- `api/simulation.ts`：作废、重置、归档列表/明细、CSV 预检/确认/回执查询。
- `SimBook`：备注输入/显示/长度；作废最后一笔按钮与确认；重置确认与归档刷新；归档列表/明细/有效流水 CSV 导出；空账本 CSV 文件选择/预检/错误/确认导入/回执恢复；保留阶段 1 所有功能和旧本地导入、300 条、自动行情。
- 引导和帮助页更新；新增 API/纯函数/组件测试；处理父页面测试因新 API mock 的回归。

### 5. 回归与阶段记录

- 前端定向/全量测试、类型检查、生产构建并记录入口 gzip；后端用户/网关全量与 common 回归。
- 阶段 2 结果写入本计划；部署、真实浏览器/API 验收并入阶段 5 统一执行。
- 不修改生产容器；阶段 5 前不声称已部署。

## 测试要点

- 作废后总行数不变、初始资金锁定；有效流水排除 voided；全部作废后可重置或追加。
- 重置归档必须含作废行/备注；归档只读；同一 requestId 重放不二次清空新账本。
- CSV 旧 5 列/新 6 列都能导入；导出只含有效流水；备注含逗号/引号/中文/emoji 往返一致；超限/非空账本/现金不足不落库。
- 跨账号隔离、并发、崩溃后按 requestId 恢复；失败回滚。

## 执行结果（2026-12-16，尚未部署）

- 已完成：用户库 V11（`note`、`simulation_trade_void`）、V12（`simulation_archive`）、V13（`simulation_import_operation`）迁移；`PersonalStorage` 备注/有效流水/作废/归档重置/CSV 回导/回执；`SimulationCsv` 解析；`SimulationLedgerController` 严格 JSON 控制；网关精确放行作废、重置、归档、CSV 回导路径；`SimBook` 备注、作废最后一笔、归档重置、归档列表/明细/导出、CSV 文件预检/确认/回执恢复；帮助页与 README 同步。
- 后端测试：`stock-user-service` **160 项通过、0 失败**（阶段 2 新增 11 项：MySQL 作废/重置归档/CSV 导入/现金与坏行、CSV 解析、控制器）；`stock-common` 67 项通过；`stock-gateway` **107 项通过、0 失败**（新增作废/重置/归档/CSV 精确路径用例）。测试只访问隔离 MySQL 13316，库已迁移到 V13；生产库未写入。
- 前端测试：**121 个文件、522 项测试通过**（新增备注/作废/重置/归档/CSV 预检导入/归档明细/CSV 转义/回执路由用例）；`vue-tsc --noEmit` 通过；生产构建通过；入口 JS gzip **174.24 kB**（阶段 1 结束时 174.22 kB，仍远低于优化前 357.40 kB）。
- 尚未执行：镜像构建/部署、生产 V11–V13 应用、真实浏览器/API 验收、临时账号与测试库清理；按总体计划在阶段 5 统一执行。测试库保留供阶段 3/4 使用。
- 说明：阶段 2 作废/归档重置/CSV 回导/备注已实现；T+1/整手/行情校验、权益曲线/回撤/胜率/盈亏比/基准、真实持仓复制仍待阶段 3/4。
