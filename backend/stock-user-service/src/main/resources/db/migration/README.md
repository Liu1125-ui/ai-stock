# Flyway迁移

V1__account_auth.sql创建账号、注册挑战、派发意图、注册回执、会话、实验授权、审计、限频桶及管理员初始化锁。

实现：InnoDB事务、同库外键、规范化邮箱唯一约束、生成列确保每个用户最多一个有效实验授权；验证码挑战先于账号创建。仅创建管理员初始化锁，不预置账号和密码。

V8__password_reset：新增本人密码重置挑战与派发记录；仅保存挑战/验证码摘要和必要状态，不修改旧账号与旧表。重置成功更新密码、凭据版本和 revision，并注销全部会话。

V9__position_import：新增持仓 CSV 导入回执表 position_import_operation；保存请求指纹、前后整体版本、导入计数和时间，不修改手工持仓、手工回执或估值历史。表通过 user_id 引用本库账号；生产迁移须在部署导入版用户服务时应用。

V10__simulation_account：新增模拟账户设置表 simulation_account（初始资金、revision、时间戳）；仅保存初始资金设置，不保存现金/持仓/盈亏快照，不对旧流水补初始资金。初始资金只在空账本可设置，有流水后由应用锁定；`simulation_trade` 不变。当前生产用户库迁移到 V9，部署阶段 1 用户服务时应用 V10。

V11__simulation_trade_note_void：`simulation_trade` 增加 `note`（utf8mb4，默认空）；新增 `simulation_trade_void` 保存逐笔作废与请求编号（用户+序号、用户+请求编号唯一，外键指向流水）。已有流水备注为空；作废只标记不删除。

V12__simulation_archive：新增 `simulation_archive` 保存重置前快照、初始资金、行数、请求指纹与归档时间；归档只增不删。重置会删除当前作废/流水并清空初始资金，归档保留。

V13__simulation_import_operation：新增 CSV 回导回执表 `simulation_import_operation`；保存请求指纹、前后账户 revision、初始资金、导入/结果行数与时间，用于幂等重放和网络未知恢复。回导只允许空账本、最多 300 行；生产用户库尚未应用 V11–V13（阶段 5 部署时备份后应用）。

V14__simulation_trade_prediction_link：`simulation_trade` 新增可空预测引用列 `prediction_id`、`prediction_origin_date`、`prediction_model_version_id`、`prediction_reason`、`prediction_recorded_at`，并以 `ck_sim_trade_prediction` 约束全空或全非空；旧行保持无关联，不新建跨服务外键。只在空库初始化、旧库升级和重复启动验证通过后随用户服务部署；升级前保留 V13 备份。

V15__simulation_order：新增模拟委托表 `simulation_order`（`order_id` 主键、`user_id` 外键指向账号、股票代码、方向、数量、限价分、费用上限、买入冻结额、状态、原因码/原因、提交日、目标交易日、成交序号/成交价/费用/成交时间与时间戳），带用户/到期索引和 6 个检查约束（方向、数量/限价为正、状态枚举、买入冻结额/卖出无冻结、`FILLED` 成交字段全空或全非空）。`simulation_trade` 结构不变；旧库升级只应用 V15，空库初始化到 V15，重复启动无迁移。

V16__screening：新增 `screening_plan`（本人账号下唯一名称、规则 JSON、模型范围、时间戳）与 `screening_run`（客户端 `run_id`、可空 `plan_id`、方案名快照、规则/模型范围、交易日、`scanned/participated/missing/failed/hit_count`、命中快照 `hits_json` MEDIUMTEXT、时间戳；本人/时间索引与方案索引，账号外键）。旧库升级只应用 V16，不删除/不迁移旧数据。

V17__watchlist_groups_and_notes：新增 `watchlist_group_member`（用户+股票+分组成员，联合主键，账号外键，删除自选级联）与 `watchlist_note`（客户端 UUID、股票、正文、可选预测编号、创建时间，账号外键）；同一迁移将既有 `watchlist_label` 的非空 `label` 写入成员表作为分组（空标签不迁移），保留原置顶与自选。部署用户服务时应用，旧回滚镜像需先恢复部署前用户库。

V18__portfolio_ledger：新增 `portfolio_ledger`（每账号一份启用日期、期初持仓快照 `opening_json`、revision、时间戳）、`portfolio_tx`（追加式流水，主键 user_id+seq_no、账号内 `tx_id` 唯一、7 类 type 检查约束、有符号 `amount_fen` 现金影响、`payload_hash` 幂等/冲突校验、备注与时间戳）与 `portfolio_valuation`（每用户每日估值，`state` COMPLETE/INCOMPLETE 与 `market_value_fen/equity_fen` NULL 一致性检查、持仓/缺失 JSON、时间戳），均以 user_id 外键引用账号。旧数据不改写；旧库升级仅应用 V18，空库初始化到 V18，重复启动无迁移；回滚旧用户镜像前须先恢复部署前备份。

V19__learning_preferences、V20__backtest_strategies：E 批使用偏好/风险自测/学习收藏/知识测验四表与 F 批策略/回测两表（详见 E/F 批规格）；V20 为部署前 F 批最高迁移。

V21__feedback：G 批用户反馈三表 `feedback_ticket`（状态/分类/关闭时间一致性/修订检查）、`feedback_message`（作者角色/正文长度检查）与 `feedback_action`（角色/动作/前后状态/追踪长度检查，`(actor_id,request_id)` 唯一幂等）；外键指向本库账号与工单，不跨库。旧数据不改写；空库初始化到 V21、旧库升级仅应用 V21、重复启动 0 迁移；回滚旧用户镜像前须先恢复部署前用户库备份。
