作用：模型库迁移目录。方法：Flyway只在stock_prediction执行不可变版本与发布审计DDL，测试仅临时stock_prediction_test。

V3：本人同步预测请求与guard锁，唯一(user_id,operation_id)，可扩展horizon数值，状态终态与snapshot约束。只在stock_prediction创建；用户、行情输入引用为REF，无跨服务外键。成功不可被普通操作重写，隐藏仅列表标记。

V4：独立forecast_verification版本、回执与当前指针。预测/真实证据/规则唯一键去重，LONGTEXT+JSON_VALID保留快照；不更新forecast_request.snapshot_json，不创建跨库外键。
