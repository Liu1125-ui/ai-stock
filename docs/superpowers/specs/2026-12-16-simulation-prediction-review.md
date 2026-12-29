# A 批：模拟交易关联预测复盘、成绩单分项与历史回放

版本 V1.0 · 2026-12-16 · 依据 `docs/股票系统40项功能盘点与迭代计划.md` A 批（07/10/30/31）

## 目标与边界

1. **07 模拟资金账户**：新增独立入口 `/simulation` 并加入主导航，复用现有 `SimBook.vue`、账户、归档与幂等逻辑；不新建第二套账本。同一账号从持仓页或独立入口读到的初始资金、持仓、权益与流水一致；切换账号不显示上一账号数据。
2. **10 模拟交易复盘**：在预测详情提供“记录模拟交易”，带入股票与本人预测编号，填写成交信息和个人理由，用户确认后才写入模拟账本；流水保存预测编号、预测原点、模型版本、理由和登记时间。复盘页分开显示模型误差、价格不变基线误差和模拟交易盈亏；未到期显示核验进度；按服务器登记时间与预测目标日客观标注“补记/事后关联”，不把事后补记当作事前预测决策。
3. **30 预测表现统计**：核对并补齐成绩单的第 1–5 日分项与有效样本数；模型与价格不变基线只比较同一批同时具有两种误差的有效日期；列表分页或核验读取失败时明确标注统计不完整。
4. **31 历史预测回放**：选择本人已有核验结果的记录，从预测原点开始逐日揭示实际价格与误差，支持暂停/继续、上一步、重播；只读旧记录，缺失日留空，未揭示的目标日不在页面中渲染实际值与误差。

不做：自动交易、自动下单、自动发起新预测、自动 AI 调用、历史流水回填关联、归档恢复、跨库联表。

## 服务与边界

- 跨服务只通过 HTTP 接口传递引用，不跨库联表：用户服务保存可选预测引用；预测服务核验归属与记录并返回只读基线信息。
- 预测引用可选；旧流水、CSV 导入流水和旧归档保持无关联且可正常读写。
- 预测服务不可用：保存新关联流水时校验失败关闭，不落库并提示稍后重试；已保存的关联流水保持可见，复盘页仅对预测/核验读取失败区域显示重试提示，不影响账本金额与流水。

## 数据迁移（用户服务 V14，只追加）

`V14__simulation_trade_prediction_link.sql`：在 `simulation_trade` 追加可空列

| 列 | 类型 | 说明 |
|---|---|---|
| `prediction_id` | `CHAR(36) NULL` | 关联的预测编号（本人预测） |
| `prediction_origin_date` | `DATE NULL` | 保存时由预测服务确认的预测原点日 |
| `prediction_model_version_id` | `VARCHAR(64) NULL` | 保存时预测的模型版本（modelId） |
| `prediction_reason` | `VARCHAR(200) utf8mb4_bin NULL` | 个人理由，非空，≤200 字，无控制字符 |
| `prediction_recorded_at` | `DATETIME(3) NULL` | 服务端登记时间（UTC 存储） |

约束：`CHECK` 五列同时为空或同时非空；旧行保持全空。归档表结构不变，归档快照 JSON 随新 `Trade` 结构保存预测引用；读取旧归档时缺失的 `prediction` 字段解析为 `null`。不新增表，测试夹具清表清单不变。

## 接口契约

### 预测服务：内部只读预测引用

`GET /internal/v1/predictions/{predictionId}?userId={uuid}`

- 仅内部服务调用：`/internal/**` 经 `ModelRequestFilter` 校验 `X-Service-Token`；无有效令牌 401，未配置令牌 503。
- 参数：`predictionId`、`userId` 必须为规范 UUID；query 只允许 `userId` 单个参数，重复或多余参数 400 `PREDICTION_REQUEST_INVALID`。
- 只读查询 `forecast_request where user_id=? and prediction_id=?`（不触发 `forecast_user_guard` 写操作）：非本人或不存在统一返回 404 `RESOURCE_NOT_FOUND`，不泄露他人记录是否存在。
- 成功响应 `ApiResponse.data`：

| 字段 | 说明 |
|---|---|
| `predictionId` / `instrumentId` / `horizon` | 与记录一致 |
| `state` | `RUNNING`/`SUCCEEDED`/`FAILED` |
| `hidden` | 是否已从本人列表隐藏 |
| `createdAt` | 预测创建时间（ISO Instant） |
| `modelId` / `modelArtifactId` | 模型版本编号与制品名（来自 `modelSnapshot`） |
| `originDate` / `originRawClose` | 仅成功且有快照时给出；快照异常时为空 |
| `points[]` | `{step,targetDate,referencePrice}`；仅成功且有快照时非空 |

- 无数据库写入、无预测执行、无 AI 调用。

### 用户服务：追加流水支持可选预测引用

`POST /api/v1/users/me/simulation-trades` 请求体不变：`{requestId, expected, rows[]}`；`rows[]` 的行新增可选 `prediction`：

```json
{"prediction":{"predictionId":"<uuid>","reason":"个人理由"}}
```

- 客户端只能提交 `predictionId` 与 `reason`；若携带 `originDate/modelVersionId/recordedAt` 等派生的字段则 400 `VALIDATION_FAILED`（由服务端回填，不信任客户端）。
- 响应与 `GET /api/v1/users/me/simulation-trades` 的流水行新增 `prediction`（无关联为 `null`）：

```json
{"prediction":{"predictionId":"...","originDate":"2026-12-15","modelVersionId":"...","reason":"...","recordedAt":"2026-12-16T02:15:00.123Z"}}
```

服务端登记时按以下规则校验（逐条流水，先于写库；任一失败整批不写入）：

| 场景 | 判定 | HTTP / 错误码 |
|---|---|---|
| 预测不存在或属于他人 | 预测服务 404 / 非本人 | 422 `SIMULATION_PREDICTION_INVALID`（“预测记录不存在或不属于当前账号”） |
| 预测未成功完成或缺少原点/逐日依据 | `state != SUCCEEDED` 或快照缺原点/价格点 | 422 `SIMULATION_PREDICTION_INCOMPLETE` |
| 预测已隐藏 | `hidden == true` | 422 `SIMULATION_PREDICTION_HIDDEN` |
| 股票不一致 | 预测 `instrumentId != 流水股票` | 422 `SIMULATION_PREDICTION_INSTRUMENT_MISMATCH` |
| 预测晚于成交 | 预测 `createdAt` 的上海本地日期 > 成交日期，或预测原点日 > 成交日期 | 422 `SIMULATION_PREDICTION_TIME_VIOLATION`（“预测生成日期晚于成交日期，不能用之后才生成的预测解释该笔模拟交易”） |
| 预测服务不可用/超时/内部鉴权失败/响应异常 | Feign 失败或响应非 `OK` | 503 `PREDICTION_SERVICE_UNAVAILABLE`（“预测校验暂不可用，模拟交易未保存，请稍后重试”） |
| 理由为空、超 200 字或含控制字符 | 服务端清洗后校验 | 400 `VALIDATION_FAILED` |

幂等与并发：相同 `requestId` 且数据（含预测编号与理由）一致时返回已保存流水，不重复调用预测服务；相同 `requestId` 但数据不同 409 `REQUEST_CONFLICT`；不同 `requestId` 但 `expected` 过期 409 `REVISION_CONFLICT`。作废最后一笔、归档重置与 CSV 导入保持原规则；归档快照保留预测引用。

配置：用户服务新增 `aistock.prediction.url: ${PREDICTION_SERVICE_URL:}` 与 `stock-prediction-service` Feign 超时（connect 2000ms / read 3000ms）；部署 compose 为用户服务注入 `PREDICTION_SERVICE_URL`（默认 `http://stock-prediction-service:8080` 由部署编排决定，未实际更新容器前不视为已部署）。

### 前端入口与路由

- 新增路由 `/simulation` → `pages/simulation/SimulationPage.vue`（`meta.requiresAuth`），主导航新增“模拟账户”链接（位于“我的持仓”之后），`App.test.ts` 同步。
- 独立入口含页签：“模拟账本”（复用 `SimBook`）与“预测复盘”；支持 query `tab=review&predictionId=` 定位。持仓页底部 `SimBook` 入口保留。
- 预测详情（新预测与历史预测均可用）：成功记录提供“记录模拟交易”按钮，打开确认表单，自动带入股票、预测编号、预测原点、模型版本；用户填写方向、成交日期、股数、成交价、费用、个人理由（必填）并确认后提交。成功后回跳到 `/simulation?tab=review&predictionId=<id>`；失败在原位显示可读错误，不自动重试为不同请求。
- 复盘页：按预测编号分组展示已关联流水；分别展示模型误差、基线误差、模拟交易盈亏、核验进度（已核验 x/5）；预测/核验读取失败仅在对应卡片提示并允许重试；读取不自动产生预测或 AI 请求。
- 成绩单：新增 T+1…T+5 分项（有效样本数、模型误差、基线误差、方向命中）与汇总有效样本数；模型与基线仅用同一批有效日期；任一页读取失败标注不完整并显示失败来源。
- 历史回放：在预测历史页嵌入“历史预测回放”，仅列出本人有已核验点的记录；逐日揭示，缺失日留空，未揭示目标日的实际价格/误差不渲染；支持暂停/继续、上一步、重播。

### 口径定义

- **有效样本（成绩单）**：核验状态为 `VERIFIED`、步骤 1–5、非隐藏、预测成功且同时具备模型误差与基线误差的预测点；同一记录同一步骤去重。分项样本数为该 T+i 的有效点数。
- **模型误差 / 基线误差（复盘）**：取当前核验结果中已核验点，模型误差 = `normalizedAbsoluteError`（|参考价−实际价|/原点收盘），基线误差 = `baselineNormalizedAbsoluteError`（|原点收盘−实际价|/原点收盘）；仅对同一批两者均存在的已核验日期取平均；无共同有效日期时显示“暂无可比较数据”。
- **模拟交易盈亏（复盘）**：对同一 `predictionId` 下当前账本有效流水聚合：净股数 `ΔQ = Σqty`，净现金流 `C = −Σ(qty×成交价 + 费用)`（单位分），以最新已核验收盘价 `P` 计：盈亏 = `ΔQ×P + C`；无已核验点时显示待核验，不估算。费用计入成本/扣减。
- **事前/补记标注**：登记日期 = `recordedAt` 的上海本地日期；成交日早于登记日标注“补记成交”；登记日晚于预测首个目标日标注“事后补记关联，不构成事前预测决策”；否则标注“事前关联”。预测被隐藏后复盘页提示“原预测已隐藏”，仅展示已保存引用与盈亏口径。

## 失败测试清单（先写测试再实现）

后端用户服务（单元/控制器/隔离 MySQL）：
1. 跨账号关联：他人 predictionId → 422 `SIMULATION_PREDICTION_INVALID`，账本不写入；预测服务按 userId 查询返回 404。
2. 股票不一致：预测股票与流水股票不同 → 422 `SIMULATION_PREDICTION_INSTRUMENT_MISMATCH`。
3. 重复点击：相同 requestId+相同数据重复提交只落一条且第二次不调用预测服务；同 requestId 不同数据 409；过期 expected 409。
4. 预测晚于成交：预测创建日或原点日晚于成交日 → 422 `SIMULATION_PREDICTION_TIME_VIOLATION`；同日或早于成交允许。
5. 记录隐藏：隐藏预测关联 → 422 `SIMULATION_PREDICTION_HIDDEN`；已关联后再隐藏，流水引用保留可读。
6. 历史归档：含预测引用的归档快照可读回引用；旧格式归档（无 prediction 字段）读取为 null 且不报错。
7. 预测服务不可用：Feign 异常/非 OK → 503 `PREDICTION_SERVICE_UNAVAILABLE`，不写入；已保存交易仍可读取。
8. 理由与客户端伪造字段校验：空理由、超 200 字、控制字符、客户端携带 originDate/recordedAt → 400。
9. 旧流水与 CSV 导入无关联仍正常；控制器严格字段与序列化 JSON 形状（`prediction` 嵌套）。
10. 预测服务内部接口：无令牌 401、参数校验 400、跨账号 404、成功返回原点/版本/逐日点且不修改 `forecast_user_guard`。

前端（Vitest）：
1. `App.test` 主导航含 `/simulation`；路由守卫需要登录；切换 owner 重新挂载不显示上一账号数据。
2. `PredictionResult` 成功记录显示“记录模拟交易”，失败/运行中不显示；确认前不提交，确认后调用 `addSimulationTrades` 携带股票、数量、预测编号与理由并回跳复盘页；服务端错误展示可读文案。
3. `SimulationReview`：分开展示模型误差、基线误差、模拟交易盈亏（含公式与费用）；未到期显示 `x/5` 进度；预测读取失败保留已保存流水摘要并显示重试；隐藏预测提示；补记/事后关联标签。
4. `PredictionScorecard`：T+1…T+5 分项与有效样本数；仅同批有效日期平均；列表分页失败或核验失败显示“统计可能不完整”及失败来源。
5. `PredictionReplay`：逐步揭示；未揭示步骤的 DOM 中不存在后续实际价格与误差；暂停/继续、上一步、重播；缺失日留空；未核验记录不进入可选列表或明确提示。
6. 纯函数测试：分组、误差均值、盈亏、标签、分项统计。

## 验收与证据

- 数据库：空库初始化 V1–V14、旧库（停在 V13）升级到 V14、重复启动无变更，均在隔离 MySQL 实例验证。
- 接口：用户服务与预测服务相关单测、隔离 MySQL 测试（`AUTH_TEST_DB_*`）通过；记录未运行的全量测试范围。
- 前端：相关测试与类型检查/生产构建通过。
- 浏览器：桌面与 375px、深色模式、键盘走通“预测详情→记录模拟交易→复盘页”“成绩单分项”“历史回放”；留存脱敏截图与测试输出，未实际做的 Docker 部署/回退步骤只列为待执行清单，不写成已完成。
