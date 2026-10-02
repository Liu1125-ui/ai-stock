# 持久任务

作用：统一保存日线更新计划、任务和尝试，派发给行情服务，保留失败及重试记录。

实现方法：独立库短事务、行锁领取、唯一任务键、尝试令牌和 90 秒租约；最多三次自动尝试，退避 60/120 秒；手动重试保留既有尝试。HTTP 在事务外，数据产物仅保存版本引用。RUNNING 结果不确定时进入 RECONCILING 并查询 MS-02 回执，不盲目重新派发；旧令牌不能覆盖新尝试。每日计划计算北京时间最新到期日，重启和重复触发不重复建任务。

状态：QUEUED、RUNNING、RECONCILING、RETRY_WAIT、SUCCEEDED、EMPTY、FAILED、CANCELLED。当前已有历史的完整刷新空返回属于失败，不作为 EMPTY 成功展示。只有 FAILED 可手动重试，只有 QUEUED / RETRY_WAIT 可取消。所有内部接口先校验服务身份。
