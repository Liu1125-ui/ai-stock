# 管理员反馈管理页（G 批 36）

作用：`/admin/feedback` 管理员页。`AdminFeedbackPage.vue` 依赖 `src/api/feedback.ts`、`src/pages/feedback/feedbackView.ts` 与 `src/pages/feedback/FeedbackThread.vue`，实现状态筛选、详情、受理/回复/关闭、操作历史与冲突刷新；测试见 `AdminFeedbackPage.test.ts`。接口、状态机、幂等与集成路径统一记录在 `src/pages/feedback/README.md`。
