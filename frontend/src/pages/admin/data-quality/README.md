# 管理员数据质量
作用：按市场（SH/SZ/HK）与上海日期查看当日行情覆盖、缺失原因计数与样本、缺失明细（上限 500 条并标明截断）以及当日失败行情更新任务的跳转查询。
实现方法：页面 `DataQualityPage.vue` 通过 `src/api/marketQuality.ts` 调用 `GET /api/v1/admin/market-data/quality?market=&date=`（request 基路径 `/api/v1`），仅管理员可用；默认查询沪市与上海今天，修改条件后点击才发起请求。

- 只读：不触发采集、补取或修复；失败任务只给 `/admin/tasks` 的筛选 query 与链接，不跨库读取调度任务，也不声称失败任务与缺失证券一一对应。
- 不伪造：`expectedCount=0` 时 `coveragePercent` 为 `null`，页面显示“无法计算”而不是 100%；加载失败不显示或推测覆盖率；新条件查询失败不保留旧市场/旧日期的数据；同条件刷新失败保留旧结果并标明“尚未刷新”。
- 权限：401/403 清空数据并提示管理员访问已失效；角色变为非管理员时隐藏全部数据；切换账号清空并重新按默认条件查询，迟到响应按请求代次与账号身份隔离。
- 校验：`marketQuality.ts` 校验口径版本、响应回显的 market/date、`covered+missing=expected`、`sum(reasons.count)=missing`、明细升序且不超过 500、样本必须落在返回明细中且原因一致、覆盖率与计数一致且非全覆盖时不得为 100%、失败任务 query/link 必须精确等于当日 `type=MARKET_REFRESH&state=FAILED&createdFrom=date&createdTo=date`。
- 展示：`qualityPresentation.ts` 提供市场/原因文案、上海今天与查询校验、覆盖率与时间格式化；375px 下表单纵向排列、表格在可聚焦区域横向滚动；颜色使用主题变量与 `light-dark()` 适配深色。
- 路由/导航由 lead 接入：建议路由 `/admin/data-quality`，导航入口放“管理后台”；`/admin/tasks` 需读取 `?type/state/createdFrom/createdTo` 以让失败任务链接点开即筛选（lead 负责 TasksPage）。
