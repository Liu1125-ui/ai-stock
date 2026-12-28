# 模拟账本 2.0 阶段 2 规格：作废、归档重置、CSV 回导与备注

日期：2026-12-16。依据：[总体实施计划](../plans/2026-12-16-simulation-account-optimization.md) 与已确认决策。状态：阶段 2 规格稿，待实现；不表示功能已完成。

阶段 2 在阶段 1 账户化基础上增加：交易备注、只作废最后一笔有效流水、归档并重置、CSV 回导/导出。不实现 T+1、整手、行情校验（阶段 3），不实现权益曲线、回撤、胜率/盈亏比、基准（阶段 4）。

## 一、需求与验收目标

- **SIM-N1** 每条模拟流水可带可选备注；最多 200 个 Unicode 码点，不允许 ISO 控制字符；旧流水补空备注。备注在列表、作废保留行、归档明细和 CSV 导出中可核对。
- **SIM-V1** 只允许作废“当前最后一笔有效流水”；不直接修改或删除交易；作废记录保留并显示“已作废”，不参与现金、持仓、成本、盈亏、统计和导出。
- **SIM-V2** 作废是幂等追加操作：同一 `requestId` 重放不重复影响；同一请求编号用于不同目标序号返回冲突；并发追加/作废只会有一个按目标状态成功。非最后一笔、目标已被其他请求作废、目标不存在均拒绝并提示重新读取。
- **SIM-R1** 重置前必须归档当前账本的初始资金和全部流水（含已作废行及其标记）；归档只读、可查看、可导出；重置后当前账本为空、初始资金未设置、可重新设置。
- **SIM-R2** 重置要求当前存在流水，并校验 `expectedRows` 与 `expectedAccountRevision` 防止并发覆盖；同一 `requestId` 的重复重置返回原归档结果，不重复清空新账本。空账本不能重置，清空初始资金用账户接口的“清除初始资金”。
- **SIM-I1** CSV 回导只允许在当前活跃账本没有任何流水（含已作废行）时使用；最多 300 行、CSV 不超过 131072 字节；先预检、后确认，失败不落库。
- **SIM-I2** 预检返回逐行错误与可导入判定；确认时由服务端重新校验。导入沿用初始资金与现金校验：有初始资金时导入后任一时点现金不能为负。`requestId` 幂等，并可通过操作编号恢复回执；同一编号不同内容返回冲突。
- **SIM-I3** 导出当前账本时只导出有效流水（不含已作废行），带备注且可重新导入空账本；旧版 5 列导出（无备注列）仍可导入；作废行在归档明细/页面中可查，但不进入有效流水导出。
- **SIM-U1** 页面提供备注录入/显示、作废最后一笔、重置归档、归档列表/明细/导出、CSV 文件导入预检与确认；保留阶段 1 账户设置、现金/总资产/收益率、自动行情和旧本地流水空账本导入。
- **SIM-U2** 所有新接口继续使用本人会话、严格 JSON、CSRF、无查询参数、网关精确放行；不新增服务或跨库访问；不自动交易。

## 二、数据模型与迁移

用户库当前最高 V10。阶段 2 新增 V11–V13（版本号在实施时以当前历史为准）：

### V11：备注与作废

```sql
ALTER TABLE simulation_trade
  ADD COLUMN note VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '';

CREATE TABLE simulation_trade_void (
  user_id CHAR(36) NOT NULL,
  seq_no INT NOT NULL,
  request_id CHAR(36) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (user_id, seq_no),
  UNIQUE KEY uk_sim_void_request (user_id, request_id),
  FOREIGN KEY (user_id, seq_no) REFERENCES simulation_trade(user_id, seq_no)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
```

### V12：归档

```sql
CREATE TABLE simulation_archive (
  archive_id CHAR(36) NOT NULL,
  user_id CHAR(36) NOT NULL,
  request_id CHAR(36) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  initial_cash_fen BIGINT NULL,
  trade_count INT NOT NULL,
  effective_trade_count INT NOT NULL,
  snapshot_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (archive_id),
  UNIQUE KEY uk_sim_archive_request (user_id, request_id),
  KEY ix_sim_archive_user (user_id, created_at),
  FOREIGN KEY (user_id) REFERENCES user_account(user_id),
  CHECK (trade_count >= 0),
  CHECK (effective_trade_count >= 0),
  CHECK (effective_trade_count <= trade_count)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
```

`snapshot_json` 保存归档时全部 `Trade` 视图数组（含 `seq`、`note`、`voided`）；初始资金另存列。归档不保存现金/盈亏计算结果，避免与行情、后续算法漂移；查看时按归档内数据只读展示。

### V13：CSV 回导回执

```sql
CREATE TABLE simulation_import_operation (
  user_id CHAR(36) NOT NULL,
  request_id CHAR(36) NOT NULL,
  payload_hash CHAR(64) NOT NULL,
  state VARCHAR(16) NOT NULL,
  message VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  expected_account_revision BIGINT NOT NULL,
  account_revision BIGINT NOT NULL,
  initial_cash_fen BIGINT NULL,
  expected_rows INT NOT NULL,
  rows_after INT NOT NULL,
  created_count INT NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (user_id, request_id),
  FOREIGN KEY (user_id) REFERENCES user_account(user_id),
  CHECK (state IN ('IMPORTED')),
  CHECK (expected_account_revision >= 0),
  CHECK (account_revision = expected_account_revision),
  CHECK (expected_rows = 0),
  CHECK (rows_after = created_count),
  CHECK (created_count > 0),
  CHECK (created_count <= 300)
) ENGINE=InnoDB DEFAULT CHARSET=ascii COLLATE=ascii_bin;
```

- 迁移只做加法；旧流水 `note` 默认为空，旧账户/作废/归档/回执数据不存在时行为不变。
- 重置时删除当前 `simulation_trade_void` 与 `simulation_trade`，保留 `simulation_archive` 和 `simulation_import_operation` 回执；旧重放按原回执处理。重置后旧 `requestId` 不保证在业务上代表新账本操作，客户端应重新读取；这是允许的边界，不在本轮建设跨账本代次模型。
- 回导/重置请求指纹使用稳定字段拼接的 SHA-256；同 `requestId` 不同指纹返回冲突。

## 三、错误码与状态

- 400 `VALIDATION_FAILED`：JSON 格式/字段/类型/查询参数、非法备注、日期/数量/金额/代码等参数错误。
- 409 `REVISION_CONFLICT`：`expectedRows`/`expectedAccountRevision`/目标序号已变化、只能作废最后一笔、目标已被其他请求作废；提示重新读取。
- 409 `REQUEST_CONFLICT`：同一 `requestId` 被用于不同内容（作废目标、重置指纹或导入指纹不同）。
- 409 `SIMULATION_LEDGER_EMPTY`：当前没有流水却请求重置。
- 409 `SIMULATION_LEDGER_NOT_EMPTY`：当前账本非空却请求 CSV 回导。
- 409 `SIMULATION_ACCOUNT_LOCKED`：已有流水却修改初始资金（沿用阶段 1）。
- 413 `SIMULATION_IMPORT_TOO_LARGE` / 413 `PAYLOAD_TOO_LARGE`：CSV/请求体超过大小限制。
- 422 `SIMULATION_IMPORT_INVALID`：CSV 预检/确认校验失败；失败不落库。
- 404 `RESOURCE_NOT_FOUND`：归档或导入回执不存在/不属于本人。
- 422 `SIMULATION_CASH_INSUFFICIENT`：追加/导入后模拟现金为负（导入失败返回导入校验错误并保留具体资金信息）。

## 四、后端接口

所有接口均需登录；写接口走现有 CSRF/Origin；路径从本人会话取得用户；不接受 userId/查询参数。错误响应沿用 `{code,message,traceId}`，不伪造成功数据。

### 4.1 备注与读取/追加

- `GET /api/v1/users/me/simulation-trades`：返回全部流水（含已作废行），每条包含 `seq`、`id`、`date`、`qty`、`price`、`fee`、`note`、`voided`；按 seq 升序。
- `POST /api/v1/users/me/simulation-trades`：保持阶段 1 的 `requestId`/`expected`/`rows` 结构；`rows` 可带可选 `note`；返回全部流水视图。`expected` 为当前总行数（含已作废行）。现金/持仓/日期/300 条校验只针对有效流水（已作废行不参与），总行数上限仍为 300。追加成功后默认初始资金锁定保持（已有流水）。
- 备注规范化：缺省/null 存空字符串；去掉首尾空白；超过 200 码点或含控制字符返回 400；不接受客户端伪造 `seq`/`voided`（非默认值按非法输入处理或强制规范为新增行；实施时以拒绝伪造为优先）。

### 4.2 作废最后一笔

`POST /api/v1/users/me/simulation-trades/void`，严格请求体：

```json
{"requestId":"<uuid>","seq":3}
```

- 校验目标存在、未作废且是当前最高 seq 的有效流水；否则 409 `REVISION_CONFLICT`。
- 写入 `simulation_trade_void`（用户+seq 唯一）；相同 `requestId` 重放且目标一致返回当前全部流水；同编号不同 `seq` 返回 409 `REQUEST_CONFLICT`。
- 成功返回更新后的全部流水视图（目标 `voided=true`）；不改变总行数、初始资金和初始资金锁定；被作废行保留。
- 追加/作废/账户写入都锁定本人 `user_account` 行以串行化；并发时只有一个按目标状态成功。
- 作废后有效流水重新计算现金/持仓/盈亏；作废最后一笔全部后账本仍算有流水（不能直接设初始资金），可重置归档或继续追加新流水。

### 4.3 归档与重置

- `POST /api/v1/users/me/simulation-ledger/reset`，严格请求体：

```json
{"requestId":"<uuid>","expectedRows":3,"expectedAccountRevision":1}
```

  - 事务内锁本人账号：先查 `requestId` 是否已有归档（有则校验指纹并返回原归档摘要）；再校验当前总行数=expectedRows、账户 revision=expectedAccountRevision；否则 409 `REVISION_CONFLICT`；总行数为 0 返回 `SIMULATION_LEDGER_EMPTY`。
  - 归档当前全部流水（含 voided）和初始资金；`trade_count` 为总行数，`effective_trade_count` 为有效行数；请求指纹 SHA-256 由 expectedRows 与 expectedAccountRevision 计算（初始资金变化会推进账户 revision，故无需重复纳入指纹）。
  - 删除当前作废记录与流水；若存在账户行，将 `initial_cash_fen` 清空并 `revision+1`/更新时间；无账户行则保持无行。清空后返回归档摘要。
  - 同一 `requestId` 同指纹重放：即使新账本已有新流水或新初始资金，也返回原归档摘要，不重复清空。
- `GET /api/v1/users/me/simulation-archives`：返回本人归档摘要列表（archiveId、archivedAt、initialCashFen、tradeCount、effectiveTradeCount，按 archivedAt 倒序）。
- `GET /api/v1/users/me/simulation-archives/{archiveId}`：返回归档明细（含初始资金、归档时间、全部流水视图；含作废标记/备注）。不是本人/不存在返回 404。
- 归档不提供修改/删除；归档导出在档案明细上由前端生成有效流水 CSV；本轮不提供归档删除。

### 4.4 CSV 回导

- `POST /api/v1/users/me/simulation-trades/imports/preflight`，严格请求体 `{"csv":"..."}`；返回：

```json
{"valid":true,"errors":[],"rowCount":1,"expectedRows":0,"expectedAccountRevision":1,"initialCashFen":100500,"rows":[...]}
```

  - 当前活跃账本总行数 >0：`valid=false`，错误说明只有空账本可导入；仍可返回当前 counts/revision。
  - CSV 字节 >131072：413 `SIMULATION_IMPORT_TOO_LARGE`；为空/无数据行/超 300 行/表头错误/行格式错误均返回 `valid=false` 与逐行错误；`rows` 为解析出的合法行预览（不含 seq/voided）。
  - 对解析行按初始资金执行现金校验（失败转换为错误信息，`valid=false`）。
- `POST /api/v1/users/me/simulation-trades/imports`，严格请求体：

```json
{"requestId":"<uuid>","expectedRows":0,"expectedAccountRevision":1,"csv":"..."}
```

  - 幂等：先查本人+requestId 的导入回执；同指纹返回原回执；不同指纹 409 `REQUEST_CONFLICT`。
  - 校验当前总行数=expectedRows=0（否则 `SIMULATION_LEDGER_NOT_EMPTY` 或 `REVISION_CONFLICT`）、账户 revision 一致；解析并重新校验 CSV；不合法返回 422 `SIMULATION_IMPORT_INVALID`，不落库。
  - 现金校验以该时刻账户初始资金为准；通过后写入全部流水（seq 1..N，request_id=本次请求编号，note 按 CSV），写回执，返回回执；不改变账户 revision。
  - 并发追加/导入由用户行锁串行化；只有一个能把空账本填上；失败方得到冲突/非空错误。
- `GET /api/v1/users/me/simulation-trades/imports/operations/{requestId}`：本人回执查询；不存在 404。

CSV 格式：

- 编码 UTF-8，允许 BOM；最大 131072 字节；行分隔 CRLF/LF；最多 300 条数据行。
- 表头必须为 `日期,股票,股数(负数为卖出),成交价(元),费用(元)`，可追加第 6 列 `备注`；旧版 5 列表头兼容。拒绝其他列/列序。
- 日期 `YYYY-MM-DD`；股票 `SH|SZ` + 6 位数字；股数非零整数（正买负卖）；成交价/费用为元，最多两位小数，成交价>0、费用>=0；备注可选，规范化后最多 200 码点、无控制字符。支持标准 CSV 引号转义（备注含逗号/引号）。
- 行/列校验与现金/超卖/日期/300 条校验全部通过才可确认；错误返回行号+原因；失败不落库。

## 五、前端行为

- 模拟流水列表显示序号/日期/代码/股数/价格/费用/备注/累计已实现；已作废行标注“已作废”并显示删除线/弱化样式，不参与计算；只对最后一笔有效流水显示“作废最后一笔”，二次确认；作废后刷新流水与行情。
- 表单增加可选备注（最多 200 字）；提交/旧本地导入保留备注；导出只包含有效流水，字段为 6 列，备注正确转义。
- 导入表单仅在没有流水时显示：选择 CSV 文件 → 预检（展示行数/错误/可导入判定）→ 确认导入；确认后重新读取账户、流水和归档；网络未知用原 `requestId` 查询回执恢复；失败保留文件/预览不重复写入。
- 重置入口在有流水时显示：确认文案说明将归档当前账本并清空当前流水与初始资金；成功后重新读取账户、流水、归档；显示归档结果；失败/冲突重新读取。
- 归档列表显示归档时间、总条数/有效条数、初始资金；可查看明细（含作废行、备注），可导出归档有效流水 CSV；不提供归档删除/恢复。
- 所有新增写按钮沿用 `saving`/对应 loading 防重复；新增请求失败按 400/409/422 与网络未知区分，冲突后重读，不伪造成功。
- 引导/帮助页更新备注、作废、归档重置、CSV 导入边界；不把阶段 3/4 能力写成已可用。

## 六、测试清单

### 后端

- 迁移：V11–V13 在全新库/已有 V10 库/有旧流水的库应用；旧行 note 为空；外键、唯一约束、CHECK；重置删除顺序；Flyway 全量迁移通过。
- 备注：缺省/null/空白/200 码点/201 码点/控制字符/中文/emoji；追加、读取、归档快照、CSV 往返；旧本地导入无 note 兼容。
- 作废：最后一笔成功；非最后、已作废、不存在、seq 非法拒绝；相同 request 重放幂等；不同 seq 冲突；并发追加与作废；作废后现金/持仓/成本/已实现与手工核对一致；全部作废后初始资金仍锁定、可追加/重置；300 条总行数上限。
- 重置/归档：有流水/有初始资金/无初始资金/含作废行；expectedRows/账户 revision 不匹配；空账本；幂等重放不二次清空；并发重置/追加；归档快照完整性、只读、跨账号隔离、404；归档后账户 revision/初始资金/可编辑状态；流水删除顺序与失败回滚。
- CSV：5/6 列、BOM、CRLF/LF、引号/逗号/中文备注；表头错误、空文件、空行、超 300 行、超字节、日期/代码/股数/小数位/费用/备注非法；非空账本；现金不足；超卖/日期倒序；成功导入 seq/requestId/note；预检与确认；幂等重放/不同指纹冲突/操作回执查询；并发导入与追加；失败不落库。
- 接口：严格 JSON/字段/查询参数/大小、鉴权/CSRF/跨账号；归档路径/回执 UUID 校验；网关精确放行 GET/POST 与未授权路径/方法拒绝。
- 对拍：作废/重置后的前端有效流水汇总与后端校验/测试向量一致。

### 前端

- API 层：新增路径/方法/字段/严格错误；
- 纯函数：有效流水过滤、voided 行不参与计算与导出、备注转义、CSV 生成/回读（如前端解析）、归档摘要/明细格式化；
- `SimBook`：备注录入/显示/超长限制；作废最后一笔确认与失败；重置确认/成功/冲突；归档列表/明细/导出；CSV 文件选择/预检/错误/确认导入/回执恢复；旧版 5 列/新版 6 列；保留阶段 1 全部断言；无自动交易入口。
- 帮助页/引导更新；全量前端测试、`vue-tsc --noEmit`、生产构建及入口体积记录。

### 真实验收（并入阶段 5）

- 临时账号：设置初始资金→追加带备注流水→作废最后一笔→再追加→导出→重置归档→查看归档→空账本导入 CSV→再次作废/追加；核对现金、成本、盈亏、归档和回执；验收后清理。

## 七、兼容与边界

- 旧前端收到新增字段仍可工作；新前端依赖新字段/新接口，需与后端同批部署。旧本地流水 `note` 缺省为空；旧 CSV 5 列可导入。
- 归档与回执表只增不删；重置不会删除归档和导入回执；不实现归档删除/恢复、跨账本操作代次；旧请求编号在重置后不应被当作新账本业务请求重用。
- 作废采用追加标记，不物理删除；重置物理清理当前活跃流水（已归档），两者语义不同，界面明确提示。
- 暂不做：T+1/整手/行情校验、费用辅助、权益曲线/回撤/胜率/盈亏比/基准、真实持仓复制、作废原因字段/编辑备注、归档恢复。
