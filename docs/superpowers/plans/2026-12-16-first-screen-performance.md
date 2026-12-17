# 首屏性能实施计划

日期：2026-12-16。按 [规格](../specs/2026-12-16-first-screen-performance.md) 实施，先补测试，再改实现。

## 步骤

- [x] 1. 新增 Element Plus 按需注册模块，登记当前 17 个模板标签和 `v-loading` 指令。
- [x] 2. 将 `main.ts` 的全量 `app.use(ElementPlus)` 替换为按需注册，保留现有样式入口。
- [x] 3. 新增扫描测试，确保 `.vue` 模板中的每个 `el-*` 标签都被注册清单覆盖。
- [x] 4. 运行定向测试、完整前端测试、类型检查和构建，对比初始 JS/CSS 体积。
- [x] 5. 记录结果与仍需优化的项。

## 验证

在 `项目代码/stock-system/frontend` 下：

```text
pnpm exec vitest run src/element.test.ts src/App.test.ts
pnpm test
pnpm typecheck
pnpm build
```

## 回滚

恢复 `main.ts`，删除新增注册模块和扫描测试即可；页面、接口和数据无变化。

## 实施记录

2026-12-16 完成首屏性能第一批，未新增依赖、未改接口或业务：

- `main.ts` 移除全量 `app.use(ElementPlus)`，改为 `element.ts` 按需注册 17 个模板组件和 `v-loading` 指令；`ElMessageBox` 仍由用户管理页按需导入。
- 初始 JS 入口：优化前 1,079.28 kB（gzip 357.40 kB）→ 优化后 490.63 kB（gzip 174.04 kB），原始体积下降约 54.5%，gzip 下降约 51.3%。
- 初始 CSS 入口保持 371.97 kB（gzip 50.98 kB），本批未改 Element Plus 全量样式入口。
- 构建不再出现大 chunk 警告，但保留完整 Element Plus CSS 作为后续可继续优化的项。
- 完整前端测试：113 个文件、468 项通过；类型检查和生产构建通过。
- 新增 `element.test.ts`：扫描所有 `.vue` 模板中的 `el-*` 标签，保证后续新增标签必须登记；同时验证按需注册和 `v-loading` 安装。

2026-12-16 统一收口：前端已随 `aistock/frontend:final1216` 部署到本机容器；最终全量前端测试为 120 文件/500 项通过，类型检查和生产构建通过。详见 [本轮验收记录](../../verification-20261216-remaining-improvements.md)。
