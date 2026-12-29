# 持仓 CSV 导入规格

## 背景与边界

现有“我的持仓”支持手工新增、修改、删除和单条版本冲突保护；当前持仓由 `position_book` 整体版本与单条 `position.revision` 共同维护，估值分析保存的是独立快照。用户希望一次录入多只当前持仓，减少逐条手工输入。

本项是持仓维护的扩展，不新增业务条目，不改变手工维护语义和估值历史。CSV 只**新增或更新列出的当前持仓**；CSV 未列出的现有持仓保持不变，导入不执行删除。删除仍由手工移除完成。这样不会用不完整 CSV 意外清空现有持仓，也不修改已保存的估值快照。

## CSV 约定

- UTF-8 文本，允许开头 BOM；表头必须为 `instrumentId,quantity,averageCost`（忽略表头字段首尾空白，区分大小写）。
- 至少一行、至多 `aistock.positions.max-items` 行数据（默认 100）；纯空白行跳过；`instrumentId` 去除首尾空白并转大写。
- `instrumentId` 必须是 `SH`/`SZ` 加 6 位数字。
- `quantity` 为正整数，沿用现有股数上限（默认 1,000,000,000）。
- `averageCost` 为非负数，最多 30 个字符且最多 6 位小数，沿用现有成本上限（默认 1,000,000）；写入时按 6 位小数保存。
- 同一股票在文件中重复出现（按规范化代码判断）时，所有重复行都报错。
- 支持 RFC 4180 的引号字段、转义引号和 CRLF/LF 行结束；省略号、空行、错列等给出全局或逐行错误。
- 文件建议不超过 64 KiB；HTTP 请求体超过 128 KiB、CSV 超过 64 KiB 返回 413。
- 模板由页面生成：UTF-8 BOM + 表头；页面给出格式示例。模板不带示例数据行，避免误导入。

## 后端接口

均需登录会话和 CSRF，路径不接受查询参数，只能操作当前登录账号的持仓。

### 预检

`POST /api/v1/users/me/positions/imports/preflight`

请求：`{"csv":"..."}`，严格字段。

响应 `200`，`valid=false` 时也返回正常结构，用于显示逐行错误：

```json
{
  "bookRevision": "3",
  "valid": false,
  "errors": ["全局错误"],
  "rows": [{
    "line": 2,
    "instrumentId": "SH600030",
    "displayName": "中信证券",
    "quantity": "100",
    "averageCost": "25.860000",
    "action": "UPDATE",
    "currentQuantity": "1",
    "currentAverageCost": "20.000000",
    "errors": []
  }],
  "retained": [{"instrumentId": "SZ000002", "quantity": "5", "averageCost": "10.000000"}],
  "createCount": 0,
  "updateCount": 1,
  "unchangedCount": 0,
  "retainedCount": 1
}
```

- `rows` 与 CSV 数据行一一对应，`line` 为源文件行号；`action` 为 `CREATE`/`UPDATE`/`UNCHANGED`/`INVALID`。
- `retained` 是当前持仓中未出现在 CSV 的记录，明确保持不变；`current*` 为预检时的当前值。
- 仅在所有行和全局均无错误、至少一行时 `valid=true`。
- 逐行错误包含字段格式、重复代码、证券身份未核验或格式错误；全局错误包含表头、空文件、超行数、超过导入后持仓上限等。
- 预检只读，不创建 `position_book`，不写持仓、不保存回执。它读取当前持仓和整体版本，返回本次预检对应的 `bookRevision`。
- 每个唯一且格式合法的证券代码通过现有 `MarketIdentityClient` 核验（非 demo、来源 `stock-market-service`、代码一致），并取得显示名；不新增行情服务接口。市场身份服务不可用返回 `503 MARKET_SERVICE_UNAVAILABLE`。

### 确认导入

`POST /api/v1/users/me/positions/imports`

请求：`{"requestId":"<uuid>","expectedBookRevision":"3","csv":"..."}`，严格字段。

- 服务端重新解析、校验 CSV 和证券身份；若内容无效返回 `422 POSITION_IMPORT_INVALID`，不写库。
- 按规范化目标行与 `expectedBookRevision` 计算请求指纹；相同 `requestId` 的重放：
  - 指纹一致：返回原回执，不再写入；
  - 指纹不一致：`409 POSITION_REQUEST_CONFLICT`；
- 写事务内锁住 `position_book`，要求当前整体版本等于 `expectedBookRevision`；否则 `409 POSITION_IMPORT_CONFLICT`，要求重新预检。
- 对每行：当前不存在则新增；存在且数量/成本不同则更新并提升该记录 revision；存在且相同则不变。未列出的持仓完全不动。
- 若新增后总条数超过 `max-items`，返回 `422 POSITION_LIMIT_REACHED`；预检已经提前提示，确认时仍复核。
- 有任意新增或更新时整体版本 `bookRevision` 只增加 1；全部不变时不增加版本。新增记录 revision 从 1 开始，更新记录 revision 加 1，整体写入和回执在同一事务。
- 成功返回 `200`：

```json
{
  "requestId": "<uuid>",
  "state": "IMPORTED",
  "message": "持仓导入已保存",
  "expectedBookRevision": "3",
  "previousBookRevision": "3",
  "bookRevision": "4",
  "createdCount": 1,
  "updatedCount": 1,
  "unchangedCount": 0,
  "retainedCount": 1,
  "createdAt": "2026-12-16T00:00:00Z"
}
```

全部行与当前一致时 `state=UNCHANGED`，`bookRevision` 不变，仍保存幂等回执。

### 回执查询

`GET /api/v1/users/me/positions/imports/operations/{requestId}`

仅返回当前账号已保存的导入回执；不存在或属于其他账号返回 `404`。用于网络结果未知时先核对再决定是否重试。

## 数据与并发

新增迁移 V9 `position_import_operation`，以 `(user_id,request_id)` 为主键保存成功导入的指纹、状态、前后整体版本、四类计数和创建时间；不修改现有 `position`、`position_book`、`position_operation_receipt` 结构。`AuthDatabaseFixture` 清理列表同步包含新表。

- 导入与手工操作都以 `position_book` 行锁串行；导入后旧手工草稿因单条 revision 或整体版本变化不能再覆盖新数据。
- 回执、持仓、整体版本同事务；任一步失败全部回滚。
- 导入不写入或删除任何估值快照表，也不修改预测服务数据。
- 旧手工操作回执和操作查询保持原语义；导入回执使用独立接口，不与手工回执混用。

## 前端流程

“我的持仓”增加“CSV 导入”区域：

1. 下载模板；选择 CSV 文件（内容仅用于本次预检/导入请求，不在浏览器存储或服务端保存原文）。
2. 点击“预检”调用预检接口；显示当前持仓版本、逐行当前值与导入后值、动作、逐行错误、未列出的保留持仓和计数。
3. 只有预检有效且用户勾选“已核对预检结果”后才能“确认导入”；提交携带预检返回的 `expectedBookRevision` 和随机 `requestId`。导入操作不自动触发。
4. 导入期间以及有预检/待确认操作时，手工新增、编辑、移除、重新读取被禁用；取消预检后恢复。预检前若手工草稿未保存，禁止开始导入，避免覆盖草稿。
5. 网络结果未知时保留原 `requestId`、CSV 和版本，禁用其他写操作，提供“核对原操作”；确认无回执后才允许用原编号重试。确认/重试成功后刷新当前持仓。
6. 409 预检版本冲突时清空预览并要求重新读取、重新预检；422/413 显示服务端错误并清空失效预览。
7. 账号切换或组件卸载后迟到响应不能更新当前页面；导入不保存密码、验证码或登录信息。

## 验收与测试

- CSV 解析器测试：BOM、CRLF/LF、引号转义、空白行、错误表头、错列、未闭合引号、行号。
- 服务 MySQL 测试：预检计划/保留项/逐行错误/重复代码/证券未核验/市场不可用；新增、更新、不变、保留；整体版本只增加一次；单条 revision 正确；幂等重放、请求指纹冲突、整体版本冲突、计数上限、回执回滚与跨账号隔离；导入后手工无冲突的读取/操作回归。
- 控制器测试：认证、CSRF、严格 JSON、查询拒绝、请求体与 CSV 上限、操作回执归属。
- 网关策略测试：两个 POST 与一个 GET 回执路径精确放行，其他路径拒绝。
- 前端测试：文件选择与模板下载、预检成功/逐行错误/全局错误、保留项展示、确认门槛、成功刷新、401/409/422/503、网络未知的核对/重试与账号切换清理；类型检查与构建。
- 运行用户服务完整测试、网关完整测试、前端完整测试；不将未部署写成已完成。
