# 基于 Transformer 的股票时序分析与辅助决策系统

这是毕业设计的持续开发工程。当前已完成五业务服务与网关的本机部署、邮箱验证注册与登录、本人资料、管理员基础权限，以及 SDD-003 的证券检索、本人自选股和真实历史行情分析。预测模型、五交易日结果、MaaS 解释及其他辅助决策业务仍在后续阶段；不能把历史走势图当成预测结果。

## 本机使用

工程根目录执行 pwsh -File scripts/start-local.ps1，浏览器打开 http://127.0.0.1:15173/。需要已验证邮箱账号登录。首页搜索真实证券，自选页管理本人股票，分析页默认展示三个月的 RAW 未复权日线和技术指标，可切换半年/一年。页面注明行情来源、截止日、质量与更新状态，预测入口当前禁用。

首次数据初始化经只读候选准备与受控 HTTP 导入完成，具体命令和版本证据见 docs/verification-sdd003.md。当前三只已发布股票 SH600030、SH600276、SZ000002 各有 421 条历史日线，最新日期 2026-09-24。在线 Baostock 探测成功不等于已自动发布最新日线。

## 项目结构

- backend/：Java 17 / Spring Boot 多模块；用户、自选、行情发布和查询等服务。
- backend/algorithm/：FastAPI 采集入口与未发布模型时的受控拒绝。
- frontend/：Vue 3、TypeScript、Pinia、Element Plus、ECharts。
- deploy/：Compose 与本机配置模板。
- scripts/：本机启动、验证与受控数据导入。
- docs/：SDD 规格、计划、执行与验收记录。

## 验证与边界

后端全量 115 项、前端 18 项、Python 12 项测试通过；本机 Compose 与真实浏览器业务链路及故障恢复已检查。详见 docs/verification-sdd003.md。已有 GitHub Actions 配置尚未在远程执行；当前无 Git 远程。CodeArts 生成代码要求尚无可核实源码证据，不能将现有 Codex 实现归为 CodeArts 产出。
