# 管理员公告管理页（H 批 37）

作用：`/admin/announcements` 管理员页。`AdminAnnouncementsPage.vue` 依赖 `src/api/announcements.ts` 与 `src/pages/announcements/announcementView.ts`，实现状态筛选（全部/草稿/已发布/已下线）、最近 100 条列表、创建草稿、详情与操作历史、编辑、发布/下线/重新发布、幂等重试、冲突/非法状态刷新提示；测试见 `AdminAnnouncementsPage.test.ts`。接口、状态机、幂等、审计与集成路径统一记录在 `src/pages/announcements/README.md`。
