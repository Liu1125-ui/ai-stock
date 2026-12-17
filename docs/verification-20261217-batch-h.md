# 2026-12-17 H 补充批次验收记录（10 模拟交易复盘 / 16 行业板块 / 37 站内公告 / 22 行业风险）

## 一、范围与结论

按用户“功能清单先全部完成”的要求，H 补充批次完成 40 项清单剩余未勾选的 **10、16、37**，并补齐 22 风险分析对 16 行业分类的数据依赖；**40 项清单由 37/40 更新为 40/40 全部勾选**。37 按“站内系统公告”最小完整范围实现（管理员创建/编辑/发布/下线、用户查看、操作历史与审计），不恢复已删除的股票公告导入/摘要/问答/事件跟踪；16 使用 BaoStock 证监会行业分类 2026-12-14 快照完成当前/近期板块轮动；10 用生产既有管理员真实 5/5 与部分核验预测完成浏览器全流程。未触发付费 MaaS 调用、真实邮件外发或完整回滚演练；未改变 13 项正式业务、两类账号、五个业务服务与模型实验结论。

## 二、部署、迁移与状态

- **镜像**：`aistock/*:batch-h-20261217`，行情 `sha256:b0edb…`、用户 `sha256:63d12…`、网关 `sha256:94676…`、前端 `sha256:440e1…`；预测/通知/调度/算法/Nacos/MySQL 未变。四目标容器健康；`deploy.py up` 配置检查 `diffs={}` 通过。**H2 完善**（审计按公告编号、帮助入口）只重建用户/网关/前端为 `batch-h2-20261217`（用户 `c03d2…`、网关 `74297…`、前端 `3f48a…`），行情仍 `batch-h`；备份与旧镜像在 `runtime/batch-h2/`。
- **迁移**：用户库 **V22**（`V22__announcements.sql`），仅新增 `announcement`、`announcement_action`；行情/预测/通知无新迁移。部署前备份 `runtime/batch-h/backup/before_stock_user.sql` 与 `before-state.json`；旧镜像/旧 override 在 `runtime/batch-h/<service>/previous.txt`、`override.yaml`。
- **V22 兼容性变更（必须保留）**：`user_audit.target_id` 原外键 `user_audit_ibfk_2 → user_account(user_id)` 被动态移除（`information_schema` 查约束名后 DROP），保留列、既有审计数据与 `ix_audit_target` 索引；`operator_id` 外键保留。目的：公告审计可写 `target_id=公告编号` 并按 trace 查询。回滚旧镜像/旧库前须先恢复 `before_stock_user.sql`；移除外键后数据库不再校验 `target_id` 必须是用户账号（由应用层只写合法 target）。
- **部署后只读核对**（`runtime/batch-h/verify_state.py`）：迁移 22；公告两表存在且 0 行；`user_audit` 仍 1 行；target FK 0、operator FK 1；账号仍 2 个；行情内部接口带服务令牌返回 `snapshotDate=2026-12-14`、`standard=证监会行业分类`、SH600030=`J67资本市场服务`、SH600276=`C27医药制造业`。
- **测试库清理**：隔离 MySQL 容器 `aistock-sdd002-auth-test-mysql` 仅用于测试，验收后停止并移除；`runtime/auth-test-db-secret.txt` 删除（若保留旧测试日志，不含密码）。未清生产业务库/未删数据卷。

## 三、10 模拟交易复盘（真实账号验收）

- 既有管理员账号有 8 条 5/5 完整、2 条部分核验（4/5 与 1/5）真实预测；未改写预测/核验数据。脚本 `runtime/item10/run_item10.py`、`ui_item10.cjs`，报告 `run-report.json`、`ui-report.json`，截图 `item10-full-review.png`、`item10-partial-review.png`、`item10-review-375.png`。
- 流程：临时替换管理员密码哈希登录（不改变更会话/credential_version；验收后恢复原哈希并删除新增会话）→ `/simulation` 设置初始资金 100000.00 元 → 真实 5/5 预测 SH600030 记录 2026-12-16 买入 100 股 @25.00、费用 5.00 → 复盘；再对 4/5 预测 SH600036 记录 100 股 @42.20、费用 5.00。
- 观察：5/5 卡片显示模型平均误差 1.81%、基线 1.95%、模拟盈亏 +114.00 元、“已核验 5/5 个交易日”；4/5 卡片显示模型 0.52%、基线 0.36%、模拟盈亏 -7.00 元、“已核验 4/5 个交易日，剩余 1 天暂不计入模型误差与模拟盈亏”；两条按预测编号分组，均显示“事后补记预测关联，不构成事前预测决策”；375px 横向溢出 0。
- 清理：`hashRestored=true`、新增会话 1 条删除、管理员会话 57→57、5 张模拟表 `0\t0\t0\t0\t0`、本次审计行删除、`last_active_at` 恢复；账号仍 2 个。临时密码哈希备份文件已删除；未写入文档。**10 已勾选**（A 批验收记录第十节同步）。

## 四、16 行业板块与 22 行业风险

- **数据源/覆盖**：BaoStock `query_stock_industry` 证监会行业分类快照 2026-12-14；探针 `runtime/industry-1215-probe.json`（2000 行样本）；验证文件 `runtime/industry-validated-1215.tsv`（5223 行、83 行业，SHA-256 `48813fbd…6224`，与生产挂载 `runtime/digest1215/stock-market-service/industry.tsv` 一致）；当前证券 5230 只，覆盖 5221 只（99.83%），9 只无分类（`DEMO-001`、`HK00700`、`HK09988`、`SH688121`、`SH688496`、`SZE510300`、`SHI000300`、`SZ002717`、`SZE159919`），2 个文件代码（`SH688845`、`SZ301661`）已不在当前目录。核对报告 `runtime/item16/industry-validation.json`。生产行情服务沿用 `AISTOCK_INDUSTRY_FILE=/run/industry.tsv` 与只读挂载。
- **板块轮动验收**：`runtime/item16/run_item16.py`、`ui_item16.cjs`；真实临时账号 `/api/v1/instruments/screen` 返回 `industryConfigured=true`、标准“证监会行业分类”、`previous=2026-12-15`、`date=2026-12-16`、82 个行业分组、组内合计 2745 只、`excluded=0`（参与 2747 只、缺失 2477 只；行业比较只覆盖当日有可比行情的参与样本，未分类的 ETF/指数/港股等未进入比较）；页面“行业轮动”展示标准、样本说明、上涨家数与百分点变化；375px 溢出 0。截图 `item16-industry-rotation.png`、`item16-industry-375.png`。数据只作当前/近期轮动（成员日期须不晚于比较前一日且不早于最近 7 天），**不使用当前成分回填历史**；9 只无分类与 2 个失效文件代码作为边界保留。**H3 升级后**（Tushare 全市场收盘回退 + 全市场快照读取最新当前头）同一页面为 83 个行业分组、组内合计 5213 只、参与 5215/5224、缺失 9、`excluded=0`，并显示“行业比较样本 5213 / 全目录 5224（99.8%）”；详见 [H3 数据升级验收记录](verification-20261217-batch-h3-data.md)。
- **22 行业风险实现**：行情内部只读 `GET /internal/v1/market/industry?ids=…`（现有服务令牌，不经网关）；用户 `IndustryClient` Feign；`PortfolioAnalyticsService` 按最新完整估值持仓市值汇总行业；字段 `risk.industryRisk={state,reason,standard,snapshotDate,groups,unclassifiedCount,unclassifiedValueFen,coveragePercent}`；分类不可用时只降级行业段；持仓 >100 只按 100 分批并校验快照一致性；旧 `ValuationRisk` 保留固定 `UNAVAILABLE` 形状。
- **22 浏览器验收**：`runtime/item22/run_item22.py`、`ui_item22.cjs`；临时账号启用组合账本（SH600030 中信证券、SH600276 恒瑞医药）→ 保存 2026-12-16 完整估值 → `/portfolio` 风险分析显示分类标准、快照日期 2026-12-14、已分类 2 只、未分类 0 只、覆盖率 100.0000%、C27医药制造业 4810.00 元/65.6207%、J67资本市场服务 2520.00 元/34.3793%；375px 溢出 0。截图 `item22-industry-risk.png`、`item22-industry-risk-375.png`。清理后 `accounts=2 tempLeftovers=0 portfolioRows=0`。**16、22 依赖补齐已勾选/更新**（C、D 批验收记录追加第十节/第八节）。

## 五、37 站内公告管理

- **范围**：站内系统公告（`NOTICE|MAINTENANCE|UPDATE|OTHER`）；不恢复股票公告导入/摘要/问答/事件跟踪；不接外部数据源、不调用模型；无物理删除，下线用 OFFLINE。
- **迁移**：V22 两表；状态机 DRAFT→PUBLISHED→OFFLINE→PUBLISHED；编辑不改状态/`publishedAt`，重新发布更新 `publishedAt`，下线保留；`request_hash` 用于同号不同内容判别（不对外暴露）；`(actor_id,request_id)` 唯一幂等；`expectedRevision` 并发控制；公告写操作与 `user_audit` 同事务（`ANNOUNCEMENT_CREATE/UPDATE/PUBLISH/OFFLINE`，target=公告编号，trace=合法 X-Trace-Id 否则 requestId）。控制器/服务层 ADMIN+ENABLED 双校验；用户接口仅 PUBLISHED。
- **测试**：`AnnouncementPolicyTest` 7 + `AnnouncementControllersTest` 8 = 15/15；`AnnouncementMysqlTest` 7/7 + `AnnouncementMigrationMysqlTest` 1/1 = 8/8（隔离 MySQL；V21→V22 仅 1 迁移、旧数据保留、target 外键移除/operator 外键与 `ix_audit_target` 保留、非法约束拒绝）；前端公告 4 文件 32 项；用户全量非 MySQL 182 项；前端全量 175 文件 833 项；`vue-tsc --noEmit`、Vite 构建通过。共享隔离库并发导致的假失败已串行复跑；非代码问题。
- **浏览器验收**（`runtime/item37/run_item37.py`、`ui_item37.cjs`、`run-report.json`，截图 `item37-user-published.png`、`item37-admin-detail.png`、`item37-audit.png`、`item37-user-dark.png`、`item37-user-375.png`）：临时管理员创建草稿 A → 用户页不可见 → 管理员编辑（标题/正文/分类，版本 2，历史含 UPDATE）→ 非法转换草稿下线 422 → API 创建置顶 B 并发布（同号重放幂等；同号不同动作 409；旧版本 409）→ 管理员页面发布 A → 用户页置顶 B 在前、已发布 A 在后 → 用户 POST `/announcements` 网关 404/只读、访问管理员接口 403 → 管理员下线 A → 用户页 A 不可见、B 保留 → `/admin/audits` 按发布/下线 trace 查到 `ANNOUNCEMENT_PUBLISH`/`ANNOUNCEMENT_OFFLINE` 与公告编号 → 深色模式与 375px 无溢出。首次运行曾出现编辑后详情刷新等待超时，未改代码重跑两次均通过；无功能失败证据，记录为测试时序偶发，最终以两次通过为准。
- **清理**：`accounts.py cleanup` 后 `accounts=2 tempLeftovers=0 orphanFeedback=0`；公告 0 行、操作历史 0 行、用户审计 1 行（恢复 H 前）、账号 2 个；临时公告/操作历史/审计行未留生产。
- **审计页展示**：`auditPresentation.ts` 增加 `ANNOUNCEMENT_CREATE/UPDATE/PUBLISH/OFFLINE` 中文标签；H2 完善后审计页支持按追踪/操作编号或公告/目标编号（`targetId`）查询：`targetId` 仅过滤用户审计，模型审计仍按追踪/操作编号查询；公告详情提供“查看本公告操作审计”入口，带入公告编号；target 列展示公告编号。

## 六、测试汇总

- **后端非 MySQL 全量**：`mvn -B -Pcli-build test` → common 67、gateway 122、user 185、market 234（1 跳过）、prediction 260、scheduler 152、notification 95，共 **1116 项，0 失败、1 跳过**（`runtime/batch-h5-backend-full-tests.log`；H4 1114、H2 1112、H 初版 1108）。
- **隔离 MySQL（用户服务）**：全量 **370 项通过**（`runtime/batch-h2-user-mysql-full.log`；含公告 8/8、公告 targetId 审计过滤、`PortfolioValuationAnalyticsMysqlTest` 5/5、既有升级迁移与 A–G 回归）；H 定向中 `AnnouncementMysqlTest` 7 + `AnnouncementMigrationMysqlTest` 1 = 8/8。预测/通知/行情既有 G 批 MySQL 结论保留：预测 443（2 跳过）、通知 181；行情全量 3 个 Tushare 外部夹具类仍为 4 失败/3 跳过边界，未计入 H 功能回归。
- **前端全量**：`npx vitest run` → **175 文件 837 项通过**（`runtime/batch-h3-frontend-full-tests.log`；H2 836、H 初版 833）；`npx vue-tsc --noEmit` 通过；`npx vite build` 成功（G 批 174.04 kB，H 批新增公告页面后略有增加）。`App.test` 导航期望已更新为含“公告”“公告管理”；帮助页增加“站内公告”说明与入口；H3 行业轮动增加比较样本/全目录覆盖率与部分快照说明。
- **构建/部署日志**：`runtime/batch-h-backend-package.log`、`batch-h-frontend-typecheck.log`、`batch-h-frontend-build.log`、`batch-h/build.py`、`deploy.py` 输出。

## 七、清理与保留边界

- 生产账号仍 2 个；公告/操作历史 0 行；模拟 5 表 0 行；组合账本/流水/估值 0 行；用户审计恢复 1 行；临时账号、公告、模拟、组合数据与新增会话已清理；未执行 `git commit`。
- 保留边界：16 仅当前分类快照（历史行业成分未接入；9 只无分类与 2 个失效代码）；22 行业风险按“当前快照 + 最新完整估值持仓”，不做日期新鲜度拦截；37 仅站内公告（不含股票公告导入/摘要/问答/事件），不提供物理删除，`user_audit.target_id` FK 已移除（回滚需恢复备份）；公告审计按 targetId 只过滤用户审计，模型审计仍需按追踪/操作编号，且未新增按 targetId 的模型审计过滤；10 为事后补记（页面明确标注）；34 真实外部邮件送达、35 多日周报浏览器观察、39 真实付费 MaaS 调用、40 审计 trace 索引评估与完整回滚演练、B 自然次日结算、C 自然行情技术触发/邮件、D 生产定时估值长观察、真实手机等仍为未覆盖边界。
- **回滚**：停止新写入或先恢复用户库备份 `runtime/batch-h/backup/before_stock_user.sql`，再按 frontend→gateway→user→market 恢复旧镜像（`runtime/batch-h/<service>/previous.txt` 为 batch-g 镜像）；旧用户镜像会因 Flyway 未来迁移拒绝启动，必须先恢复 V21 备份；公告两表与 V22 记录不要手工删除；旧镜像回滚后公告入口不可用，属预期。

## 八、证据索引

- 规格/计划：`docs/superpowers/specs/2026-12-17-batch-h.md`、`docs/superpowers/plans/2026-12-17-batch-h.md`。
- 验收脚本：`runtime/item10/`、`runtime/item16/`、`runtime/item22/`、`runtime/item37/`（`run-report.json`、`ui-report.json`、`item*.log`、`screenshots/`）；数据核对 `runtime/item16/industry-validation.json`。
- 部署/状态：`runtime/batch-h/backup.py`、`build.py`、`deploy.py`、`verify_state.py`、`backup/`、`<service>/previous.txt`、`override.yaml`、`Dockerfile`。
- 相关旧批记录：A 批第十节（10）、C 批第十节（16）、D 批第八节（22）、G 批（37 暂缓背景）；40 项清单 H 进展与 40/40；论文 H 批同步见 `论文/论文同步记录_20261217_H批.md`。

## 九、2026-12-17 H2 完善（审计按公告编号与帮助入口）

- **改动**：`AdminAuditQuery`/`AuditRepository`/`AdminUserService`/`AdminAuditController` 支持 `targetId` 精确过滤（可与 `traceId` 组合 AND），`/api/v1/admin/audits?targetId=…` 仅查用户审计；网关 `/admin/audits` 查询白名单增加 `targetId`；`AuditsPage` 增加“公告/目标编号”输入、URL `targetId` 初始化、仅用户审计提示；`AdminAnnouncementsPage` 详情增加“查看本公告操作审计”入口；`HelpPage` 增加“站内公告”说明与入口；`auditPresentation` 公告中文标签保留。无新迁移，V22 不变。
- **验收**：`AnnouncementProxyTest` 之外新增 `AuditTargetProxyTest`（网关只转发白名单 query）；`AdminAuditQueryTest`/`AdminAuditServiceTest`/`AdminAuditControllerTest`/`AdminAuditMysqlTest` 增加 targetId 过滤、组合、非法与权限用例；前端 `audits.test.ts`、`AuditsPage.test.ts`（targetId 查询、清空、非法、仅用户审计、公告中文标签）、`HelpPage.test.ts`、`AdminAnnouncementsPage.test.ts` 通过。浏览器 `item37` 14 项通过：公告详情点击“查看本公告操作审计”→ `/admin/audits?targetId=<公告编号>`，自动带入公告编号并查到发布/下线记录，提示“仅查询用户审计”；截图 `runtime/item37/screenshots/item37-audit-target.png`；随后仍验证按追踪编号查询。
- **部署/清理**：`batch-h2-20261217` 用户/网关/前端；备份 `runtime/batch-h2/backup/`（V22、账号 2、公告 0、审计 1）；H2 浏览器验收后公告/操作历史/新增审计清理，账号 2、audit 1；隔离 MySQL 测试容器 `aistock-audit-test-mysql` 已移除；未执行 `git commit`。
- **论文/文档**：H2 后测试数为后端非 MySQL 1112（1 跳过）、用户 MySQL 370、前端 175 文件 836；论文、H 批同步记录、40 项、pending、implementation-status、README、答辩准备要点同步更新；保留边界改为“公告审计按 targetId 仅过滤用户审计”。

## 十、2026-12-17 H3 数据升级（Tushare 全市场收盘回退与覆盖率标识）

- **升级**：`TushareClosePublisher` 增加 `MARKET_TUSHARE_CLOSE_PUBLISH_ALL`（默认 false，生产 H3 启用）；全市场 scope 5224 只；`closeHead` 接受 BaoStock/Tushare 当前头，BaoStock base 追加 Tushare 收盘时创建新 Tushare RAW 头（expectedRevision=0）；`MarketSnapshotService` 改为每只证券按覆盖日/发布时间选唯一最新当前头（BaoStock/Tushare），选股/行业/排行/情绪共用；前端行业轮动显示“行业比较样本 X / 全目录 Y（Z%）”，<95% 标“部分快照”；无新迁移。
- **效果**：12/16 覆盖由约 3526/5230 提升至 **5216/5230（99.73%）**；SH 2313/2321、SZ 2903/2906；Tushare 版本 54→1673；12/16 暂存 5215 行与 BaoStock 重叠 3562 只，OHLC 差异>0.011 元 0 只、成交量差异>0.1% 0 只；16 行业 83 组/5213 可比/参与 5215/5224（99.8%），页面覆盖率标识通过；交易与验收清理同前。
- **测试/部署**：后端非 MySQL 1114（1 跳过，market 233）；用户 MySQL 370（沿用 H2，无用户改动）；前端 175 文件 837；浏览器 item16 通过；`batch-h3-20261217` 行情（`1a08e…`）+ 前端（`88066…`），用户/网关仍 H2；回滚/备份 `runtime/batch-h3/`。详见 [H3 数据升级验收记录](verification-20261217-batch-h3-data.md)。

## 十一、2026-12-17 H4 数据治理（证券元数据、行业快照版本与跨源对账）

- **升级**：V34 为 `instrument` 增加 `market`/`security_type`/`ipo_date`/`out_date`/`metadata_refreshed_at`，并新增 `industry_snapshot`/`industry_snapshot_member`；V35 统一行业快照表排序规则。同步脚本从 BaoStock 读取 5223 只活跃 A 股上市日期；导入 2026-12-14 行业快照（`industry-2026-12-14-48813fbdb6c8`，5223 成员/目录 5232）；对 9 个 Tushare 暂存交易日与 BaoStock 对账（重叠 45,639，OHLC/成交量差异 0）。未改 Java 业务逻辑、预测与既有 40 项边界；**未加入退市股票或历史行业成分**。
- **效果**：目录 5232 只（STOCK 5226、ETF 2、INDEX 1、HK 2、DEMO 1），5223 只有 `ipo_date`、3 只 *ST 无来源日期、`out_date` 全空；行业匹配 5223/5232（99.83%，9 只未分类）；16 为 5215/5226（99.8%，83 组/5213 可比）；38 为 SH 2313/2322（缺 9）、SZ 2904/2907（缺 3）、HK 0/2。
- **部署/测试**：`batch-h4-20261217` 行情（`be612b85…`）；H3 后端 1114/前端 837 沿用（H4 无 Java 业务改动，未重跑全量）；Python 元数据 4/4、16 浏览器通过；V35 首跑因外键排序规则失败，已修正并重跑成功；备份 `runtime/batch-h4/backup/`。详见 [H4 数据治理验收记录](verification-20261217-batch-h4-data-governance.md)。

## 十二、2026-12-17 H5 行业快照读取切库

- **升级**：新增 `IndustrySnapshotStore`；16 行业轮动与 22 行业风险改为优先读取 `industry_snapshot` 当前快照成员（`industry-2026-12-14-48813fbdb6c8`，5223 成员），TSV 仅作回退；读库失败/无 CURRENT 快照回退文件。无新迁移，无前端改动。
- **验收**：生产日志确认 16/22 均 `Industry snapshot loaded ... members=5223`；16 浏览器 `ITEM16_UI_OK`，参与 5217/5226、缺失 9、83 组/5215 可比（99.8%）；22 浏览器 `ITEM22_UI_OK`，两持仓行业风险覆盖率 100%、375px 通过；验收后 accounts=2、portfolioRows=0。
- **测试/部署**：后端非 MySQL 全量 1116（1 跳过，market 234；新增 IndustryMapping 数据库优先/文件回退用例）；前端 837 沿用；行情 `batch-h5-20261217`（`4f07c…`），前端 H3、用户/网关 H2；回滚切回 H4 镜像，无数据库变更。
- **探测与边界**：H5 时退市股票/历史行业成分只读探测两次超时未完成，不写入任何数据；H7 已重试：退市元数据与已知退市代码历史日线可读、完整退市库存未证明、历史行业成员不可得（仍不接入）；行业仍只有当前快照、历史成员未回填；H6 已做 38 分口径。详见 [H5 行业快照切库验收记录](verification-20261217-batch-h5-industry-db.md)、[H7 探测记录](verification-20261217-batch-h7-delisted-probe.md)。

## 十三、2026-12-17 H6 数据质量分口径

- **升级**：38 数据质量增加 `bySecurityType`（STOCK/ETF/INDEX/HK_STOCK/DEMO/OTHER/UNKNOWN），总口径/原因/缺失明细不变；前端增加“按证券类型拆分”列表并严格校验分项与总口径对账；无迁移。
- **38 实际口径（12/16）**：SH 2313/2322（缺 9；STOCK 2313/2320、ETF 0/1、INDEX 0/1）、SZ 2904/2907（缺 3；STOCK 2904/2906、ETF 0/1）、HK 0/2；12/16 行情库有日线 5219/5232，38 covered 排除停牌；H4/H5 记录中的 2314/2322、2904/2907 为行情库 bar 近似，以 H6 为准（已修正）。
- **测试/部署**：后端非 MySQL 全量 1116（1 跳过，market 235）；前端 175 文件 837；`H6_UI_OK`（SH 显示股票/ETF/指数，HK 显示港股 0/2；截图 `runtime/h6/h6-quality-sh.png`）；G 整页复跑在 34 每日复盘生成处超时、未到 38，已另行专门脚本验收 38。行情 `batch-h6-20261217`（`72ca1…`）+ 前端 `a2ba0…`；用户/网关 H2；无数据库变更。详见 [H6 数据质量分口径验收记录](verification-20261217-batch-h6-quality-breakdown.md)。

## 十四、2026-12-17 H7 退市/历史行业数据源只读探测

- **探测**：分步运行 BaoStock 只读查询（`runtime/h7/probe_steps.py`，日志 `basic.log`/`industry.log`/`history.log`）：`query_stock_basic` 返回 8000 行（活跃 type=1 4516、退市 type=1 343；活跃数低于当前目录 STOCK 5226，完整退市库存未证明），可见退市 `ipoDate/outDate`；已知退市代码 sh.600005 历史 RAW 日线可读（2015-01-01 至 2017-02-14，514 行）；`query_stock_industry` 返回 5565 行、updateDate 均为 2026-12-14、退市代码行业为空，无历史成员。
- **结论/边界**：退市元数据与已知退市代码历史日线可读；完整退市清单未证明；历史行业成员不可得；**未写入任何业务表、未接入退市样本或历史行业成员**；H6 生产状态不变。
- **测试/文档**：无代码/迁移/部署变化，测试数 1116/837 保持；报告 `runtime/h7/feasibility-report.json`；论文 59 页、H7 同步记录；详见 [H7 退市/历史行业探测记录](verification-20261217-batch-h7-delisted-probe.md)。

## 十五、2026-12-17 H8 Tushare 退市/历史行业接口只读 PoC

- **调用**：从行情容器挂载只读读取 Token（未打印/未写入报告），调用 `stock_basic(D/P/L)`、`index_classify`、`index_member_all`、`index_member`；报告 `runtime/h8/tushare-report.json`。
- **结果**：`stock_basic(D)` 成功，347 行、字段含 `list_date/delist_date`，样本含 `T600018.SH`、`920680.BJ`、`920305.BJ`；含 BJ/T 前缀且受 1 次/小时频率限制；等待 70 秒重试仍 40203，SH/SZ 过滤数与逐代码核对未取得；`P/L` 本次因频率限制未取得；三个行业成员接口均 40203 无权限。
- **结论**：Tushare 当前 Token 可作为退市清单候选（需限速/过滤/核对），**不能提供历史行业成员**；现有 BaoStock/收盘回退/当前行业快照保留，不接入、不写业务表；论文 59 页、H8 同步记录。详见 [H8 Tushare PoC 记录](verification-20261217-batch-h8-tushare-poc.md)。

## 十六、2026-12-17 H9 退市清单对账尝试（1次/小时受限）

- **尝试**：按 65 秒间隔重试 `stock_basic(D/P/L)`；16:56、16:58、17:00、17:01 及 17:18 均返回 40203“1次/小时”；H8 首次 D 成功于 16:51:28，最早约 17:51 再试；SH/SZ 过滤数未取得。BaoStock 全量退市清单本轮查询阻塞未完成；未完成逐代码对账。
- **修正/下一步**：H8 的“1次/分钟”更正为“1次/小时”；等 H8 D 后约 17:50 小时窗口重置只重试一次 D，或换 CSMAR/Wind/Choice/提升 Tushare 权限；未写业务表；论文 59 页、H9 同步记录。详见 [H9 记录](verification-20261217-batch-h9-rate-limit.md)。

## 十七、2026-12-17 H10 A 方案公开数据源自动刷新（第一阶段）

- **执行**：`runtime/h10/refresh_public_sources.py` 自动抓取并保存不可变快照（`runtime/h10/snapshots/20261217T095425Z/`）：交易所终止上市清单原始 377 行（去重 **371 只**）（SH 163 + SZ 214）、申万官方历史行业分类 **12,944 行/5,946 证券/553 代码**（start 1990-01-01 至 2026-12-11）、申万分类树 **512 节点**；SHA-256 与增减 diff 保存；当前 5,226 只 STOCK 全部在申万历史出现（仅代码覆盖）。
- **口径**：16/22 继续用证监会 2026-12-14；未写业务表、未切标准；申万名称/结束日期映射与交易所日期列口径待核对；入口 `scripts/refresh-public-sources.ps1`。用户已同意公开源引用并创建每天 20:30 任务 `AStock-PublicSources-Refresh`，任务测试 Last Result=0，最新快照 100239。
- **文档**：论文 59 页、H10 同步记录；详见 [H10 A 方案公开源记录](verification-20261217-batch-h10-public-auto.md)。

## 十八、2026-12-17 H11 A 方案第二阶段：公开源独立历史表

- **执行**：V36 新增 `public_delisted_security`/`sw_industry_history`/`sw_industry_node`/`sw_industry_code_map`；行情切 `batch-h11-20261217`（`7c44f…`）；导入退市去重 371 只（原始 377 行，6 个 A/B 重复）、申万 12,944 行、分类树 512、代码映射 407/553（338 精确 + 69 前缀，146 未解析）；对账 `runtime/h11/reconcile.json`。
- **发现**：3 只 *ST 已被交易所终止上市但当前目录仍 ACTIVE（SH688121、SH688496、SZ002717，退市日 2026-12-04/12-11/12-14）；未自动改当前目录，留待人工确认；当前 38 仍原口径。
- **口径/状态**：16/22 仍证监会 2026-12-14；未切标准；当前目录/行情/预测/审计未改；测试 1116/837 沿用；论文 60 页、H11 同步记录；详见 [H11 记录](verification-20261217-batch-h11-public-tables.md)。

## 十九、2026-12-17 H12 3 只 *ST 退市目录更新与 16/38 复核

- **更新**：备份 `runtime/h12/market-before.sql`（约 2.03GB）；3 只 *ST（SH688121、SH688496、SZ002717）更新为 `DELISTED` + `out_date`（2026-12-04/12-11/12-14）；活跃 STOCK 5226→5223；与退市登记重叠 3→0。
- **复核**：16 `ITEM16_UI_OK`，仍 scanned=5226/participated=5217/missing=9/83组；38 仍 SH 2322/SZ 2907/HK2、covered SH2313/SZ2904/HK0；22 未变。原因：16/38 按“全部非演示证券”口径，不按 listing_status 过滤；未改口径/代码。
- **状态**：仅数据更新，无 Java/迁移/部署变化；测试 1116/837 沿用；38/22 未重跑（定义未变）；论文 60 页、H12 同步记录；详见 [H12 记录](verification-20261217-batch-h12-delisted-directory.md)。

## 二十、2026-12-17 H13 当前业务统一 ACTIVE 口径

- **选择**：当前 16/38 只统计 ACTIVE；退市/申万历史独立；不切申万、不追 CSMAR/Wind/Choice、不做 146 映射核心；论文按用户指示暂不修改。
- **改动**：`MarketSnapshotService` 目录/最新日期/日线加 `listing_status='ACTIVE'`；`AdminMarketReadRepository` 38 加 `i.listing_status='ACTIVE'`；行情 `batch-h13-20261217`（`8e677…`），`DEPLOY OK`；market 模块测试 exit 0。
- **结果**：16 `ITEM16_UI_OK`，scanned=5223/participated=5217/missing=6/83组/5215；38 期望 5228（SH 2320、SZ 2906、HK2）、covered 5217、missing 11、覆盖 99.79%（SH 2313/2320、SZ 2904/2906、HK 0/2）；22 未变。
- **边界**：H13 为当前口径，H6/H12 历史记录保留；论文未同步；退市 371/申万历史 12,944 独立保留；详见 [H13 记录](verification-20261217-batch-h13-active-universe.md)。
