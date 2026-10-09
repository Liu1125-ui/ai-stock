# 预警规则测试
作用：核验独立MySQL中的权限、幂等与修订并发；仅使用13316隔离测试库。

NotificationSecurityTest：匿名、伪造owner、来源/CSRF、未知字段、会话过期和body上限；NotificationAccessTest：当前资料owner、启用状态、故障关闭。
