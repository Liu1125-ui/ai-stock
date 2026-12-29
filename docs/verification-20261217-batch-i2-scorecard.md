# I 批 I2 预测成绩单统计范围与核验状态验收记录

日期 2026-12-17；功能 30/31；问题 2、3；P0。实现范围：`frontend/src/pages/prediction-history/PredictionScorecard.vue` 及测试；核验/回放后端沿用既有接口与当前核验版本。

## 一、复现（截断）

- 构造 60 条可见预测：最早 10 条为 5 日预测且满足筛选，后 50 条为 1 日预测（可见但不满足本次成绩单条件）。
- 旧实现 `for(page=1; page<=10 && records.size<50; page++)` 只取最近 50 条，最早 10 条永远不可见，成绩单会得到 0 个有效样本；新测试 `reads all visible pages so early qualifying records are not lost to a recent-50 cap` 固定该场景，旧代码失败、新代码通过。

## 二、修复与口径

- 移除 50 条截断：按 `predictionHistory(page)` 读到 `page*size>=total` 或空页（最多 200 页保护）；隐藏记录不入统计；失败状态/非 5 日不进入有效点；本人记录由接口身份约束。
- 每笔预测只取 `verificationHistory(record.predictionId).current.result.points`（当前核验版本）；`collect` 按 `step` 去重、T+1..T+5；模型与基线只比较同批有效点；缺价/分母无效剔除；方向命中单独有效分母。错误/基线先逐点求比率再均值；零样本显示“—”。
- 新增可见计数：预测笔数（`scanned`）、有效点（`summary.count`）、不同目标日期（`dates`）、待核验点（`WAITING/PENDING`，当前核验点或 `expectedPoints`）；页面不再显示“上限 50 条”，明确“已读取本人全部 N 条可见预测”；分页/核验失败仍显示统计不完整并可重试。
- 回放/复盘状态文案沿用既有 `PredictionReplay` 实现（未到期、等待行情、等待核验、停牌、缺失、日历变化、失败、已核验；证据不足“状态待确认”，不凭当天日期推断停牌/失败）；本轮未改其代码。

## 三、测试

- `scorecard.test.ts` 5 项、`PredictionScorecard.test.ts` 4 项通过（含 0/5、1/5、4/5、5/5 回放测试沿用）；全量前端 **175 文件 / 839 项通过**。
- 新增 60 条截断回归测试通过（6 页读取、10 次核验、全部 60 条可见、10 个有效样本、不再显示 50 条上限）。
- 未改后端预测/核验接口；后端全量 1116（1 跳过）通过。
- 证据：`runtime/i1-frontend-full.log`、`frontend/src/pages/prediction-history/PredictionScorecard.test.ts`。

## 四、边界

- 本轮未新增预测服务端聚合接口；成绩单仍由前端读取本人分页记录+当前核验版本聚合，接口本身保留；分页总数据大时读取耗时未做压力测试。
- “待核验点数”来自当前核验点/期望点，未到期记录若 `expectedPoints` 为空可能少计；页面零样本/不完整均有提示。
- 未做真实跨账号浏览器复测；账号隔离沿用既有 H/G 验收与接口身份约束。
