# 第七阶段：沪深A股五日模型前向留档与独立验收（实验目录）

本目录只承载第七阶段实验代码，不修改产品代码、线上模型、数据库或前五轮/R6 冻结产物。运行产物位于：
`runtime/general-five-day-forward-v1`，正式预测唯一写入预留路径为
`runtime/general-five-day-round6-20261218/forward_archive/forecast_ledger.jsonl`（截至 2026-12-19 尚不存在）。

最终验证与运行说明见 `runtime/general-five-day-forward-v1/reports/第七阶段实施与验收报告.md`，
机器可读汇总见 `runtime/general-five-day-forward-v1/audit/stage7_final_summary.json`。

## 模块

- `fwlib.py`：固定路径、原子写、Asia/Shanghai 时钟（`FW_NOW` 仅用于演练/测试）、交易日偏移、哈希工具。
- `features.py`：日线 canonical CSV 解析、严格截断未来数据、120 连续有效窗口特征。
- `modeling.py`：只读加载 P1 冻结模型并校验 manifest/lock 哈希。
- `run_p0.py` / `freeze_models.py`：P0 协议核查、P1 三候选冻结脚本（已执行）。
- `bs_worker.py` / `build_universe.py`：Baostock batch 采集 worker 与 P2 80 只全新股票分层抽样。
- `store.py`：实验数据目录、不可变快照、行业/指数版本、账本路径。
- `collector.py`：P3 bootstrap、每日行情/日历/指数/行业增量采集、质量检查与重放快照。
- `run_bootstrap.py` / `p3_collect_dryrun.py`：P3 bootstrap 一次性入口、隔离目录每日采集 dry-run。
- `ledger.py` / `pipeline.py`：单写入者账本、盘后 staging、次日 09:00 前 commit、五日标签分库、进度汇总。
- `daily_run.py`：容器内单实例调度循环。
- `monitor.py`：运营监控，Basic Auth，仅展示进度/健康计数，不展示模型得分。
- `drill.py`：P5 独立目录可控时钟回放（2026-09-21..2026-11-20）与 12 项故障注入测试。
- `backup.py` / `backup_service.py`：每日只读备份（哈希/计数/账本副本）与全量 zip 备份。
- `entrypoint.py` / `Dockerfile` / `docker-compose.yml`：容器入口校验、镜像与独立 Compose 项目。
- `docker_verify.py` / `make_final_report.py`：Docker 隔离/重启/鉴权/备份恢复验证、最终报告生成。

## 冻结约束

- 首个正式原点严格晚于 2026-12-17，首个允许原点为 2026-12-21；2026-12-18 及以前只作为 bootstrap，不补写预测。
- 盘后 16:30 后采集并 staging，下一交易日 09:00 前 commit（严格早于 09:00），09:00 及以后记 MISSED，禁止倒签。
- 五日标签按官方交易日历不晚填；停牌/缺失记无效，不顺延；排序锚点每 5 个交易日按日历固定。
- 标签与预测分库；行情修订追加修订记录，不覆盖原预测；标签成熟语义相同跳过、不同才追加修订。
- 演练与生产目录、账本严格隔离；Docker 中模型、协议及 R1–R6 只读输入只读挂载。
- 正式验收至少 250 个不同交易日起点（约一个交易年）；周频 Transformer 至少 600 窗口并单独报告锚点数；当前没有长期验收 PASS 结论。

## 常用命令（Python 使用 `E:\aiStock\.venv-model\Scripts\python.exe`）

```powershell
python build_universe.py          # P2（已执行）
python run_bootstrap.py           # P3 bootstrap（已执行）
python p3_collect_dryrun.py       # P3 隔离目录真实采集 dry-run（已执行）
python drill.py                   # P5 完整回放 + 故障演练（已执行）
python drill.py --fault-tests-only # 复用已完成回放，仅重跑故障演练
python daily_run.py --once        # P4 单次调度（生产目录；非交易日只记状态）
python monitor.py --render-only   # 生成本地只读 HTML 报告
python backup.py --full           # 全量 zip 备份
python backup.py --verify '<zip>' # 校验全量备份
python docker_verify.py           # Docker 隔离/重启/鉴权/备份恢复验证（需临时环境变量密码）
python make_final_report.py       # 由审计产物重新生成最终报告与汇总 JSON
```

## Docker 隔离运行

`docker-compose.yml` 定义独立项目 `stock-forward-v1`，含 `forward-worker`（单实例调度）、
`forward-monitor`（仅绑定 `127.0.0.1:8787`）与 `forward-backup`（17:00 后每日只读备份、周日 17:00 全量 zip）。
镜像固定为本地摘要 `aistock/forward-v1@sha256:e1e9941d0eb7b213739d48be150a3ef8a615b641c44b6eb1e98b621685ea39c1`
（`pull_policy: never`，本地镜像，未推送远端）。模型、协议、实验代码只读挂载，仅实验运行目录与 R6
`forward_archive` 账本目录可写；未挂载产品代码、数据库、业务网关、模型发布接口或 Docker socket。

截至 2026-12-19 验证结束时，`forward-worker` 与 `forward-backup` 常驻运行；`forward-monitor` 在通过
管理员 200、无凭证 401、错误普通用户 403、无模型得分检查后手动停止，避免在文件或镜像中保存管理员密码。
需要开放监控时，自行设置临时环境变量后重建 monitor 容器：

```powershell
$env:FW_MONITOR_ADMIN_USER = 'admin'
$env:FW_MONITOR_ADMIN_PASSWORD = '<自选本地管理员密码，不要写入文件>'
docker compose up -d --no-deps --force-recreate forward-monitor
docker compose ps
curl.exe -i http://127.0.0.1:8787/healthz   # 200 公开
curl.exe -i http://127.0.0.1:8787/           # 401 无凭证
docker compose stop forward-monitor           # 停止监控，保留容器与数据
docker compose stop                           # 只停实验服务，不删除任何卷、产物或账本
```

若修改了实验代码并需要重建镜像：先 `docker build -t aistock/forward-v1:20261219 .`，
再通过 `docker image inspect aistock/forward-v1:20261219 --format '{{.Id}}'` 获取新摘要，
同步更新 `docker-compose.yml` 中 `x-forward-image` 的 `@sha256:...`，最后重新执行 `docker_verify.py` 并更新镜像锁。

镜像摘要锁、隔离实测与演练结果见：

- `runtime/general-five-day-forward-v1/audit/docker_image_lock.json`
- `runtime/general-five-day-forward-v1/audit/docker_isolation_report.json`
- `runtime/general-five-day-forward-v1/drill/drill_report.json`
- `runtime/general-five-day-forward-v1/audit/stage7_final_summary.json`
- `runtime/general-five-day-forward-v1/reports/第七阶段实施与验收报告.md`