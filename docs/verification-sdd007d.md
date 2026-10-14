# SDD007D 比较证据持续更新验证记录

日期：2026-10-14。当前状态：功能代码与自动化验证已完成，尚未部署；独立审查因账户额度限制未完成。用户明确选择保存成果，额度恢复后继续独立审查。真实三股更新首验、页面新日期验收和长期运行仍待完成。

## 已实现

1. MS02只读就绪检查，独立有效交易日历、20点截止、完整一年窗口，允许目标日停牌。窗口内量价、状态和日历一致时CURRENT，不因RAW版本ID变化重复采集。
2. MS02采集五字段请求、30秒响应正文期限、2MiB上限、严格JSON；固定RAW核对与持久原操作回执。证据及成功回执同事务，等待数据库锁跨租约或最终回执写入失败时，证据和操作映射一起回滚。GET纯读。
3. MS04新增COMPARISON_UPDATE及本库固定上下文，日周期去重、最多三次累计尝试、900/1800秒退避，首验固定上限1；人工retry不能重置预算。类型过滤同时保护领取、过期扫描和回执恢复。
4. 自动计划20点后只读就绪，跨午夜不把旧asOf用于新周期；工作器两类开关独立。未知POST立即进入RECONCILING，先查原编号，不能盲目重采。
5. 三股分批推进、滚动一年与旧共同范围的选源回归；旧保存结果读取不重新查询行情。新增只读导出工具及独立审计目录。

## 提交

- da022d3：就绪判定与固定窗口。
- 2351941：有界刷新、持久回执和原子发布。
- 13ad0f4：比较持久任务、上下文与预算。
- 449c9f3：自动计划、独立HTTP和未知结果恢复。
- ea00fac：混合滚动窗口回归与只读证据审计工具。

## 实测证据

后端完整clean verify：656项，失败0、错误0、跳过0，构建成功。日志runtime/sdd007d-backend-final.log，汇总runtime/sdd007d-backend-final-counts.json。市场阶段全量174项、调度最终阶段106项通过；最终后端另外包含新增滚动窗口及旧结果读取回归。

前端148项通过，严格构建通过；未修改前端代码。日志runtime/sdd007d-frontend-final.log及runtime/sdd007d-frontend-build.log。已有大包体提示仍保留待优化，不改为测试失败。

Python比较采集相关18项通过，使用测试替身；日志runtime/sdd007d-python-final.log。两条既有警告为anyio别名弃用及容器测试缓存写入权限，不隐瞒为无警告。

已有真实历史样本的独立Decimal复核36项指标通过，写入runtime/sdd007d/audit-saved-baseline，未覆盖B证据。它验证已有样本及审计工具，不作为本轮新更新数据首验。真实三股更新没有执行。

实际旧TaskRepository、TaskWorker和匹配的PredictionTaskClient隔离探针通过：旧程序拒绝COMPARISON_UPDATE，排空后旧RAW任务可执行。测试库事务回滚。日志runtime/sdd007d-rollback-probe.log。完整旧镜像/Flyway启动仍未演练。

Compose静态配置检查通过；旧市场/调度镜像摘要、标签和回退override已保留。现用市场Flyway11、调度6；V12/V7仅应用于13316隔离测试库。现用服务未替换。新开关在模板和代码中默认false，现用容器尚未设置这两个新变量。

本轮新增真实SDK查询0、MaaS调用0、邮件0。现有RAW工作器自主运行属于既有管道，不算本轮新增采集。

## 自审与修正

- 保留CalendarService.covering的可配置TTL，Query追加结构、hash、未来时间和RAW日历交叉核对，避免硬编码另一套7天TTL。
- 补V7对现有ck_task_type/ck_task_payload的精确扩展，旧两种任务的载荷约束保持。
- 未知比较POST原先会停留RUNNING至过期，补明确RECONCILING状态与原尝试令牌保护；回归测试先失败后通过。
- 原生执行脚本把UTF-16测试日志识别为binary，完成状态以实际Maven结果和XML汇总核实，提交范围在交接记录补正。
- 初始定向Maven短暂与基线末尾重叠，市场基线已完成且定向失败于缺失类型；后续Maven严格串行，最终完整656项验证通过。

## 审查与恢复入口

唯一整片独立审查调用因账户额度限制报错，没有取得审查结论，不能记为通过。用户选择保留成果，恢复额度后继续同一审查，不改为作者自审部署，不追加第二次审查。

审查对象4442217..ea00fac；包位于.superpowers/sdd/2026-10-13-sdd007d-comparison-refresh/review-4442217..ea00fac.diff。规格和计划存放于docs/superpowers/specs、docs/superpowers/plans，公开执行交接见docs/sdd007d-execution-ledger.md。

恢复顺序：继续原独立审查→按实际影响重评发现→Important/Critical一次RED到GREEN修复并全量回归→受控部署MS02/MS04且新开关关闭→核对健康、迁移与旧数据hash→在实际20点/RAW/日历就绪时逐股首验，上限每股1组/共9次query且失败停止→三股证据及用户正常页面确认→才启用后续默认三次周期。未满足时间或数据条件时保留未验收，不改时钟或数据。

CodeArts真实使用证据、MyBatis-Plus、自然预警完整邮件链路、完整视觉和性能等既有待办继续保留。本片不表示全系统或论文完成。
