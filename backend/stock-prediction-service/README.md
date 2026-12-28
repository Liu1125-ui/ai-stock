# 预测服务（MS-03）

作用：保存模型候选、审核发布状态与推荐指针；预测任务/结果将在下一业务切片实现，当前不生成伪造预测。

实现方法：Flyway在stock_prediction建立独立模型表；内部登记经Python安全inspect核对不可变制品，保存原研究评价与来源SHA；公共管理接口经MS-01会话解析核验ADMIN、Origin、CSRF。状态、head、追加审计由同库事务与revision保护，operationId重放返回原回执。发布与推荐分开；下线保留版本/事件，曾发布版本可回滚。API详情见docs/superpowers/specs/2026-10-03-sdd005c-model-release-design.md。

原GET /internal/v1/diagnostics/instruments/{id}仍为受认证行情联调，依赖故障503。Compose中采用Nacos/Feign服务发现，算法地址为algorithm:8090。算法/internal/v1/infer当前明确503，三份现用候选保持PENDING；注册模型不是正式预测业务验收。

测试仅使用限定stock_prediction_test临时MySQL，运行scripts/check-auth-task1.ps1；真实研究报告不同于合成测试fixture。模型目录只读挂载，所有密钥在忽略.env，不提交密码或Token。

F 批（2026-12-16）新增模型研究只读接口（无新增迁移，仍 V25）：`GET /api/v1/model-evaluation/comparison` 返回 `{ruleVersion:"model-comparison-v1", notice, items, excluded}`，仅纳入已发布且登记了同切分独立留出验证的模型（优先 `rolling` 滚动留出期，其次 `expansion` 扩展股票回测，再次 `pool` 逐股），保留模型与价格不变基线误差、样本数、标的、区间与登记时间；旧版回顾性 `validationMae`、港股离线模型与无有效字段者进入 `excluded` 并附中文原因，不输出方向命中率、收益率或排名。`GET /api/v1/model-evaluation/applicability` 返回 `{ruleVersion:"model-applicability-v1", notice, marketStateRule, minSamples:10, groups, verifiedRecords, classifiedRecords, unclassifiedRecords, unclassifiedReasons}`，取最近 500 条成功预测的当前核验版本，仅用预测原点之前的正常日线（至少 21 根）按近 20 日涨跌幅划分强势/弱势/震荡（±2%），按模型与市场状态分组统计样本数、验证点数与平均归一化误差，样本少于 10 条只列统计；不调用模型、不计费、不写库。两个接口均需登录且不接受查询参数；细节见 `docs/superpowers/specs/2026-12-16-batch-f.md`。

G 批（2026-12-16）新增：迁移 **V26** `ai_usage_event`（仅类型/结果/外部请求/缓存命中/耗时/token/模型/错误码元数据，无密钥或问题/回答正文）；统一包装全部 AI 入口记录成功/失败/缓存命中/忙拒，缺失 token 写 NULL；`GET /api/v1/admin/statistics/ai-usage?from=&to=` 返回计数、分类、错误码、token 未知统计与并发上限/忙拒；* 扩展内部 `GET /internal/v1/prediction-verifications/closing/{owner}/{day}` 增加 `fullCount/partialCount/unverifiedCount`（保留 `count`）；新增管理员只读 `GET /api/v1/admin/model-audits?traceId=&limit=`（按 `operation_id` 精确过滤，仅白名单 event/operation/model/actor/action/time/traceId/source，不返回理由原文或结果 JSON）。细节见 `docs/superpowers/specs/2026-12-16-batch-g.md`。
