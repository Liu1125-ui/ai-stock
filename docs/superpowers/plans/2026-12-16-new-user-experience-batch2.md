# 新用户体验改进第二批实施计划

日期：2026-12-16。依据 [第二批规格](../specs/2026-12-16-new-user-experience-batch2.md) 执行。先补测试，再改实现。

## 本批步骤

- [x] 1. 新增技术详情组件，并接入预测验证、单股问答、持仓问答、持仓估值、股票对比五个普通用户流程。
- [x] 2. 新增 `/help` 使用说明与名词解释页面和顶栏入口。
- [x] 3. 新增 `/ai` AI 助手入口页，并加入已登录主导航。
- [x] 4. 为窄屏主导航增加“导航”展开/收起，保留管理员入口和权限规则。
- [x] 5. 补导航、帮助页、AI 入口、错误码折叠和移动导航测试。
- [x] 6. 运行定向测试、完整前端测试、类型检查和生产构建；回写实施记录。

## 预计修改文件

- `frontend/src/components/TechnicalDetails.vue`
- `frontend/src/pages/help/HelpPage.vue`
- `frontend/src/pages/ai/AiAssistantPage.vue`
- `frontend/src/App.vue`
- 五个错误码折叠页面及其测试
- `frontend/src/router/index.ts`

## 验证

在 `项目代码/stock-system/frontend` 下：

```text
pnpm exec vitest run src/App.test.ts src/components/TechnicalDetails.test.ts src/pages/help/HelpPage.test.ts src/pages/ai/AiAssistantPage.test.ts
pnpm test
pnpm typecheck
pnpm build
```

## 回滚

本批只改前端源码、测试和文档；恢复相应文件并删除新增页面即可。后端、数据库、部署配置和业务状态不变。

## 实施记录

2026-12-16 完成第二批，只修改前端源码、测试和本批文档：

- 新增 `TechnicalDetails.vue`；预测事后验证、单股分析问答、持仓问答、持仓估值生成和股票对比五个普通用户流程的原始错误码收进默认折叠的“技术详情”，主错误文案不再显示错误码。
- 新增公开的 `/help` 使用说明页和顶栏“使用说明”入口，覆盖第一次使用步骤、数据与模型边界及常用术语。
- 新增 `/ai` AI 助手入口页并加入已登录主导航；页面只列出单股分析、预测记录、股票对比、持仓估值四个可提问上下文，不自动调用 AI。
- 700 像素及以下宽度时，主导航和管理后台入口收进“导航”按钮；按钮带 `aria-expanded` 和 `aria-controls`，路由切换后关闭。桌面导航、管理员入口和训练工作台权限规则保持不变。
- 新增 `TechnicalDetails.test.ts`、`HelpPage.test.ts`、`AiAssistantPage.test.ts`；更新 `App.test.ts` 及五个错误码流程的测试。

验证结果：

- 定向前端测试：9 个文件、75 项通过。
- 前端完整测试：112 个文件、466 项通过。
- `vue-tsc --noEmit` 通过。
- `vite build` 通过，既有的大 chunk 提示保留。
- 未修改后端、数据库迁移、部署配置和现有业务接口。
