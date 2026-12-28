# 新用户首次使用体验改进实施计划

日期：2026-12-16。按 [规格](../specs/2026-12-16-new-user-experience.md) 实施。先补测试，再改页面。

## 第一批（本轮实施）

- [x] 1. 在 App 导航中按当前账号的管理员或实验权限显示“训练工作台”。
- [x] 2. 增加首次使用引导组件，在首页为已登录账号显示一次，并按账号保存关闭状态。
- [x] 3. 在预测页加入固定的模型与数据边界说明；无已发布兼容模型时提供返回首页搜索的入口。
- [x] 4. 更新并新增前端测试，覆盖权限变化、引导关闭与账号隔离、预测页边界与入口。
- [x] 5. 执行相关测试、类型检查和生产构建，记录结果。

## 验证命令

在 `项目代码/stock-system/frontend` 下运行：

```text
pnpm exec vitest run src/App.test.ts src/components/NewUserGuide.test.ts src/pages/prediction/PredictionPage.test.ts
pnpm test
pnpm typecheck
pnpm build
```

## 回滚

本批只改前端文件及本计划/规格文档。若回退，恢复 `App.vue`、`App.test.ts`、`PredictionPage.vue`、`PredictionPage.test.ts`，删除 `NewUserGuide.vue` 及对应测试即可；后端、数据库、部署配置和已有数据不变。

## 后续批次

第二批已完成普通用户技术错误码折叠、统一名词解释、AI 助手入口和移动端主导航，详见 [第二批实施计划](2026-12-16-new-user-experience-batch2.md)。

以下仍属于后续候选，不在第一批自动实施：

- 预测完成和核验完成的站内消息，必要时增加邮件偏好控制。
- 找回密码、CSRF/密码错误与验证码收件故障的自助说明。
- 预测页动态展示推荐模型的真实评价摘要（需要明确对外评价口径）。
- 首屏分包和大包体性能优化，先做测量和基线。
- 持仓 CSV 导入、模拟账本新手引导。

## 实施记录

2026-12-16 完成第一批，仅修改前端源码、测试和本规格/计划文档：

- `App.vue` 主导航按 `auth.isAdmin || auth.profile.experimentAllowed` 显示“训练工作台”；首页按当前账号显示首次引导。
- 新增 `NewUserGuide.vue`，按账号在 localStorage 保存关闭状态（键 `aistock:new-user-guide:v1:<userId>`），不调用接口。
- `PredictionPage.vue` 增加模型与数据边界说明；无已发布兼容模型时提供“搜索其他股票”入口。
- 新增 `NewUserGuide.test.ts`；更新 `App.test.ts` 和 `PredictionPage.test.ts`。

验证结果：

- 定向前端测试：3 个文件、18 项通过。
- 前端完整测试：109 个文件、461 项通过。
- `vue-tsc --noEmit` 通过。
- `vite build` 通过，仍保留既有的大 chunk 提示。
- 未修改后端、数据库迁移、部署配置和现有业务接口。
