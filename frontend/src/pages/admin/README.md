# 用户管理
作用：管理员筛选普通账号、启停账号及授予实验权限。
实现方法：分页获取安全资料，变更携带revision并刷新列表；后端独立核验权限，页面不提供修改管理员角色入口。

模型管理ModelsPage：读取MS-03真实候选和推荐版本，分状态提供发布/未采用/下线/推荐/回滚；对话框要求理由与适用局限确认。2024模型与基线同验证期对比，2026回顾指标独立展示。网络失败保留同一operationId/请求重试，409刷新版本。审核记录按后端事件顺序显示。

G 批（2026-12-16）：新增 `feedback/AdminFeedbackPage.vue`（状态筛选、受理/回复/关闭、操作历史与追踪）、`data-quality/DataQualityPage.vue`（市场/日期覆盖率、原因与样本、缺失明细、失败任务跳转）、`audits/AuditsPage.vue`（追踪/操作编号合并查询用户与模型审计、任务操作历史入口）与 `statistics/AiUsageSection.vue`（AI 用量第 6 分区）；均只读或经既有会话/CSRF 管理接口，权限由网关与服务端双重校验，页面不显示敏感原文字段。路由与导航由 root 接入 `/admin/feedback`、`/admin/data-quality`、`/admin/audits`。
