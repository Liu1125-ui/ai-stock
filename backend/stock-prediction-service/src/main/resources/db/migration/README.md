作用：模型库迁移目录。方法：Flyway只在stock_prediction执行不可变版本与发布审计DDL，测试仅临时stock_prediction_test。

V3：本人同步预测请求与guard锁，唯一(user_id,operation_id)，可扩展horizon数值，状态终态与snapshot约束。只在stock_prediction创建；用户、行情输入引用为REF，无跨服务外键。成功不可被普通操作重写，隐藏仅列表标记。

V4：独立forecast_verification版本、回执与当前指针。预测/真实证据/规则唯一键去重，LONGTEXT+JSON_VALID保留快照；不更新forecast_request.snapshot_json，不创建跨库外键。

V10仅新增预测服务本库的持仓分析操作和不可变结果；不会修改用户持仓或行情表。固定30秒处理期限及45秒租约，重放不重新取数。保留已存预测与对比；回退代码时保留新表与记录。

V11：持仓问答操作与结果，仅预测库owner复合外键；不修改旧估值，不新增跨库关系。

V12：分析操作增加execution_generation/fencing_revision/context_ready；旧记录默认1/1/true并保留已有上下文。新准备操作显式false，终态保持不可逆；未修改旧V6迁移、旧结果或跨服务表。当前仅隔离测试迁移，不能回退删除列来代替业务恢复。
