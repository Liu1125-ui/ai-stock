# SDD010B1前两步部署审查与修复

2026-10-25。用户要求将已实现Task1/2独立部署，调整原计划“全阶段Task7才部署”的执行顺序；不代表Task3—7或FR-11完成。仅替换market镜像，无生产schema迁移，不更改公开页面/网关/调度及原开关。

独立审查范围867ab40..9c5c218，Critical0、Important1、Minor1。

Important：Constraint.headRevision使用默认long反序列化会接受1.9、字符串1和1e0，能够匹配当前revision1。已用真实MockMvc+隔离MySQL及本地collector复现：8项HTTP测试中3项应400实际200。修复复用现有StrictNonNegativeLongDeserializer；仅明确JSON整数可接受，缺失/null/负数/溢出继续拒绝。GREEN及完整回归结果后续追加。

Minor（保留）：新内部context GET成功响应有no-store，但有效服务身份下400/404/503走公共异常处理时缺少该头。当前仅内部安全错误，不含业务私有正文或会话；正常结果和认证拒绝都有no-store，不阻断本次发布。留待后续本阶段接口缓存头统一，不扩大此次修复面。

Declined to judge裁决：Task3—7非本次范围，保持未实现；镜像/健康/回滚由实际部署证据核验，备份不等于回滚演练；测试成绩以主执行者命令结果为准；真实供应商/数值预测/邮件不在本次授权范围，使用只读及隔离证据；工作区由主执行者git status核对。没有忽略额外业务或安全问题。