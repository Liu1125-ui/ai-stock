# 第 11 点试点行情交易日历核验实施计划

> 实施时按下列顺序执行。每项先写用例并复现，再实现和复测。按当前会话逐项实施。

**目标** 从已发布日线判断五个试点是否休市、等待日线、更新失败或已核验。  
**架构** 行情服务持有市场日历和更新核验记录。定时任务调用现有 AKShare 采集，查询接口读取已保存的数据和核验结果。  
**技术栈** Java 17、Spring Boot、MySQL 8 与 Flyway、Vue 3、Vitest。  
**设计依据** [试点行情交易日历核验设计](../specs/2026-12-01-expanded-daily-calendar-design.md)。

## 现用版本验收

- [ ] **待办：验收五个试点的首轮自然更新。** 北京时间 2026 年 12 月 1 日 21:15 自然触发后，在已登录的详情接口读取五个标的的当前版本、最后交易日和更新错误。比对 11 月 30 日基准。结合行情服务日志区分未运行、请求失败、最新行未到和真实发布。
- [ ] 验收成功条件是五个标的均推进到 12 月 1 日，并逐个核对日线有且只有一条 12 月 1 日记录。保留源异常、旧版本仍可读取等证据，供补查策略决策。此阶段沿用已部署镜像和现有调度规则。

从项目根目录运行 `python scripts/check-expanded-daily-status.py 2026-12-01 --checked-after 2026-12-01T21:15:00+08:00`。仅对本机行情库执行查询。退出码 0 表示五个标的均有且仅有一条目标日记录且核验时间达到指定下限，1 表示存在待查项目，2 表示检查自身未能执行。结合任务日志核对触发来源。触发前实测五个标的的 11 月 30 日记录各一条，12 月 1 日日线均未发布。

**12 月 1 日实测：首轮到点漏跑。** 行情服务及 MySQL 在 21:15 前已停止。恢复原容器后，五个标的均返回 NO_CHECK_IN_WINDOW，已发布日线仍截至 11 月 30 日。现用版本验收保持待办。日历改造的漏跑恢复需要覆盖已有版本但错过计划时点的情况。

## 全局约束

- 五个试点为 HK00700、HK09988、SHE510300、SZE159919、SHI000300，使用 Asia/Shanghai 时区，首轮检查时点为工作日 21:15。
- 已发布版本不可回写。页面刷新只读。当前试点仅提供行情查询。
- 日历分 SH、SZ、HK 三个市场，沪深 300 指数要求沪、深日历给出一致结论。按上市地核对 ETF，半日交易计作一日。
- 五日预测继续使用既有独立日历。行情日期覆盖与最近一次采集结果独立保存和展示。
- 本地真实更新完成后再部署新规则。补查策略参数以首轮实测为依据。

## 第一步　日历版本和日期窗口

位置为 `backend/stock-market-service/src/main/resources/market-calendars/`、`quotation/ExpandedMarketCalendar.java` 与 `quotation/ExpandedMarketCalendarTest.java`。Java 文件位于行情服务对应的 main 和 test 包路径。

- [ ] 先写测试覆盖沪深与港股在 2026-10-02 的差异、港股 2025-12-24 半日交易、跨年年度缺失、沪深指数两市结论冲突、错误摘要和补充公告覆盖原规则。重放五份历史日期集合，两只港股各 267 个交易日，另外三个标的各 263 个。
- [ ] 将校对过的交易所年度公告转为 `市场-年份-版本.json`。字段包含市场、覆盖起止日、闭市区间、半日、特殊开闭市、来源与摘要。按文件清单指定生效版本，旧版本保留。对覆盖区间做自然日展开和重复规则检查，缺少相邻年度时返回未覆盖。
- [ ] 实现 `window(String instrumentId, LocalDate from, LocalDate through)`，返回预期交易日集合及所引用的市场日历版本。指数在两市节律不一致时返回未覆盖。单测先失败再通过，运行 `mvn -o -f backend/pom.xml -pl stock-market-service -am -Dtest=ExpandedMarketCalendarTest -Dsurefire.failIfNoSpecifiedTests=false test`。

## 第二步　核验判定与状态持久化

位置为 `quotation/ExpandedDailyVerification.java`、现有 `ExpandedDailyStore.java` 和 Flyway 下一顺位迁移文件。迁移写入独立的试点核验记录，MySQL 测试在 `quotation/ExpandedDailyVerificationMysqlTest.java`。

- [ ] 先写判定测试。同一工作日 21:14 和 21:15 的目标日分别为上一交易日与当天。候选仅缺最后应有交易日进入等待，超出约定期限记录超期。中间缺口、额外日期、价格异常、超时、日历不足分别得到可解释的结果。休市当天保留上个交易日，前序缺口仍应出现在结果里。
- [ ] 约定 `assess(VerificationInput)` 返回状态、预期交易日、已核对至自然日、日历版本、缺口及错误码。以最长已验证连续区间确定核对截至日。采用 `CLOSED`、`WAITING_DAILY`、`VERIFIED`、`UPDATE_FAILED`、`CALENDAR_UNKNOWN`。检查时点前依据最近完成的目标日，同时可展示今日尚未到检查时点。
- [ ] 让发布事务同时保存快照及核验依据。保存核验记录时携带标的、目标自然日、尝试号、状态、原行情版本或新行情版本、日历版本及时间。以独立的最新记录承载等待或失败，按行情版本返回其原始发布依据。相同内容重用原版本时，追加本次核验记录并保留原依据。
- [ ] 用隔离 MySQL 覆盖并发完成顺序颠倒、失败后精确回读原版本、相同数据重试、日历更正后原依据仍保留。运行 `pwsh -NoProfile -File scripts/check-comparison-update.ps1 -Modules stock-market-service -Tests ExpandedDailyVerificationMysqlTest,ExpandedDailyMysqlTest,MarketQueryMysqlTest`，核对全部通过。

## 第三步　定时更新与漏跑恢复

位置为现有 `quotation/ExpandedDailyRefresh.java`、`quotation/ExpandedDailyRefreshTest.java`，以及行情服务配置与 Compose 环境开关。

- [ ] 写固定时钟和模拟行情源用例，覆盖工作日 21:15 开始、休市免取数、一个标的超时后剩余标的继续、重复触发仅有一个有效执行、重启后只查最近尚未核验的目标日。
- [ ] 定时任务在调用行情源前使用第一步日历算出各自目标。为标的与目标日登记持久执行权，超时释放。外部请求在事务外执行，结果使用尝试号或等价版本条件回写。休市且旧版完整时直接登记核验，晚到的补查受单目标次数和截止时间约束。日历未知时保留发布指针。
- [ ] 新判定使用 `MARKET_EXPANDED_DAILY_CALENDAR_ENABLED` 控制，初始关闭。用单测复核开关关闭时沿用当前启动与定时行为。既有 `MARKET_EXPANDED_DAILY_REFRESH_ENABLED` 继续控制是否运行扩展行情任务。

## 第四步　查询及页面验收

位置为 `quotation/MarketQueryService.java`、`frontend/src/api/market.ts`、`frontend/src/pages/market/MarketAnalysisPage.vue` 与同名测试。

- [ ] 为试点日线响应增加可选 `verification`，包含 `state`、`expectedTradeDate`、`checkedThrough`、`calendarVersions` 和 `reasonCode`。沿用既有 `lastTradeDate` 表示行情数据截止日。旧客户端和旧记录允许没有新增字段。
- [ ] 先按设计验证页面能同时显示预期交易日和已发布日期。当前查询显示最近运行结果，指定版本显示原发布依据。历史页面刷新不发起采集。跑 `pnpm exec vitest run src/pages/market/MarketAnalysisPage.test.ts` 和 `pnpm run build`。
- [ ] 用两个港股、一个沪市 ETF、一个深市 ETF 和指数复核币种或点位、半日交易、节假日、刷新后日期一致，以及普通 A 股查询回归。

## 第五步　本机部署与验收

- [ ] 核对源日历有效期、首轮定时更新证据及晚到补查参数。备份行情库和相关镜像，先在隔离库完成迁移和测试。
- [ ] 本机先部署并保持新开关关闭，验证旧行情仍可查询。再启用日历规则，检查一次自然运行以及更新失败时的旧版本展示。
- [ ] 若需回退，关闭新开关并恢复相应镜像。保留原行情数据库卷、已发布版本和追加核验记录。

