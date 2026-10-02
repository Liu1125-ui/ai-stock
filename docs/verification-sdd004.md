# SDD-004 验证记录
2026-10-02，行情持续更新。阶段暂未标全部完成：真实外部源成功发布仍待验证。

## 已验证
1. 全后端 -Pauth-integration,cli-build clean verify：129测试，失败0、错误0、跳过0。独立MySQL用户/行情/调度/邮件测试库，业务卷未用于自动化测试。
2. 前端18测试及TypeScript生产构建通过；原有大文件构建警告仍列待办。
3. Python容器17测试通过；新增日历完整性、休市行情拒绝、容量保护、SDK网络错误分类。SDK源码核对query_trade_dates字段与100020xx传输错误。
4. MS-02/MS-04/算法服务重建启动通过，原业务数据卷保留。内部未认证请求401；相同内部路径经过网关404。
5. 行情刷新6个MySQL测试验证新版本、回执复用、冲突、日历拒绝、源超时及过期发布；调度6个MySQL测试验证并发claim、去重、重试、取消、到期恢复与每日计划去重。
6. 三只股票真实刷新均失败，SDK在login前报告连接失败；本机public-api.baostock.com:10030 TCP连接也超时。拒绝发布，三个原版本仍为421条、最新2026-09-24、日历0。不得宣称已更新到2026-10-02。
7. 临时启用工作器且关闭每日计划，三只真实任务已创建。观察到SOURCE_UNAVAILABLE后进入RETRY_WAIT，带下次尝试时点；操作细节继续记录于忽略runtime/sdd004。

## 日志
runtime/sdd004/full-backend.log、backend-test-totals.json、frontend-tests.log、frontend-build.log、task1-red/green.log、task2-red/green.log、task3-red/final.log、source-classification-red/green.log、real-refresh.json、heads-before.tsv、tasks-observation.json、internal-boundaries.json。
宿主机Python依赖与容器不一致，自动化Python测试以项目固定容器依赖为准，未改动全局依赖。

## 使用
内部运维脚本 scripts/refresh-market.ps1：List查看任务，Submit提交已有真实股票，Get查看尝试，Retry仅失败任务，Cancel仅排队/等待重试。服务认证凭证只从忽略.env读取，不输出。
MARKET_WORKER_ENABLED/MARKET_PLAN_ENABLED默认false；当天20点后的计划生成及重启恢复已经通过隔离测试，实际每日更新成功未验收，不自动开启每日计划。管理员页面、股票目录与正式模型保持后续范围。

## 限制
外部源暂时不通，成功发布与前端FRESH验证未完成；本次质量校验未放宽，未使用合成行情替代。最终独立代码审查与实际重启结果在完成后补充，不能据当前测试声称全系统完成。
