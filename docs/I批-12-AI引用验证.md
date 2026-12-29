# I 批 12 AI 引用验证

核对日期：2026 年 12 月 18 日凌晨。验证对象为本地源码与模拟响应（未调用付费 MaaS，未改动生产环境与镜像，未执行 Git 提交）。本项以真实校验代码加模拟模型响应生成正常/失败样本；隔离项目浏览器补充脚本因本时段 Docker 服务未运行而未执行，见第四节边界。

## 一、改动与样本生成

| 项 | 改动 | 文件 |
|---|---|---|
| 截断输出测试 | `MaasClientTest` 新增 `truncatedExplanationOutputIsRejectedWithoutKeyLeak`：本地 `HttpServer` 返回 `finish_reason=length` 且内容为未闭合 JSON 或尾随 JSON 对象，断言抛出 `AI_OUTPUT_INVALID`、错误消息不含密钥（测试 8→9 项） | `backend/stock-prediction-service/src/test/java/com/aistock/prediction/explanation/MaasClientTest.java` |
| 样本生成测试 | 新增 `AiCitationSamplesTest`：用真实 `AnalysisFacts`、`ExplanationFacts`、`PortfolioQuestionFacts`、`ComparisonAiFacts` 与对应模板校验代码，对本地模拟响应逐场景产出正常渲染文本/事实上下文与失败错误码，写入 `target/ai-citation-samples.json`（复制为 `runtime/iso22/i12/samples.json`）；断言正常样本含 `25.86`、`元`、`500.00`、`-1.000000`，四个 AI 场景失败均为 `AI_OUTPUT_INVALID` | `backend/stock-prediction-service/src/test/java/com/aistock/prediction/portfolioquestion/AiCitationSamplesTest.java` |
| 未改业务代码 | 本轮未修改 AI 业务逻辑；既有校验与缓存/回放路径经下列测试复核 | — |

## 二、自动化测试

| 命令 | 结果 | 日志 |
|---|---|---|
| `mvn -q -f backend/pom.xml -pl stock-prediction-service -am test -Dtest="MaasClientTest,ComparisonMaasClientTest,PortfolioMaasClientTest,ExplanationTemplateTest,QuestionServiceTest,QuestionAnswerTemplateTest,PortfolioQuestionServiceTest,PortfolioAnswerTemplateTest,PortfolioQuestionFactsTest,PortfolioQuestionInputTest,PortfolioQuestionControllerTest,ComparisonAiServiceTest,ComparisonAiTemplateTest,ComparisonAiFactsTest,AnalysisServiceTest,AnalysisFactsTest,AnalysisPredictionFactsTest,AiUsageMaasClientTest,AiUsageRecorderTest,AiUsageServiceHooksTest,AiUsageEventPrivacyTest,AiUsageTokenUsageTest,AiCitationSamplesTest"` | **24 个测试类 106 项全部通过**（Failures 0 / Errors 0 / Skipped 0，exit 0） | `runtime/iso22/i12/backend-ai-tests.log` |
| 单独运行样本测试 | `AiCitationSamplesTest` 1 项通过，生成 `samples.json`（14026 字节） | `runtime/iso22/i12/backend-samples-test.log` |
| `npx vitest run`（12 个 AI/复盘相关文件） | **87 项通过**（12 文件，exit 0） | `runtime/iso22/i12/frontend-ai-tests.log` |

所有后端失败场景使用本地 `HttpServer` 或 Mockito 模拟响应，前端场景使用 `vi.mock` 替身响应；未运行 `RealMaasProbe`，全程 0 次外部 AI 请求。

## 三、五类场景正常与失败样本

样本原始数据见 `runtime/iso22/i12/samples.json`（由 `AiCitationSamplesTest` 实际执行生成）。四类 AI 场景的失败码均为 `AI_OUTPUT_INVALID`，接口文案分别为“AI解释未通过一致性核验，原预测保留”“回答未通过依据核验，原分析保留”“回答未通过持仓依据核验，原估值与已有回答保留”“比较解释未通过一致性核验，原结果与已有解释保留”。

| 场景 | 正常样本（来源 / 日期 / 版本 / 编号 / 数字 / 单位 / 符号） | 失败样本 | 覆盖测试 |
|---|---|---|---|
| 股票分析（STOCK_ANALYSIS） | 模拟行情证据 SH600030、区间 2026-07-07～2026-10-07、实际 2026-09-29～2026-09-30、版本 `11111111-1111-4111-8111-111111111111`、`formulaVersion=tech-v1`、`priceBasis=RAW`、模型 `fixture-model`；渲染为“SH600030截至2026-09-30，收盘为25.86元（历史未复权收盘价）。”、“收盘价低于MA5均线（仅为该日位置关系）；DIF高于DEA，MACD为正（单日关系，不能据此确认交叉事件）；指标样本不足。”、“未复权历史价格可能受除权除息影响…日历覆盖不足，无法确认新鲜度…”；`context` 保存股票代码、日期、版本、公式版本、行情来源 | 正文自行写入数字“26.8元”或方向/交易词、未知占位符、refs 不匹配、超长、HTML → `AI_OUTPUT_INVALID`；另：未核验行情结论“已经形成金叉”由 `AnalysisServiceTest` 验证为 `AI_OUTPUT_INVALID` 且不落库；日期乱序/非 RAW 证据由 `AnalysisFactsTest` 拒绝 | `AnalysisFactsTest` 3、`AnalysisServiceTest` 2、`ExplanationTemplateTest` 8、`MaasClientTest` 9、`AiCitationSamplesTest` 1 |
| 预测解释（PREDICTION_EXPLANATION） | 预测编号 `11111111-1111-4111-8111-111111111111`、原点 2026-09-30 收盘 25.86、`inputVersionId=input-v1`、`rawVersionId=raw-v1`、`inputHash=hash-v1`、`artifactId=fixture-artifact`、`manifestHash=manifest-hash`、`checkpointHash=checkpoint-hash`、提示词 `grounded-prediction-v4`、模型 `fixture-model`；参考价 P1 25.80 元、P5 26.80 元，预测变化 R1 -0.232019%、R5 3.634957%（均标注“相对原点的预测变化，非实际收益”）；参考价格式“25.80元（预测参考价格，非实际行情）”；核验“尚无有效实际样本，不能评价预测准确性”。HTTP 集成测试另行核对返回 `explanationId`、生成时间、`providerModel`、`promptVersion` 与 facts | 替换占位符写“26.8元” → `AI_OUTPUT_INVALID`；未知占位符/refs 不匹配/方向词/超长 → 拒绝；截断 JSON 或尾随内容 → `AI_OUTPUT_INVALID`（本轮新增）；超时/大响应/重定向 → 安全错误不含密钥；外部服务关闭（403 ModelArts.81006）→ `AI_SERVICE_FROZEN`，配置关闭 → `AI_NOT_CONFIGURED`，`ExplanationHttpTest` 验证 503 后预测快照不变、已保存解释仍可读、旧版提示词只标 `needsReview` 不展示正文 | `ExplanationTemplateTest` 8、`MaasClientTest` 9、`AiCitationSamplesTest` 1；`ExplanationHttpTest` 与 `ExplanationFactsTest` 见全量/MySQL 测试范围 |
| 持仓问答（PORTFOLIO_QUESTION） | 估值编号 `22222222-2222-4222-8222-222222222222`、估值日 2026-10-16、`formulaVersion=portfolio-valuation-v1`、状态 COMPLETE；渲染“依据2026-10-16保存记录，覆盖完整且价格同日，仅表示本次估值范围完整，不表示行情最新或安全。…无法确认行情是否覆盖最新预期交易日。…浮盈为500.00元。”；金额保留两位与“元”单位，缺失/部分状态不得宣称完整（`PortfolioAnswerTemplateTest` 断言 1 张或 2 张卡片与元单位） | 正文写入“上涨123元”等未核验字面量 → `AI_OUTPUT_INVALID`；缺必需限制引用/缺主题证据/超 2 段/未知占位符/多余字段 → 拒绝；超时 → `AI_TIMEOUT`、连接/证书失败 → `AI_CONNECTION_FAILED`、内外层重复键/尾随内容/超大响应 → `AI_OUTPUT_INVALID`/`AI_UNAVAILABLE` 且不重试；未确认披露 → `AI_DISCLOSURE_REQUIRED`，空估值或全部缺失不发请求；失败保留旧回答（`PortfolioQuestionPanel.test.ts`） | `PortfolioAnswerTemplateTest` 7、`PortfolioQuestionFactsTest` 7、`PortfolioQuestionInputTest` 3、`PortfolioQuestionServiceTest` 6、`PortfolioMaasClientTest` 4、`AiCitationSamplesTest` 1 |
| 对比解释（COMPARISON_EXPLANATION） | 对比编号 `11111111-1111-4111-8111-111111111111`、请求区间 2026-07-09～2026-10-09、实际区间 2026-10-07～2026-10-09、模型 `fixture-model`；渲染“SH600030的区间涨跌幅为-1.000000%。SH600276的区间涨跌幅为20.000000%。…SH600030的最大回撤为10.000000%…SH600276的最大回撤为0.000000%…年化波动率224.499443% / 10.204520%…口径为baostock后复权收盘价，指标按comparison-v1计算，年化约定252个交易日；成交量单位为股…”；负号、百分数、区间与口径均来自事实占位符 | 正文写“收益12%”“这只更强”“并非”“未来肯定上涨”“<b>”或独立断言句 → `AI_OUTPUT_INVALID`；缺必需引用/错段落/超 2000 字 → 拒绝；平台 401/403/429/500 → `AI_AUTH_DENIED`/`AI_RATE_LIMITED`/`AI_UNAVAILABLE`；空内容 `finish_reason=length` → `AI_OUTPUT_INVALID` 且诊断不含密钥；模型返回非法结构 → 持久化 `FAILED`，GET 不再调用模型，原对比与已有解释保留 | `ComparisonAiFactsTest` 5、`ComparisonAiTemplateTest` 5、`ComparisonAiServiceTest` 2、`ComparisonMaasClientTest` 3、`AiCitationSamplesTest` 1 |
| 复盘（非 AI，模板由业务代码生成） | `SimulationReview.vue` 明确“只读复盘…不发起新预测、不调用 AI、不自动交易”；模型误差、基线误差、模拟盈亏与核验进度分列并显示保存的模型/基线元数据；`ClosingDigest.vue` 周汇总显示净值、净现金流、覆盖与计算收益或明确原因，不补造数值 | 预测服务不可用时保留已保存交易并单独提供重试；已隐藏预测显示提示且不伪装成事前决策；周净值不足两日显示“未计算/不足两日”原因而非 0；服务关闭/无数据时不发起外呼，失败提示保留原结果 | `SimulationReview.test.ts` 4、`ClosingDigest.test.ts` 5、`PredictionResult.test.ts`、`AiAssistantPage.test.ts` 3 |

## 四、失败场景、隐私与外呼核对

| 要求 | 实现与测试证据 |
|---|---|
| 错误引用不能展示为已核实结论 | 模板层强制：正文不得自带数字、日期、方向/交易词、HTML；每个 `{{ID}}` 必须存在于事实表，`refs` 必须与占位符集合完全一致，重复/缺失引用直接拒绝（`ExplanationTemplate`、`QuestionAnswerTemplate`、`PortfolioAnswerTemplate`、`ComparisonAiTemplate`）；比较解释禁止“更强/并非/肯定/因此”等断言并只允许“可选连接词+占位符”分句。校验失败写 `AI_OUTPUT_INVALID`，不保存为成功解释；前端只显示失败原因与已有解释，不把失败文本当结论（`ExplanationHttpTest` 返回 503/422 时旧解释保留；`StockAiAnalysisPanel.test.ts`、`ExplanationPanel.test.ts`、`ComparisonAiPanel.test.ts`、`PortfolioQuestionPanel.test.ts`）。 |
| 截断 | 响应体上限 131072 字节（超限取消并报 `AI_UNAVAILABLE`/`AI_OUTPUT_INVALID`）；模型内容上限 8000 字符；严格 JSON 解析拒绝重复键、尾随内容与未闭合内容（本轮 `MaasClientTest.truncatedExplanationOutputIsRejectedWithoutKeyLeak` 覆盖预测解释；`ComparisonMaasClientTest` 覆盖空内容 `finish_reason=length`、markdown 围栏、重复键/尾随；`PortfolioMaasClientTest` 覆盖内外层损坏/超大/畸形；`MaasClientTest.questionRejectsDuplicateKeysAndTrailingOutput` 覆盖问答）。 |
| 超时 | `HttpMaasClient` 2s 连接 + 可配置读取超时，超时包含响应体读取并取消请求、不重试；`MaasClientTest.deadlineIncludesSlowBodyAfterImmediateHeaders`、`PortfolioMaasClientTest.deadlineIncludesResponseBodyAndCancelsWithoutRetry`（返回 `AI_TIMEOUT`）、`ComparisonMaasClientTest.categorizesProviderFailuresWithoutLeakingKey`；`PortfolioQuestionPanel.test.ts` 超时后不自动重发并复用同一操作编号。 |
| 历史记录隐藏 | 隐藏只影响列表：`ForecastRepository.list` 与 `fuseSources` 过滤 `hidden=false`，`AnalysisPredictionSource` 查询 `hidden=false`，`AnalysisHttpTest` 验证隐藏预测不能作为新 AI 分析引用（返回 4xx、0 次模型调用），隐藏前已保存分析仍可按原编号读取；`ForecastRepository.get` 仍按归属返回，隐藏后不再出现在 AI 分析预测候选；`SimulationReview.test.ts` 对已隐藏预测显示提示且不伪造事后决策；`ExplanationMysqlTest` 确认隐藏记录的解释仓库读写仍按归属校验。 |
| 外部服务关闭 | `HttpMaasClient` 将 403 `ModelArts.81006` 映射为 `AI_SERVICE_FROZEN`（`MaasClientTest.frozenServiceIsNotMisreportedAsBadKey`）；`AI_NOT_CONFIGURED` 在未配置/关闭时阻止发送并保留原结果（`ComparisonAiServiceTest` 验证关闭后仅可回放终态、`verifyNoInteractions(client)`；`PortfolioQuestionServiceTest.closedAiStillAllowsRulesAndAllMissingCannotSend`；`ExplanationHttpTest` 关闭后 POST 503、GET 仍返回旧解释；`PortfolioQuestionPanel.test.ts`“closed ai and empty valuations still allow free rules”）。 |
| 刷新、回放、导出不得外呼 | 打开/刷新只调用 GET 读取：`StockAiAnalysisPanel.test.ts`（进入、刷新不调用 `generateAnalysis`，仅点击生成 1 次）、`ExplanationPanel.test.ts`（挂载/刷新/切换预测不触发生成，仅明确点击生成）、`StockQuestionPanel.test.ts`（刷新不生成）、`PortfolioQuestionPanel.test.ts`（刷新只恢复原操作，不重发）、`ComparisonAiPanel.test.ts`（挂载/刷新不自动生成）；服务层回放/缓存命中直接返回，不再调用模型：`QuestionServiceTest.replayBeforeDependencies`、`PortfolioQuestionServiceTest.replayAndCachedAnswersNeverCallTheModel`、`ComparisonAiServiceTest.disabledFlagCannotCallProviderButTerminalReplayRemainsAvailable`、`AnalysisServiceTest.selectedPredictionRequiresReferencesAndReplaysBeforeDependencies`；导出为前端本地 CSV（`SimBook.vue` 读取本人流水后本地生成），无后端导出接口（21 项隔离记录确认），导出代码不引入 AI 接口；回放组件（`PredictionReplay`、`PredictionScorecard`）只读历史接口。 |
| 仅发送确认的必要字段 | `HttpMaasClient` 请求仅含模型、非流式、温度/上限与 `facts`（持仓/问答另含 `question`）；`MaasClientTest.questionIsSeparateUntrustedUserData` 断言请求体无 `userId`、问题只作为独立用户消息不作为系统提示；`PortfolioMaasClientTest` 断言请求无私有规则文本且仅发送事实；`PortfolioQuestionFacts` 限制事实条数与字节预算；`QuestionAnswerTemplate`/`PortfolioAnswerTemplate` 拒绝多余字段。 |
| 切换账号清除问答上下文 | `stores/aiContext.ts` 只存 `{userId,kind,label,route,recordId,updatedAt}`，按账号 sessionStorage 键隔离，`clearAiContexts()` 清空内存与全部 `aistock:ai-context:` 键；`AiAssistantPage.test.ts` 验证显示/清除/换账号后两账号上下文均为空，`stores/aiContext.test.ts` 验证键集合固定且无 `question`、拒绝 `//evil.example` 等非法路由、单账号清除不影响他人、全量清除后 sessionStorage 为空；`stores/auth.test.ts` 验证切换/退出清理；各问答面板在 `owner` 变化时提升 `generation` 丢弃迟到响应（`ExplanationPanel.test.ts`、`PortfolioQuestionPanel.test.ts`、`ComparisonAiPanel.test.ts`、`StockQuestionPanel.test.ts`）。 |
| 日志不保存私人仓位、密钥与完整对话 | `AiUsageEventPrivacyTest`、`AiUsageRecorderTest`、`AiUsageMaasClientTest`、`AiUsageServiceHooksTest`、`AiUsageTokenUsageTest` 共 30 项验证用量事件仅元数据（类型/结果/外部请求/缓存/耗时/token/模型/错误码），不含密钥、问题正文、仓位或邮箱；HTTP 客户端诊断只输出固定类别/规则名，断言密钥不出现在异常消息与日志（`MaasClientTest`、`ComparisonMaasClientTest`、`PortfolioMaasClientTest`、`ComparisonAiTemplateTest`）。 |

## 五、边界与未执行项

- **模拟响应而非真实模型**：全部样本来自本地模拟响应（`HttpServer`/Mockito/`vi.mock`）与真实业务校验代码，未发起付费 MaaS 调用，未验证真实模型回答质量与 token 账单（I4-18 用量对账仍待本次授权预算）。
- **隔离浏览器补充脚本未执行**：`runtime/iso22/i12/ui_i12.cjs` 与 `run_i12.py` 已编写（验证 `/ai` 页面上下文显示/清除、退出切换账号后上一账号上下文与本机键清空、全程无 AI 生成写请求），但本时段 Docker Desktop 服务未运行（`com.docker.service` 停止且当前会话无权启动），未执行；隔离项目浏览器复核可在 Docker 恢复后运行 `python runtime/iso22/i12/run_i12.py`。上下文清除与不外呼由上述组件/Store 测试覆盖。
- **MySQL/HTTP 集成用例**：`ExplanationHttpTest`、`AnalysisHttpTest`、`ComparisonAiHttpTest`、`QuestionHttpTest` 等 `@Tag("mysql")` 用例本轮未重跑（沿用 10/11 时预测服务全量与 G 批证据），本轮后端结论基于 24 个非 MySQL 测试类 106 项；在 40 项回归/最终冻结阶段可统一重跑 MySQL 集成。
- **复盘非 AI**：`SimulationReview` 与收盘日报为程序计算/模板生成，不存在模型引用；已按其正常/失败显示与“不外呼”验证，不把它计为模型引用样本。
- **未动生产**：仅新增测试与样本文件，业务代码、生产镜像、容器、数据卷与生产账号未改；未执行 Git 提交；样本与日志位于 `runtime/iso22/i12/`（Git 忽略），交付前随隔离证据清理或按交付清单保留脱敏记录。

## 六、结论

清单 12 中可由本地模拟响应验证的部分均可核实通过：股票、预测、持仓、对比四类 AI 入口各有真实代码生成的正常样本与失败样本（`samples.json`），来源、日期、版本、编号、数字、单位与符号逐项可定位到事实上下文；复盘不对应 AI 但已核对模板生成、失败保留与不调用 AI。错误引用、截断、超时、记录隐藏、服务关闭均有测试覆盖且失败时保留原结果并给出重试方式或说明；刷新、回放与导出不产生外呼；切换账号清空 AI 上下文；用量事件与日志不含私人仓位、密钥或完整对话。真实付费调用、真实模型回答质量与隔离浏览器补充脚本未在本轮执行，已如实列为边界。
