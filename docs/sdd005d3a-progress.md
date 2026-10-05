# SDD ledger — plan: docs/superpowers/plans/2026-10-05-sdd005d3a-post-verification-plan.md

## 2026-10-05 当前切片：Task 2纯评价计算

BASE：4898675。用户继续“下一步”，沿用按步骤推进、固定目录、作者执行授权。

Ruling: 先执行Task 2并定义纯计算证据DTO，再实施Task 1/3 — Task 2不依赖网络/数据库，先固定数学与分母可减少后续集成误判；本轮范围是可独立测试的纯计算切片 — 若DTO与MS-02证据不同须显式映射，不能静默混用。主计划没有标全部完成。

Pre-flight: Task 1产生真实配对证据，Task 2消费股票/起点/目标日期/截止日与RAW/后复权实际点，Task 3读取固定成功快照并调用计算器。DTO不是来源可信性证明，版本hash、完整日历及发布租约仍归Task 1/3。禁止将fixture评价写入业务库。沿用当前工作目录与codex分支，不复制密钥或原权重到新worktree。

Task 2: RED — 新纯计算接口缺失造成testCompile失败，日志runtime/sdd005d3-calculator-red.log；随后实现记录、严格校验与BigDecimal计算。
Task 2: GREEN — VerificationCalculatorTest 8项，失败0/错误0，runtime/sdd005d3-calculator-green.log。
Task 2: 回归与最终一次独立审查进行中。审查范围仅纯计算切片，未把后续真实采集/存储/调度/页面缺失冒充本切片已实现。

## 未完成

Task 1真实证据采集发布/版本/回执，Task 3追加验证存储/内部编排未执行。D3B自动计划和本人验证页面未执行；FR-06事后验证未验收。当前真实预测五目标日未到，不产生未来实际行情或宣称准确性提升。

## 唯一最终审查与一次修复

独立reviewer verification_calculator_review：Critical 0、Important 3、Minor 1。三个Important为RMSE平方小量提前舍入、固定原点分母精度丢失、step整数溢出；新增四项测试（含两有效点手算对照），RED阶段12项中3项失败、9项通过，准确复现三个问题。一次修复保留开根前平方精度、归一化使用原始P0、step增加canConvertToInt。最终完整回归结果待本次命令结束记录；不启动第二轮审查。

Deferred Minor: Result.Point未提供单独带符号价格误差字段，目前有固定referencePrice/actualPrice和absoluteError；进入Task 3/页面契约前补signed error并测试，不将其默认为已实现。当前模块不对外发布JSON或用户结果，因此不改现有页面、不声称全部评价输出契约完成。

Task 2: 计算主体完成，最终12项纯计算及预测服务51项全回归（含该12项）失败0/错误0/跳过0，Maven verify打包成功；common2项另通过。见runtime/sdd005d3-calculator-final-green.log及docs/evidence/sdd005d3-calculator-20261005.json。三个Important均RED→GREEN，一Minor延期。当前纯计算未接API，因此未部署或更改运行中真实预测/行情。
