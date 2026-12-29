# 前端通用组件说明

本目录存放跨页面复用的界面组件；业务页面专用组件仍留在各自页面目录或 `market/` 子目录。

- `InfoTip.vue`：口径与免责声明收纳组件，支持 `popover`（点击 ⓘ 展开、Esc 关闭并还焦点）与 `details`（原生折叠）两种形态；用于将长说明从主阅读路径收起而不从 DOM 移除。
- `QuickSearchDialog.vue`：全局快搜弹窗，`/`（输入控件外）或 Ctrl/Cmd+K 唤起，支持最近浏览、页面快捷入口、键盘 ↑/↓/Enter 直达与 Shift+Enter 打开动作菜单。
- `quickActions.ts`、`QuickOrderDrawer.vue`、`QuickAlertDrawer.vue`、`CompareTrayBar.vue`：P1-1 跨页快捷动作（不跳页模拟限价委托抽屉、快捷阈值预警抽屉与最多 3 只的底部对比暂存条，按账号隔离）。
- `positionCalculator.ts`：P1-2 零浮点（整数分 / `BigInt`）加仓摊薄、日内做 T、回本涨幅/止损位测算与仓位红黄灯阈值分类纯函数。
- `ReadingTools.vue`：后台预测与技术信号提示，使用 `<Teleport to="body">` 展示 Toast，确保桌面与移动端均可见。
- `market/format.ts`：行情格式化唯一入口（价格、涨跌幅、万亿/万/亿金额、涨跌方向、千分位），所有界面禁止各自 `toFixed` 造格式。
- `market/quotePalette.ts`：涨跌配色方案（A 股红涨绿跌 / 国际绿涨红跌 / 色觉友好）与 CSS 变量应用。
- `market/ChartToolbar.vue`：K 线周期、指标开关与十字线/最新 OHLC 读数条。
- `market/chartOptions.ts`、`market/MarketChart.vue`、`chartTheme.ts`：ECharts 均线、成交量涨跌色、MACD、RSI、窗口高低点标注、停牌断线与主题/配色响应。

新增组件需同步补充 Vitest 测试，并保证浅/深色、375px 窄屏、44px 最小点击热区、键盘焦点可见与 `prefers-reduced-motion` 下的可用性。