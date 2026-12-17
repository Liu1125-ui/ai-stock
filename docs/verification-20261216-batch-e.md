# 2026-12-16 E 批使用偏好、风险自测、个性化首页、学习中心、知识测验与通俗解读验收记录

## 结论

按《股票系统40项功能盘点与迭代计划》E 批完成了 **01 使用偏好、02 风险自测、03 个性化首页、04 学习中心、05 知识测验、06 通俗解读** 的规格、源码、迁移、测试、本机 Docker 更新部署与真实浏览器验收，本轮 6 项均可勾选。学习内容、风险自测与知识测验只调整学习材料的展示与排序，不改变账号权限、角色、历史持仓/预测/模拟数据，不构成正式风险评估或投资建议；除 06 复用行情页已有数据外不新增模型调用或计费。论文正文未改动，已实现范围同步列入待办。

## 一、范围与口径

- **01 使用偏好（用户库 V19 `user_preference`）**：每账号一行，默认 `homeMode=BEGINNER`（新手优先学习）、`explanationStyle=PLAIN`（通俗）、`onboardingState=PENDING`、`revision=0`，无行时 GET 返回默认值且不写行。`GET/PUT /api/v1/users/me/preferences`、`POST /preferences/skip`、`POST /preferences/reset`。PUT 三字段必填严格 JSON，修订不一致 409 `REVISION_CONFLICT`，非法枚举 422 `PREFERENCE_INPUT_INVALID`；skip 对首次/仍 PENDING 置 `SKIPPED` 保持当前值并递增修订，已 SAVED/SKIPPED 幂等不改修订；reset 校验修订后恢复默认 `BEGINNER/PLAIN` 并 `onboardingState=SAVED`、`revision+1`，返回 `customized=false`。偏好不影响权限、角色、邮箱验证、实验授权与历史数据。
- **02 风险自测（`risk_quiz_attempt`）**：固定问卷版本 `risk-quiz-v1`，7 题每题 0..3、原始分上限 21；`score=round(raw×100/21)`（HALF_UP）0..100，等级 `CONSERVATIVE` 保守型 0–39 / `BALANCED` 稳健型 40–69 / `AGGRESSIVE` 进取型 70–100，各附学习建议并标注“仅用于调整学习内容，不代替正式风险评估”。`GET /api/v1/users/me/risk-quiz` 返回问卷、评分说明、最近结果与本人历史；`POST /risk-quiz/attempts` 版本不符 409 `RISK_QUIZ_VERSION_MISMATCH`，漏题/多题/重复/未知题或选项 422 `RISK_QUIZ_ANSWER_INVALID`；作答快照 `answers_json` 保存题目/选项/分值，旧历史不随版本变化重算。
- **03 个性化首页（`MarketHomePage`）**：读取本人偏好（未加载/失败回退默认 `BEGINNER`，不阻塞搜索与行情），按 `homeMode` 用 CSS `order` 调整既有卡片顺序并显示 `home-mode-hint`（含修改偏好入口）：`BEGINNER` 主列学习入口卡→市场概览→市场情绪→搜索选股，近期动态自选→预测→消息；`PRO` 主列搜索选股→市场概览→市场情绪，近期动态预测→自选→消息；`HOLDINGS` 顶部最近估值卡优先、近期动态自选首卡；`RESEARCH` 顶部最近核验入口优先、近期动态预测首卡、其后自选→消息。`PENDING` 首次显示引导卡，可键盘选择并保存或跳过；保存/跳过后刷新保留；375px 纵向堆叠无横向溢出；账号切换重新加载并清空上一账号偏好（Pinia store 按 owner 隔离、generation 作废过期响应）。
- **04 学习中心（`learning_favorite`）**：学习目录为服务端固定只读内容（14 条、4 类 `INDICATOR/MARKET/SIMULATION/PREDICTION`，含标题、关键词、摘要与分节正文，口径与既有使用说明及 B/C/D 批一致，不承诺收益、不把指标写成买卖信号）。`GET /api/v1/users/me/learning` 返回偏好、最近风险等级、`recommendationBasis`（未测则说明仅按首页偏好）、`recommendedIds`（先按首页模式基础顺序，再追加最近风险等级对应条目，去重最多 6 条）、`favoriteIds`、分类与条目；`POST /learning/favorites` 未知条目 422 `LEARNING_ARTICLE_INVALID`，收藏/取消幂等。前端 `/learn`（需登录，顶栏“学习中心”入口）：多词搜索（标题/摘要/关键词/正文忽略大小写全部命中）、分类筛选、推荐标记与依据、空结果提示、收藏即时反馈失败保留原状态、条目详情与关联链接；从行情页跳转 `/learn?article=<id>&from=<原路径#锚点>` 打开对应条目并提供“返回原位置”，`from` 仅接受站内 `/` 开头且不以 `//` 开头，非法值忽略且不提供返回按钮。
- **05 知识测验（`learning_quiz_attempt`）**：固定题库版本 `quiz-v1`（8 题，每题关联目录条目 `articleId`，四选一）；题目接口不返回答案与解析。`GET /api/v1/users/me/quiz`、`POST /quiz-attempts` 版本不符 409 `QUIZ_VERSION_MISMATCH`、答案非法 422 `QUIZ_ANSWER_INVALID`。提交后服务端评分并保存快照（题目/选项/正确答案/解析），返回得分、答对数与逐题解析，错题可复查并链接对应条目；历史成绩保留题库版本与快照，`quiz-v0` 旧版本历史可点开复查旧解析。
- **06 通俗解读（`indicatorExplanation.ts` + `MarketAnalysisPage.vue`）**：MA/MACD/RSI 等固定两套文案 `PLAIN` 通俗 / `PRO` 专业（不调用模型、不计费）。行情分析页“日线与技术指标”区展示数据日期、MA5/MACD/RSI14 数值（沿用 `indicatorValue`，无数据标注原因并显示 `—` 不伪造）与三段当前口径解读，提供“通俗/专业”切换按钮（`aria-pressed`，默认取本人 `explanationStyle`，仅本地切换不写偏好、不发起网络请求）；切换前后日期与数值文本完全一致，注明“基础释义来自本地固定说明，不调用模型、不计费”；每条解读附 `/learn?article=...&from=<当前路径>#indicator-guide` 条目链接。
- **网关**：`ProxyHeaderPolicy` 精确放行 GET/PUT `/api/v1/users/me/preferences`，POST `/preferences/skip`、`/preferences/reset`，GET `/learning`，POST `/learning/favorites`，GET `/risk-quiz`，POST `/risk-quiz/attempts`，GET `/quiz`，POST `/quiz-attempts`；禁止 query 透传，拒绝方法/后缀/大小写变体，其余路由与鉴权不变。

## 二、代码与数据变更

- **规格**：`docs/superpowers/specs/2026-12-16-batch-e.md`。
- **用户服务（V19，迁移最高 V19）**：新增 `src/main/resources/db/migration/V19__learning_preferences.sql`（`user_preference`、`risk_quiz_attempt`、`learning_favorite`、`learning_quiz_attempt` 四表、检查约束、外键与索引）；新增 `com.aistock.user.learning` 包（偏好/风险自测/学习目录/知识测验记录、服务、控制器、固定只读内容与文案、严格 JSON 校验）；无新增必填环境变量。
- **网关**：`ProxyHeaderPolicy` 增加 E 批精确路由白名单与边界测试。
- **前端**：新增 `api/learning.ts`、`stores/preferences.ts`、`pages/learning/learningCenter.ts`、`LearningCenterPage.vue`、`LearningCatalogPanel.vue`、`RiskQuizPanel.vue`、`KnowledgeQuizPanel.vue`、`pages/market/indicatorExplanation.ts`、`components/PreferenceOnboarding.vue`、`pages/profile/PreferenceSettings.vue`；接入 `MarketHomePage.vue`（按模式 `order` 排序、学习入口卡与 `home-mode-hint`）、`MarketAnalysisPage.vue`（`#indicator-guide` 日期/数值/双口径解读/本地切换/条目链接）、`ProfilePage.vue`（偏好设置）、`App.vue` 与路由（`/learn` 与顶栏入口）；新增 API、store、纯函数、组件与页面测试并更新受影响既有测试。
- **部署配置**：无新增必填环境变量，无新增可选开关（沿用既有配置）。

## 三、迁移与测试

- **隔离 MySQL（独立一次性容器 `aistock-sdd002-auth-test-mysql`，`127.0.0.1:13316/stock_user_test`，验收后已删除容器与 secret 文件）**：
  - `LearningMigrationMysqlTest`（1）：空库初始化至 V19、V18→V19 升级保留旧数据、重复启动 0。
  - `LearningMysqlTest`（5）：偏好默认/保存/跳过/恢复默认/修订冲突/账号隔离；风险自测评分边界/版本不符/答案非法/历史；收藏幂等与非法条目；知识测验评分/解析快照/版本与未知答案/旧版本历史保留/推荐随偏好与风险等级变化。
  - `BatchEControllersTest`（3）：严格 JSON 字段/重复字段/尾随内容/query/超限 413/业务错误状态映射。
  - 含隔离 MySQL 的用户服务全量 **247 项 0 失败**（`runtime/batch-e-backend-mysql-full-test.log`，`BUILD SUCCESS`）。
- **非 MySQL 全量**：`mvn -f backend/pom.xml -pl stock-gateway,stock-user-service -am test` 通过（common 67、网关 **115 项** 0 失败、用户服务 **96 项** 0 失败，`runtime/batch-e-backend-full-test.log`）；`package -DskipTests` 通过（`runtime/batch-e-backend-package.log`）。
- **前端**：新增 `api/learning.test.ts`、`stores/preferences.test.ts`、`pages/learning/learningCenter.test.ts`、`LearningCenterPage.test.ts`、`LearningCatalogPanel.test.ts`、`RiskQuizPanel.test.ts`、`KnowledgeQuizPanel.test.ts`、`pages/market/indicatorExplanation.test.ts`、`MarketAnalysisPage.explanation.test.ts`、`MarketHomePage.preferences.test.ts`、`PreferenceOnboarding.test.ts`、`PreferenceSettings.test.ts`；更新 `App.test.ts`、`ProfilePage.test.ts`、`MarketAnalysisPage.test.ts`。全量 **149 文件 669 项全部通过**（`runtime/batch-e-frontend-full-test.log`，72.27s）；`npm run typecheck` 与 `npm run build` 通过（`batch-e-frontend-typecheck.log`、`batch-e-frontend-build.log`，built in 14.50s）。

## 四、部署、备份与运行核对

- **部署前状态**（`runtime/batch-e/backup/before-state.json`）：用户库迁移 V18（2 账号、5 自选、1 `position_book`、2 持仓，V19 四表尚不存在）；通知库 V11、行情库 V33；旧镜像：用户 `batch-d-20261216`、网关 `batch-d-20261216`、前端 `batch-d-20261216`；行情 `batch-c-20261216`（`sha256:c0d0feab…`）、通知 `batch-c-20261216`（`sha256:e88b84c5…`）、预测 `batch-a-20261216`（`sha256:8f636f5b…`）、调度 `sdd001`（`sha256:3cb64f4e…`）。
- **备份**：`runtime/batch-e/backup/before_stock_user.sql`（67,593 字节，SHA-256 `5efa4c08d538c9857d4d3fa8fe559fd3fc5aee4954bbdf1abf7d7dc67f4f6876`，`backup.log` `BACKUP_OK 8.1 s`）；旧镜像、容器 ID 与配置身份记录在 `before-state.json`。
- **构建与部署**：`build.py` 以旧镜像为基构建 `batch-e-20261216`：用户 `sha256:655dd4351f013047dc276670f84873d8cbb9349a76def9fce6a5318eeae421ec`、网关 `sha256:5b527e0b116c451fe3c3e5e8fa10ea12dd613b7d6baf40a570c9b2e865629821`、前端 `sha256:62e591c6c6484c5850b4a9f9c9045ce80936f6c3e9a2e7ff2b40090a7f8b8367`（`runtime/batch-e/build.log`）。`deploy.py` 配置检查三服务 `image_ok=True diffs={} unexpected={}`、`CONFIG CHECK OK`，按用户→网关→前端 `up -d --no-deps --no-build --pull never` 后健康就绪（用户/网关 `/actuator/health` UP、前端 `/login` 200 HTML，`deploy.log` `DEPLOY OK`）。
- **运行核对**（`runtime/batch-e/verify_runtime.py`，`verify_runtime.log` 与 `after-state.json`）：用户库 V19 已应用、通知仍 V11、行情仍 V33；2 账号/5 自选/1 position_book/2 持仓及既有各业务表行数与部署前一致，V19 四新表 0 行；用户/网关健康 200 UP；行情内部日历带服务令牌 200 `OK`；前端 `/login`、`/learn` 返回 200 HTML；网关未认证 GET `/preferences`、`/learning`、`/risk-quiz`、`/quiz` 返回 401 `AUTH_REQUIRED`，未认证 PUT/POST 写路由返回 403 `ACCESS_DENIED`（先经网关 CSRF/来源保护拒绝，与 D 批一致）；行情/通知/预测/调度容器镜像与容器 ID 与部署前相同。输出 `VERIFY OK: V19 applied, data preserved, targets updated, other services unchanged`。
- **回滚步骤（未演练）**：保留 `runtime/batch-e/<service>/previous.txt`、`override.yaml` 与 `backup/before_stock_user.sql`。建议顺序：前端→网关→用户。前端/网关可直接切回旧镜像 `batch-d-20261216`；用户服务旧镜像会因 V19 未来迁移校验拒绝启动，须先用 `before_stock_user.sql` 恢复用户库（会丢失部署后写入；清理后新表为空，回滚成本低）再回滚。不要执行 `docker compose down -v`，不要删除数据卷或手工删除 V19 表/迁移记录。完整回滚演练尚未执行。

## 五、真实浏览器验收

脚本 `runtime/batch-e/acceptance/ui_acceptance.cjs`（Playwright + Edge headless，日志 `runtime/batch-e/acceptance/ui-acceptance.log`，报告 `ui-report.json`）；临时账号由 `runtime/batch-e/acceptance/accounts.py create` 创建（账号1预置手工持仓 `position_book` + `SH600030` 100 股 @10 及旧版本 `quiz-v0` 知识测验历史快照 1 条），密码仅经环境变量传入、不落盘，验收后已清理。**12 项检查全部通过**，耗时约 134.5 秒：

- **首次偏好引导与保存**：账号1登录后首页 `home-mode-hint` 与引导可见，键盘选择 PRO 并保存；引导消失、首页按 PRO 顺序（搜索选股领先）并显示提示；刷新后不再弹引导、PRO 保留；截图 `desktop-home-pro.png`。
- **个人中心修改偏好与行情默认口径**：个人中心 `account-summary` 含“普通用户/未授予/邮箱”，`/portfolio` 持仓行 `SH600030 100 股 10.000000`；在偏好设置改为 `HOLDINGS` + `PRO` 保存成功，首页切换为持仓优先顺序（`desktop-home-holdings.png`），刷新保留；行情页默认 `indicator-style-pro` 为 `aria-pressed=true` 且 MA 解读含“简单移动平均”。
- **四模式与恢复默认、权限/历史不变**：再改为 RESEARCH 首页呈研究优先顺序；恢复默认后偏好设置显示“新手优先学习 · 通俗”，首页回到 BEGINNER 顺序（`desktop-home-beginner.png`），刷新保留；个人中心摘要与持仓文本前后一致，未改变权限与历史。
- **学习中心目录、搜索、分类与键盘**：`/learn` 显示 `14 / 14 条`，推荐依据含“尚未完成风险自测”与“新手优先学习”，推荐含 `indicator-ma`；搜索 `MACD 滞后性` 只余 `article-card-indicator-macd`（`1 / 14 条`）；无匹配搜索显示 `learning-empty`；分类 SIMULATION 仅显示 `simulation-ledger/simulation-order/simulation-cost`；键盘 Tab/Shift+Tab 可在搜索与分类间移动。
- **收藏持久、只看收藏与条目详情**：点击 `favorite-indicator-ma` 后 `aria-pressed=true` 且无错误提示；刷新后仍为收藏；勾选只看收藏只剩 `article-card-indicator-ma`；打开 `indicator-macd` 详情含标题、“构成”、“12、26、9”、“滞后性”。
- **风险自测**：面板显示 `问卷版本：risk-quiz-v1`、`原始分上限 21 分`、三档评分说明与免责声明“不构成风险测评”，历史“暂无历史自测记录”；未作答提交提示“还有 7 题未作答”；7 题选项提交后 `risk-score` 为 `67 分`、`risk-level` 为 `稳健型`、`risk-result` 含建议与“不代替正式风险评估”，历史 1 行；学习推荐依据更新为“最近风险自测：稳健型”并出现 `recommended-simulation-order`；刷新后结果、历史与推荐保持（`desktop-learn-risk.png`）。
- **知识测验与旧版本历史**：`quiz-version` 含 `quiz-v1`；历史 1 行含 `quiz-v0` 与 `100%`；未作答提交提示“还有 8 题未作答”；按 8 题作答提交后 `quiz-score` `87.5%`、结果含“答对 7 / 8”“本次成绩与解析 · quiz-v1”；`quiz-review-k1` 标注 `wrong-answer` 并显示正确答案与解析；点击 k1 的 `quiz-article-link` 跳转 `/learn?article=indicator-ma` 并打开 `MA 移动平均线` 详情；回 `/learn` 历史 2 行，点 `quiz-v0` 旧行复查显示 `历史成绩复查 · quiz-v0` 与旧版本解析（`desktop-learn-quiz.png`）。
- **行情页通俗/专业切换与返回原位置**：`indicator-date` 含“数据日期：2026-”，`indicator-values` 含 MA5/RSI14，默认 `indicator-style-plain` 按下，说明含“不调用模型、不计费”，MA 通俗文案含“平均分”；记录 `page.on('request')` 后点击“专业”，日期与数值文本完全一致、MA 专业文案含“简单移动平均”且不含“平均分”、无新增网络请求（`desktop-market-pro.png`）；刷新后默认回到通俗且日期/数值一致；点击 `indicator-guide-ma` 的条目链接跳 `/learn?article=indicator-ma&from=...` 打开详情，点“返回原位置”回到 `/market/SH600030#indicator-guide` 且区块在视口内。
- **深色模式**：`ReadingTools` 的“深色模式”复选框控制 `html.dark`（非系统 `prefers-color-scheme`），勾选后背景由 `rgb(244, 247, 251)` 变为 `rgb(16, 23, 32)`，首页/学习中心/行情页（切专业）截图 `dark-home.png`/`dark-learn.png`/`dark-market.png` 正常；取消勾选恢复。
- **375px 模拟视口**：首页、学习目录、风险自测、知识测验、行情解读、个人偏好分段检查 `scrollWidth - innerWidth <= 1` 无横向溢出，`home-mode-hint` 存在；截图 `mobile-375-home.png`/`mobile-375-learn.png`/`mobile-375-market.png`/`mobile-375-profile.png`。非真实手机。
- **第二账号隔离**：先将账号1设为 `RESEARCH/PLAIN`；账号2新上下文登录，首次引导用键盘 Enter 点“先跳过”后消失、刷新不弹；首页默认 BEGINNER、个人中心显示“新手优先学习 · 通俗”、摘要“普通用户”；学习中心 `favorite-indicator-ma` 未收藏、风险历史“暂无历史自测记录”、知识历史“暂无历史成绩”、推荐依据含“尚未完成风险自测”（`account2-isolation.png`）。
- **跨上下文持久化**：新浏览器上下文重新登录账号1确认 RESEARCH 顺序、收藏 `indicator-ma` 仍为按下、风险历史 1 行且 67 分、知识历史 2 行（`fresh-user1-persisted.png`）。
- **验收中修正**：首次深色检查误用系统媒体查询模拟，页面背景未变化；查明深色由“深色模式”复选框控制后改为操作复选框断言 `html.dark` 与背景变化，重跑 12 项全部通过。
- **截图（15 张，脱敏，位于 `runtime/batch-e/acceptance/screenshots/`）**：`desktop-home-pro.png`、`desktop-home-holdings.png`、`desktop-home-beginner.png`、`desktop-learn-risk.png`、`desktop-learn-quiz.png`、`desktop-market-pro.png`、`dark-home.png`、`dark-learn.png`、`dark-market.png`、`mobile-375-home.png`、`mobile-375-learn.png`、`mobile-375-market.png`、`mobile-375-profile.png`、`account2-isolation.png`、`fresh-user1-persisted.png`。
- **未覆盖/边界**：真实手机、完整回滚演练、论文正文/答辩材料同步（本轮未改论文）；风险自测与知识题库为固定只读版本，不构成正式风险评估或投资建议；`quiz-v0` 旧历史通过预置快照验证版本保留，未在页面内构造新版本题库发布流程（内容版本固定在代码中）。

## 六、清理与边界

- 临时验收账号及关联数据已执行 `accounts.py cleanup`：`accounts=2 tempLeftovers=0 learningRows=0`（`acceptance/cleanup.log`）；清理隔离 MySQL 容器 `aistock-sdd002-auth-test-mysql` 与 `runtime/auth-test-db-secret.txt`，`docker ps` 确认用户/网关/前端运行 `batch-e-20261216`，其余服务保持原镜像。未执行 `git commit`。
- 所有偏好/自测/收藏/测验记录仅影响本人用户库；除 06 复用行情页已有数据外不新增模型调用或计费；学习内容不承诺收益、不把指标写成买卖信号。

## 七、证据索引

- 规格：`docs/superpowers/specs/2026-12-16-batch-e.md`；计划：`docs/股票系统40项功能盘点与迭代计划.md`。
- 测试：`runtime/batch-e-frontend-affected.log`、`batch-e-frontend-targeted.log`、`batch-e-frontend-targeted-2.log`、`batch-e-frontend-full-test.log`、`batch-e-frontend-typecheck.log`、`batch-e-frontend-build.log`、`batch-e-backend-full-test.log`、`batch-e-backend-mysql-full-test.log`、`batch-e-backend-package.log`。
- 部署与核对：`runtime/batch-e/{backup.py,build.py,deploy.py,verify_runtime.py}`、`backup.log`、`build.log`、`deploy-check.log`、`deploy.log`、`verify_runtime.log`、`backup/before-state.json`、`backup/before_stock_user.sql`、`after-state.json`、各服务 `previous.txt`/`override.yaml`/`Dockerfile`。
- 浏览器验收：`runtime/batch-e/acceptance/{ui_acceptance.cjs,accounts.py,run_acceptance.py,ui-report.json,ui-acceptance.log,cleanup.log}` 与 `screenshots/`。
