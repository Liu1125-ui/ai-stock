## 当前状态：管理员行情重取入口已实现并部署（2026-10-27）

Task1—6代码已完成：在管理员行情页选择股票后，可进入重取预检、登记任务、查询原操作及查看操作历史。后台包含持久回执、原子登记、同股票并发与重试互锁、冻结窗口校验和权限控制。提交排队与执行完成分开展示，网络失败保留原编号；401/权限撤销403清空私人状态和恢复信息。

完整后端1094项（含MySQL）和前端312项测试、类型检查、构建全部通过。一次独立最终审查发现Important2，均已修复并回归；未开展第二轮审查。生产已更新market/scheduler/gateway/frontend，调度库V10、行情库V13；三个后端运行JAR和前端首页与测试构建一致。三股60条RAW窗口及行情表dump指纹不变，内部错误no-store问题已在生产验证修复。

新人工写入口保持false，真实取数未执行；管理员页面现场预检/历史/窄屏/键盘验收待用户登录。普通角色新接口拒绝已在隔离HTTP测试覆盖，生产现场未重复，不冒充已验收。原后台计划在只读核验后恢复，原自动活动不计入本轮人工调用0；MaaS和邮件开关未改。FR-11仍部分完成，SDD010B2版本停用及依赖保护等原待办不变。

原数据库及四个旧镜像备份于runtime/sdd010b1/backup-20261027-page-entry；未演练还原。WorkBuddy占用原18488端口，保留该程序，将本机Nacos宿主端口调整为18489，服务间地址nacos:8848不变。

见[本轮证据](evidence/sdd010b1-verification.json)、[核验记录](verification-sdd010b1.md)及[独立审查修复](sdd010b1-review-and-fixes.md)。Task7现场验收与真实写入门槛仍未闭环。下方均为历史过程记录，不代表当前停点。

---

## SDD010B1前两步已部署（2026-10-25）

用户明确要求先部署已完成部分。Task1/2内部行情能力已部署，本次仅重建market容器，未迁移生产schema、未改其他七个应用容器/原配置，也未接通Task3—7的调度写接口和页面。FR-11仍部分完成。

部署前一次独立审查发现Important1已通过真实HTTP反例RED→GREEN修复，Minor1（内部context错误响应no-store一致性）保留；完整common43、market232 clean verify及打包通过。备份原行情库和旧镜像；运行JAR与验证产物SHA256一致。

实际只读核验：三股新预检成功且no-store，旧60条预测输入窗口哈希不变，整个stock_market数据dump前后SHA256相同，数据库仍V13；7应用健康UP，前端200，公开internal404、匿名管理员401、尚未实现的公开refresh-options404；Nacos行情单健康实例。人工供应商/MaaS/邮件调用0，不把原后台自然活动统称为0。

见[部署证据](evidence/sdd010b1-partial-deployment.json)和[审查修复](sdd010b1-review-and-fixes.md)。备份位于runtime/sdd010b1/backup-20261025-134142；有备份不等于已演练回退。后续从Task3原子调度登记继续；Docker残留套接字长期复发原因仍未关闭。

以下为此前阶段过程记录，以本节为当前状态。
# SDD010B1分阶段核验记录

2026-10-25：Task1公共契约/校验/纯策略已提交7353b91，公共模块完整43项测试通过；Task2只读行情预检、冻结约束和旧请求哈希兼容已实现。14项新增专项通过，完整行情服务224项及公共43项回归通过（task2-full-market.log）。之后仅补测试夹具demo标记finally恢复与删除两个未使用import，最终完整复测以本计划ledger为准。

已观察RED：缺契约/策略类、缺失内部修订默认0、缺预检/Hasher/扩展请求、错股票归属头在采集后才失败。对应实现后GREEN；真实旧四字段哈希为独立固定向量，不由新Hasher生成期望值。

试验数据仅在本机13316/stock_market_test中，由既有MarketDatabaseFixture校验后清理；未访问生产库或供应商。错误的check_constraint_checks测试设置当场被MySQL拒绝，没有关闭任何约束；随后改用存储合法但早于1990的覆盖日期验证防御行为。

结构非法/缺字段的内部约束在JSON阶段拒绝，不创建业务回执；结构合法但冻结版本、修订、起点或归属不符时，采集前保存FAILED回执。规格/计划已同步此边界。新接口仍仅/internal/v1/market/admin-refresh-context/{instrumentId}，没有公开管理写入口。

Task3—7尚未实现；没有调度新表迁移、页面修改、新代码部署或真实重取验收，不能把Task1/2通过说成整个SDD010B1或FR-11完成。全阶段独立代码审查待Task7。

Docker启动故障已恢复，见docker-startup-recovery-20261025.md；原服务健康UP、前端HTTP200，只启动原容器，没有替换部署镜像。残留套接字复发的长期原因仍待解决。
## 最终任务复测登记

Task2已提交8c40aef。task-done于2026-10-25 13:32完成，完整market224项及common43项均Failures0/Errors0/Skipped0、BUILD SUCCESS，进度ledger已登记Task2 complete。Task3—7尚未开始实现，计划工作区保留供后续继续；原运行镜像未升级。
