# 持久任务

作用：统一保存日线更新计划、任务和尝试，派发给行情服务，保留失败及重试记录。

实现方法：独立库短事务、行锁领取、唯一任务键、尝试令牌和 90 秒租约；最多三次自动尝试，退避 60/120 秒；手动重试保留既有尝试。HTTP 在事务外，数据产物仅保存版本引用。RUNNING 结果不确定时进入 RECONCILING 并查询 MS-02 回执，不盲目重新派发；旧令牌不能覆盖新尝试。每日计划计算北京时间最新到期日，重启和重复触发不重复建任务。

状态：QUEUED、RUNNING、RECONCILING、RETRY_WAIT、SUCCEEDED、EMPTY、FAILED、CANCELLED。当前已有历史的完整刷新空返回属于失败，不作为 EMPTY 成功展示。只有 FAILED 可手动重试，只有 QUEUED / RETRY_WAIT 可取消。所有内部接口先校验服务身份。

D3B2新增PREDICTION_VERIFY与120秒租约，原MARKET_REFRESH保持90秒；同预测/截止/规则自动键幂等，尝试回执核对后再重试。SKIPPED_NOT_DUE转SKIPPED无版本，不算验证成功。内部POST /internal/v1/tasks/verifications允许受控创建；普通用户不能直接访问。PredictionTaskClient固定内部地址及SERVICE_TOKEN，正文128KiB、完整截止100/10秒、禁重定向，错operation/版本拒绝。

DailyVerificationPlan每60秒读取最多50条已到期预测，VerificationScanRepository持久游标与创建任务同短事务，revision CAS防并发跳页；网络失败不推进，扫描完成再循环捕获新记录。配置PREDICTION_VERIFY_PLAN_ENABLED启用计划，MARKET_WORKER_ENABLED沿用旧名作为共享任务worker开关；两者应同时启用。新的任务网络均在事务外，runOnce串行。

真实未来误差仍依赖目标行情；RAW更新事件与同RAW因子修订专项重核留D3B3，不能宣称自动发现全部来源修订。
