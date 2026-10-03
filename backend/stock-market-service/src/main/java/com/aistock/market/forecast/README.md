# 版本化预测输入

作用：把已发布RAW版本、同源复权转换和未来交易日历冻结为不可变输入快照。
实现：Validator校验60行配对/单位/来源/日历；Repository以本库事务和唯一键保存快照及操作回执；Service计算稳定哈希、读取固定输入和判断新鲜度；Controller只开放带前置内部认证的发布/查询路由。不会改原始head，不生成模型结果。显式旧inputVersionId可供重试读取，但返回真实新鲜度；新预测必须另外检查时点、模型兼容和权限。
`GET /internal/v1/market/forecast-raw-window?instrumentId=`：准备阶段的内部读取，只返回当前RAW head固定版本的末60行与内容哈希，受CandidateRequestFilter认证；不使用用户Cookie接口、不扩大公共访问范围。
