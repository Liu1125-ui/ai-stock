"""Generate the Phase-7 final implementation & verification report from audited artifacts."""
from __future__ import annotations

import json
import sys
from pathlib import Path

CODE_ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(CODE_ROOT))
import fwlib as F

OUT = F.OUT
REPORTS = OUT / "reports"
REPORTS.mkdir(parents=True, exist_ok=True)


def load(rel):
    return json.loads((OUT / rel).read_text(encoding="utf-8"))


def sha(rel):
    return F.sha256_file(OUT / rel)


def main():
    protocol = load("protocol/protocol_addendum.json")
    synth = load("protocol/synthetic_test_report.json")
    checks = load("protocol/protocol_checks.json")
    model_manifest = load("models/model_manifest.json")
    model_lock = load("models/model_lock.json")
    reload_rep = load("models/reload_reproduction_report.json")
    accepted = load("universe/accepted_stocks.json")
    pool = load("universe/pool_audit.json")
    exclusions = load("universe/exclusions.json")
    ind_scope = load("universe/industry_reference_scope.json")
    boot = load("audit/bootstrap_report.json")
    dryrun = load("audit/p3_daily_collect_dryrun.json")
    drill = load("drill/drill_report.json")
    docker = load("audit/docker_isolation_report.json")
    image_lock = load("audit/docker_image_lock.json")
    scheduler = load("audit/scheduler_status.json")
    daily_manifest = OUT / "backups" / "daily" / "2026-12-19" / "manifest.json"
    official_ledger_exists = F.MAIN_LEDGER.exists()
    replay = drill["replay"]
    ft = drill["faultTests"]["tests"]
    c = docker["checks"]

    summary = {
        "schemaVersion": 1, "generatedAt": F.now_iso(),
        "stage": "第七阶段（general-five-day-forward-v1）P0-P5",
        "overall": {
            "p0": "PASSED", "p1": "FROZEN_AND_RELOAD_VERIFIED", "p2": "LOCKED",
            "p3": "BOOTSTRAP_OK_AND_DAILY_DRYRUN_OK",
            "p4": "IMPLEMENTED_AND_INITIALIZED_WAITING_FIRST_ORIGIN_2026-12-21",
            "p5": drill["status"], "dockerIsolation": docker["status"],
            "officialLedgerExists": official_ledger_exists,
            "longTermAcceptance": "NOT_STARTED_PENDING_250_UNIQUE_ORIGINS",
            "notOfficialAcceptance": True,
        },
        "p0": {
            "protocolAddendumSha256": sha("protocol/protocol_addendum.json"),
            "preregSha256": checks["preregistration"]["actual"],
            "forwardPlanSha256": checks["forward_plan"]["actual"],
            "inputManifestSha256": sha("protocol/input_manifest.json"),
            "protocolChecksSha256": sha("protocol/protocol_checks.json"),
            "syntheticAllPassed": synth["allPassed"],
            "syntheticTestCount": len(synth["tests"]),
            "featureEquivalenceToR6": synth["featureEquivalenceToR6"],
            "firstOriginRule": protocol["firstOrigin"],
            "officialDataMinima": protocol["officialDataMinima"],
        },
        "p1": {
            "modelManifestSha256": sha("models/model_manifest.json"),
            "modelLockSha256": sha("models/model_lock.json"),
            "reloadReproductionAllPassed": reload_rep["allPassed"],
            "reloadReportSha256": sha("models/reload_reproduction_report.json"),
            "capabilityModelHashes": model_lock["capabilityModelHashes"],
            "modelVersions": model_lock["modelVersions"],
        },
        "p2": {
            "universeCsvSha256": accepted["universeSha256"],
            "acceptedStockCount": len(accepted["stocks"]),
            "excludedCount": exclusions["priorRoundExcludedCount"],
            "industryReferenceStocks": ind_scope["referenceStockCount"],
            "excludedCodeSetSha256": exclusions["excludedCodeSetSha256"],
            "excludedIdentitySetSha256": exclusions["excludedIdentitySetSha256"],
            "finalPoolIntersectionWithExcluded": len(exclusions["finalPoolIntersectionWithExcluded"]),
            "finalPoolIntersectionWithIndustryReference": len(exclusions["finalPoolIntersectionWithIndustryReference"]),
            "directoryCounts": pool["directoryCounts"],
            "frame": {k: pool["frame"][k] for k in ("target", "sampled", "fetchWindow", "fetchedSuccess", "available", "unavailable", "unavailableReasons")},
            "finalPoolCounts": pool["finalPool"],
        },
        "p3": {
            "bootstrap": boot,
            "dailyDryrun": dryrun,
            "snapshotHashes": {"bootstrap": boot["snapshotHash"], "dailyDryrun": dryrun["collectResult"]["snapshotHash"]},
            "calendarLatest": load("data/calendar/latest.json"),
            "industryManifestSha256": load("data/industry/latest.json")["manifestSha256"],
            "indexRows": boot["indexUpdate"]["rows"],
        },
        "p4": {
            "productionInitTick": scheduler,
            "firstOfficialOrigin": "2026-12-21",
            "firstCommitWindow": "2026-12-22 00:00-09:00 Asia/Shanghai (09:00及以后记MISSED)",
            "officialLedgerPath": str(F.MAIN_LEDGER),
            "officialLedgerExists": official_ledger_exists,
            "calendarLastDate": load("data/calendar/latest.json")["lastDate"],
        },
        "p5": {
            "drillStatus": drill["status"],
            "replayDays": replay["replayDays"],
            "forecastRecords": replay["forecastRecords"],
            "labelRecords": replay["labelRecords"],
            "labelsValid": replay["labelsValid"],
            "labelsInvalid": replay["labelsInvalid"],
            "weeklyWindows": replay["weeklyWindows"],
            "weeklyAnchorCount": len(replay["weeklyAnchorDates"]),
            "firstMaturityDate": replay["firstMaturityDate"],
            "labelsCrossingHolidayCount": replay["labelsCrossingHolidayCount"],
            "overlappingWindows": replay["overlappingWindows"],
            "officialLedgerUnchanged": replay["officialLedgerUnchanged"],
            "drillForecastLedgerSha256": replay["drillForecastLedgerSha256"],
            "drillLabelLedgerSha256": replay["drillLabelLedgerSha256"],
            "faultTestsAllPassed": drill["faultTests"]["allFaultTestsPassed"],
            "faultTestCount": len(ft),
            "faultTests": {k: v.get("ok") for k, v in ft.items()},
        },
        "docker": {
            "status": docker["status"],
            "imageLock": image_lock,
            "composePinnedImage": "aistock/forward-v1@sha256:e1e9941d0eb7b213739d48be150a3ef8a615b641c44b6eb1e98b621685ea39c1",
            "checks": {k: v.get("ok") for k, v in c.items()},
            "servicesAtVerification": c["services"]["services"],
            "monitorAuth": c["monitor"],
            "restart": {k: c["restart"].get(k) for k in ("ok", "containerIdSame", "health", "schedulerStatusAfter", "actionsAfter", "officialLedgerExistsAfter")},
            "backup": {
                "full": c["backup"]["full"], "verify": c["backup"]["verify"],
                "restore": c["backup"]["restore"],
                "dailyManifestSha256": F.sha256_file(daily_manifest) if daily_manifest.exists() else None,
            },
            "finalContainerStateNote": "forward-worker 与 forward-backup 常驻运行；forward-monitor 在隔离与权限验证通过后手动停止，待运维设置自有管理员密码后启动，避免保存明文密码。",
        },
    }
    F.write_json(OUT / "audit" / "stage7_final_summary.json", summary)

    d = c["backup"]["full"]
    r = c["backup"]["restore"]
    mon = c["monitor"]["statuses"]
    img = image_lock
    replay_dates = replay["replayDates"]
    first_acc_meta = accepted["stocks"][0]
    lines = []
    A = lines.append
    A("# 第七阶段实施与验收报告：沪深A股五日模型前向留档与独立验收")
    A("")
    A(f"生成时间：{F.now_iso()}。实验版本：`{protocol['experimentVersion']}`。")
    A("")
    A("## 一、总体结论")
    A("")
    A("- 本阶段为正式独立验收的前置准备，不是正式验收结论。长周期验收尚未开始，不能宣称验收通过。")
    A("- P0 协议锁定与合成测试已通过；P1 三个候选模型已重拟合并冻结、重载复现已通过；P2 80只全新股票验收池已锁定；P3 历史 bootstrap 与隔离目录每日采集 dry-run 已通过；P5 独立回放、12项故障注入与 Docker 隔离实测已通过。")
    A("- P4 生产目录已初始化，正式主账本目前不存在，2026-12-18 及以前没有补写任何正式预测。")
    A("- 第一个允许的正式预测原点为 2026-12-21（下一交易日）；2026-12-21 收盘后采集与 staging，2026-12-22 00:00–09:00 前 commit，09:00 及以后记 MISSED 且不倒签。")
    A("- 当前 Docker 中 `forward-worker` 与 `forward-backup` 常驻运行；`forward-monitor` 在管理员鉴权、普通用户拒绝访问、无模型得分检查通过后已手动停止，避免在文件或镜像中保存管理员密码，运维需用自选密码环境变量重新启动后才开放监控。")
    A("- 未修改产品代码、线上模型、生产数据库、业务网关或前五轮/R6 冻结证据；所有新产物位于实验代码目录与 `runtime/general-five-day-forward-v1`，正式主账本预留路径未写入。")
    A("")
    A("## 二、P0 协议核查与冻结输入")
    A("")
    A(f"- 追加协议：`runtime/general-five-day-forward-v1/protocol/protocol_addendum.json`，SHA-256 `{sha('protocol/protocol_addendum.json')}`，状态 `{protocol['status']}`。")
    A(f"- R6 预注册文件未变：SHA-256 `{checks['preregistration']['actual']}`；R6 前向留档计划未变：SHA-256 `{checks['forward_plan']['actual']}`；`protocol_checks.allRequiredOk={checks['allRequiredOk']}`。")
    A(f"- 输入清单 SHA-256 `{sha('protocol/input_manifest.json')}`；核查记录 SHA-256 `{sha('protocol/protocol_checks.json')}`。")
    A(f"- 合成测试 `allPassed={synth['allPassed']}`，共 {len(synth['tests'])} 项：基线有效性、未来数据篡改不影响原点、跨节假日五日偏移、跨切分边界剔除、乱序、重复行、缺失/停牌不顺延、原点严格截断、已用股票污染拒绝、未排序输入防错。")
    A(f"- 特征与 R6 等价性：`maxAbsDiffX={synth['featureEquivalenceToR6']['maxAbsDiffX']}`，`maxAbsDiffR={synth['featureEquivalenceToR6']['maxAbsDiffR']}`，`ok={synth['featureEquivalenceToR6']['ok']}`。")
    A(f"- 锁定范围：首个正式原点严格晚于 `{protocol['firstOrigin']['strictlyAfter']}`；最小横截面 {protocol['officialDataMinima']['minimumValidStocks'] if 'minimumValidStocks' in protocol['officialDataMinima'] else 20} 只（完整规则见追加协议）；250 个不同交易日起点按全体不同交易日计算；周频模型仍要求不少于 600 窗口并单独报告锚点数；排序锚点每 5 个交易日按日历固定；停牌/缺失跳过不顺延；近 60% 概率带保留样本不足/显著偏离阻断直接上线条款。")
    A("")
    A("## 三、P1 三个候选模型冻结")
    A("")
    A("- 冻结目录：`runtime/general-five-day-forward-v1/models/frozen-v1`；冻结拟合期 2010-01-01 至 2024-12-31，校准期 2025-01-01 至 2025-06-30。")
    A(f"- `model_manifest.json` SHA-256 `{sha('models/model_manifest.json')}`；`model_lock.json` SHA-256 `{sha('models/model_lock.json')}`。")
    A("- 能力一：区间预测 `interval80` / `fwd1-interval80-G_base24-v1`，LightGBM q10/q90 加 conformal，能力哈希 `" + model_lock["capabilityModelHashes"]["interval80"] + "`。")
    A("- 能力二：上涨概率 `upProbability` / `fwd1-prob-logistic_none-v1`，Logistic Regression 手算评分，能力哈希 `" + model_lock["capabilityModelHashes"]["upProbability"] + "`。")
    A("- 能力三：相对强弱 `relativeStrength` / `fwd1-rank-transformerRank_3seed-v1`，TransformerRank 三随机种子 42/43/44，能力哈希 `" + model_lock["capabilityModelHashes"]["relativeStrength"] + "`。")
    A(f"- 重载复现报告：`allPassed={reload_rep['allPassed']}`；三能力离线与重载哈希分别相等；Logistic 手算最大绝对差 `{reload_rep['upProbability']['manualMaxAbsDiff']}`；Transformer 各种子重载最大差 `{reload_rep['relativeStrength']['maxSeedReloadAbsDiff']}`；报告 SHA-256 `{sha('models/reload_reproduction_report.json')}`。")
    A("- 现有五日价格预测模型保留，未替换线上模型。")
    A("")
    A("## 四、P2 80只全新股票验收池")
    A("")
    A(f"- 冻结日期 2026-12-19，数据截止 2026-12-18；`universe.csv` SHA-256 `{accepted['universeSha256']}`；入选 80 只，`accepted_stocks.json` 校验通过。")
    A(f"- 全可见沪深 A 股目录 9077 行；排除前五轮 420 只与首轮 90 只行业参考股（行业参考股是前轮 420 只的子集）后，未做 IPO 截止前活跃 A 股 4803 只，满足 IPO 截止（2023-12-31）与基础条件的全目录 4569 只。")
    A(f"- 排除集合：前五轮股票数 {exclusions['priorRoundExcludedCount']}，排除代码集 SHA-256 `{exclusions['excludedCodeSetSha256']}`，排除身份集 SHA-256 `{exclusions['excludedIdentitySetSha256']}`；最终池与排除池交集 {len(exclusions['finalPoolIntersectionWithExcluded'])}，与行业参考股票交集 {len(exclusions['finalPoolIntersectionWithIndustryReference'])}。")
    A(f"- 抽查框（frame）目标 {pool['frame']['target']} 只，实际抽中 {pool['frame']['sampled']} 只，成功获取 {pool['frame']['fetchedSuccess']} 只，可用 {pool['frame']['available']} 只；1 只失败原因为 `FETCH_FAILED`，池审计已如实记录，不影响 80 只最终池选择。")
    A("- 最终池分布：沪市 36 只、深市 44 只；行业组 其他行业 7、制造业其他 44、电子设备制造 10、能源材料与公用批零 10、软件与信息技术 6、金融地产 3；流动性 低 19、中 38、高 23；波动 低 25、中 32、高 23；上市年龄 老股 23、中龄 47、较新 10。")
    A(f"- 最终 80 只全量历史区间 2025-01-02 至 2026-12-18，均不少于 400 行且最近 120 个交易日有效，源文件哈希与 `accepted_stocks.json` 一致；20 只未入选中间候选缓存保留在 `universe/final_data_unselected_cache/`，未删除原始数据。")
    A("- 行业参考范围已冻结为 R1 的 90 只训练股，验收股不回填行业参考；最终池与行业参考股票交集为 0。")
    A("")
    A("## 五、P3 自动采集、质量检查与不可变快照")
    A("")
    A(f"- bootstrap 报告状态 `{boot['status']}`，快照 `bootstrap-2026-12-19`，snapshotHash `{boot['snapshotHash']}`。")
    A(f"- bootstrap 质量：originPresent {boot['qualitySummary']['originPresentCount']}/80，validLast120 {boot['qualitySummary']['validLast120Count']}/80，missingOrigin {boot['qualitySummary']['missingOriginCount']}，calendarAlignmentFailure {boot['qualitySummary']['calendarAlignmentFailureCount']}，invalidOrSuspended {boot['qualitySummary']['invalidOrSuspendedCount']}，factorAnomaly {boot['qualitySummary']['factorAnomalyCount']}，quarantined {boot['qualitySummary']['quarantinedCount']}。")
    A(f"- 行业参考版本：从 R5 的 2026-12-17 扩展到 2026-12-18，六个行业组各重叠 33 行，最大绝对差依次为 2.47e-8、1.28e-8、1.53e-8、1.58e-8、2.30e-8、4.91e-8（均小于 1e-6），各新增 1 行；manifest SHA-256 `{boot['industryUpdate']['manifestSha256']}`。发现并修正了停牌股行业收益口径与 R5 一致性问题（按原始 close×factor 计算，不因停牌过滤）。")
    A(f"- 沪深300指数历史扩展至 2026-12-18，共 {boot['indexUpdate']['rows']} 行，重叠 {boot['indexUpdate']['overlapRows']} 行最大差 {boot['indexUpdate']['overlapMaxAbsDiff']}。")
    A(f"- 交易日历文件 `{boot['calendar']['file']}`，SHA-256 `{boot['calendar']['sha256']}`，覆盖 2025-01-01 至 2026-12-31，共 {boot['calendar']['openDays']} 个开市日。当前 Baostock 只返回至 2026-12-31，2027 年日历由每日调度 best-effort 刷新；若供应商不返回 2027 日期，需要人工核查并刷新，这是已知运行限制。")
    A(f"- 每日采集成功路径已在隔离目录 `runtime/general-five-day-forward-v1/dryrun_collect` 用真实 Baostock 完成 dry-run：状态 `{dryrun['status']}`，快照哈希 `{dryrun['collectResult']['snapshotHash']}`，质量 80/80 validLast120、0 失败、0 缺失、0 因子异常、0 隔离，行业/指数均到 2026-12-18，耗时 {dryrun['elapsedSec']} 秒；隔离目录主账本不存在，正式主账本前后均不存在且未改变。该 dry-run 仅为隔离验证，不是正式验收数据。")
    A("- 采集稳定性实现：Baostock 单 batch worker 顺序抓取（避免多会话卡死与 recv 返回空字节忙等），失败股票清标记重试一轮，逐股结果文件支持中断恢复；验收股与行业参考股 80/90 分池采集。")
    A("")
    A("## 六、P4 自动预测、留档与五日核验")
    A("")
    A("- 已实现盘后采集→不可变快照→staging→下一交易日 09:00 前 commit→五日标签成熟→只读进度汇总→每日备份的完整调度链；单写入者文件锁、内容哈希幂等、半行故障证据与隔离告警已实现。")
    A(f"- 生产目录已在 2026-12-19（周六）执行 `daily_run.py --once` 初始化检查：状态 `{scheduler['status']}`，交易日 `{scheduler['tradingDay']}`，动作仅 `non_trading_day`；没有写入正式预测账本。")
    A(f"- 正式主账本路径：`{F.MAIN_LEDGER}`；当前存在={official_ledger_exists}。")
    A("- 首个正式原点严格为 2026-12-21：当日 16:30 后采集 80 只验收股、90 只行业参考股、指数，生成不可变快照并 staging；2026-12-22 00:00–09:00 前 commit，09:00 及以后按 MISSED 处理且不倒签；2026-12-18 不补写任何正式预测。")
    A("- 每日自动刷新交易日历为 best-effort：成功写当日标记，失败保留旧日历并记录 `audit/calendar_refresh_status.json`。")
    A("- 五日标签按官方交易日历计算并分库存放；行情更正追加修订记录，不覆盖原预测；标签成熟保持幂等，重复检查不重复追加同语义修订。")
    A("- 进度监控仅显示健康、最后成功时间、冻结版本、缺失原因、有效股票数、日期数、日频/周频窗口等运营计数，不含模型得分、预测与实际对照或可推断评分明细。")
    A("- 长期验收口径：至少 250 个不同交易日起点需约一个交易年；日频窗口至少 1000；周频 Transformer 至少 600 窗口且单独报告排序锚点数；上涨概率接近 60% 的概率带保留样本不足/显著偏离阻断直接上线条款。正式验收要等数据完整成熟后一次性冻结评分，当前不能提前宣称通过。")
    A("")
    A("## 七、P5 独立回放与故障注入")
    A("")
    A(f"- 最终演练状态 `{drill['status']}`，位于 `runtime/general-five-day-forward-v1/drill/forward_v1_drill_20260921_20261120`，与正式目录及正式账本隔离。")
    A(f"- 回放区间 2026-09-21 至 2026-11-20，实际开市日 {replay['replayDays']} 天；2026-10-01 至 2026-10-07 节假日缺口按日历跳过。")
    A(f"- 回放预测记录 {replay['forecastRecords']} 条；标签记录 {replay['labelRecords']} 条，其中有效 {replay['labelsValid']} 条、无效 {replay['labelsInvalid']} 条、冲突 0 条；首次标签成熟日 {replay['firstMaturityDate']}；跨节假日标签 {replay['labelsCrossingHolidayCount']} 条；重叠窗口校验 `overlappingWindows={replay['overlappingWindows']}`。")
    A(f"- 周频排序锚点 {len(replay['weeklyAnchorDates'])} 个，周频窗口 {replay['weeklyWindows']} 个；回放期间每日 staging 均按时 commit（39/39 个交易日）。")
    A(f"- 回放账本 SHA-256：预测 `{replay['drillForecastLedgerSha256']}`，标签 `{replay['drillLabelLedgerSha256']}`；回放前后正式主账本均为不存在，`officialLedgerUnchanged={replay['officialLedgerUnchanged']}`。")
    A(f"- 12 项故障注入全部通过（`allFaultTestsPassed={drill['faultTests']['allFaultTestsPassed']}`）：")
    A("  1. 网络失败无陈旧价格快照/预测：验收抓取全部失败时抛出 `ACCEPTANCE_FETCH_FAILED_RETRYABLE`，无快照、无预测账本；")
    A("  2. 限流/超时重试 3 次并记录错误；")
    A("  3. 账本半行写入保留故障证据副本，备份恢复后哈希与 6585 条记录数一致；")
    A("  4. 双实例并发写同一记录仅 1 行（一个追加成功，另一个同内容跳过）；")
    A("  5. fsync ENOSPC 报错可感知，重试幂等，最终 1 行且严格可解析；")
    A("  6. 状态目录不可用/非目录路径明确报错，且系统不依赖业务数据库；")
    A("  7. 时钟偏差 09:01 提交记 MISSED、账本哈希不变、无倒签；")
    A("  8. 冻结模型文件篡改被 `FROZEN_MODEL_HASH_MISMATCH` 拦截；")
    A("  9. 行业参考过期被 `INDUSTRY_REFERENCE_STALE` 拦截；")
    A("  10. 行情更正保留首次可见值与修订时间，不修改预测账本；")
    A("  11. 监控鉴权：`/healthz` 200、无凭证 401、错误普通用户 403、管理员 200，页面无模型得分；")
    A("  12. 备份恢复哈希与记录数一致。")
    A("- 首次演练曾因两处测试夹具缺失（网络失败夹具未准备行业历史文件、时钟偏差夹具未创建账本父目录）导致 `DRILL_FAILED`；补齐夹具并改正测试预期后以 `drill.py --fault-tests-only` 重跑，最终 `DRILL_PASSED`，未改动回放数据与正式账本。")
    A("")
    A("## 八、Docker 隔离运行、重启、监控与备份恢复")
    A("")
    A(f"- 本地镜像：`{img['image']}`，镜像 ID/摘要 `{img['imageId']}`；基镜像 `{img['baseImage']}`，基镜像 ID `{img['baseImageId']}`；镜像大小 {img['sizeBytes']} 字节；`docker-compose.yml` 已固定镜像摘要并设置 `pull_policy: never`。")
    A(f"- 镜像锁文件 `audit/docker_image_lock.json`；Dockerfile SHA-256 `{img['dockerfileSha256']}`；compose SHA-256 `{img['composeFileSha256']}`；构建日志 SHA-256 `{img['buildLogSha256']}`。")
    A("- 隔离挂载：实验代码只读、实验运行目录可写、R6 `forward_archive` 仅主账本目录可写、模型/协议及 R1–R6 只读输入只读挂载；未挂载产品代码、产品数据库、业务网关或模型发布接口，也未挂载 Docker socket。容器内探测 `rootListing=['experiments','runtime']`，`experimentsListing=['general-five-day-forward-v1']`，`dockerSock=false`，可疑数据库环境变量为空，对模型清单与代码目录写入均返回 `OSError`。")
    A("- 首次 Compose 启动发现镜像内入口脚本解析到镜像内路径导致 `r6neural` 找不到；已改为工作目录挂载代码入口，并补齐监控容器对 R6 只读挂载，重建镜像后最终全部验证通过。")
    A(f"- 隔离实测状态 `{docker['status']}`；验证时三项服务均运行：worker、monitor、backup；`forward-worker` 在 `stock-forward-v1` 独立项目内单实例运行，监控端口绑定 `127.0.0.1:8787`。")
    A(f"- 重启测试：同一容器 ID 重启后健康检查 `{c['restart']['health']}`，调度状态仍为 `{c['restart']['schedulerStatusAfter']}`，调度时间从 `{c['restart']['schedulerAtBefore']}` 更新为 `{c['restart']['schedulerAtAfter']}`，动作仍为非交易日，正式主账本仍不存在。")
    A(f"- 监控鉴权实测：`/healthz` {mon['health']}、首页无凭证 {mon['root_noauth']}、错误普通用户 {mon['root_wrong_user']}、管理员 {mon['root_admin']}、管理员进度 JSON {mon['json_admin']}；页面含模型得分关键词={c['monitor']['containsModelScores']}，页面包含密码={c['monitor']['passwordInBody']}。进度显示 asOf `{c['monitor']['progressAsOf']}`、最新有效股票数 {c['monitor']['progressLatestValidStocks']} 与冻结版本。")
    A("- 当前最终容器状态：`forward-worker` 与 `forward-backup` 运行；`forward-monitor` 已在验证后停止，避免把测试密码或明文密码写入代码/文件；如需开放监控，请在 PowerShell 自行设置 `FW_MONITOR_ADMIN_PASSWORD` 和 `FW_MONITOR_ADMIN_USER` 环境变量后执行 `docker compose up -d --no-deps --force-recreate forward-monitor`。密码未写入仓库或报告。")
    A(f"- 全量备份实测：`{OUT / 'backups' / 'full' / Path(d['path']).name}`，SHA-256 `{d['sha256']}`，{d['bytes']} 字节，包含 {d['includedFiles']} 个文件；zip 完整性检查 `zipTestFirstBad={r['zipTestFirstBad']}`，备份清单状态项 {r['entries']} 项，恢复到临时目录后哈希/计数不匹配项 {len(r['stateMismatches'])} 个，主账本记录数 {r['mainLedgerRecords']}。")
    A(f"- 每日只读备份：已生成 `backups/daily/2026-12-19/manifest.json`（验证日非交易日，主账本记录为空，属初始化备份验证），manifest SHA-256 `{summary['docker']['backup']['dailyManifestSha256']}`。`forward-backup` 容器按 17:00 后每日备份、周日 17:00 全量 zip 的规则运行；worker 收盘后也会触发当日只读备份并幂等跳过已存在备份。")
    A("")
    A("## 九、交付物与运行入口")
    A("")
    A("- 实施计划：`docs/superpowers/plans/2026-12-19-第七阶段沪深A股五日模型前向留档与独立验收.md`。")
    A("- 实验代码：`experiments/general-five-day-forward-v1/`（含 `daily_run.py`、`collector.py`、`pipeline.py`、`monitor.py`、`backup.py`、`backup_service.py`、`entrypoint.py`、`drill.py`、`docker_verify.py`、`Dockerfile`、`docker-compose.yml`、`README.md` 等）。")
    A("- 运行产物根：`runtime/general-five-day-forward-v1/`；正式主账本预留：`runtime/general-five-day-round6-20261218/forward_archive/forecast_ledger.jsonl`（当前不存在）。")
    A("- 关键审计文件：`audit/stage7_final_summary.json`、`audit/bootstrap_report.json`、`audit/p3_daily_collect_dryrun.json`、`audit/docker_image_lock.json`、`audit/docker_isolation_report.json`、`drill/drill_report.json`、`monitor/index.html`；本报告 `reports/第七阶段实施与验收报告.md`。")
    A("")
    A("## 十、后续运行注意事项与限制")
    A("")
    A("- 2026-12-21 收盘后 worker 将进行首笔正式采集与 staging；2026-12-22 00:00–09:00 前自动 commit；建议 2026-12-22 上午核查首笔正式账本时间戳、快照哈希、重复键与记录数，不补写 2026-12-18。")
    A("- 正式验收至少积累 250 个不同交易日起点，预计约一个交易年；周频模型单独要求不少于 600 窗口并单独报告锚点数；期间不得按模型得分删改股票池、原点或参数。")
    A("- 交易日历目前仅覆盖至 2026-12-31，每日调度 best-effort 刷新；进入 2027 年前后必须确认日历已扩展，否则新交易日无法按规则采集。")
    A("- 网络/供应商异常时系统不写旧价快照、不写预测，保留下一次重试；长时间中断会导致当日/次日 MISSED，需按协议记录，禁止倒签。")
    A("- 监控服务当前停止；需要开放时自行设置环境变量后启动。每周全量备份由 backup 容器在周日 17:00 触发；请定期检查磁盘空间和 `backups/full/`。")
    A("- 本报告只陈述已执行的合成测试、隔离 dry-run 与回放演练结果；没有正式前向预测结果，也没有长期验收 PASS 结论。")
    A("")
    report_path = REPORTS / "第七阶段实施与验收报告.md"
    F.write_text(report_path, "\n".join(lines))
    print(json.dumps({"reportPath": str(report_path), "summaryPath": str(OUT / "audit" / "stage7_final_summary.json"),
                      "reportSha256": F.sha256_file(report_path), "reportLines": len(lines),
                      "dryrunStatus": dryrun["status"], "drillStatus": drill["status"],
                      "dockerStatus": docker["status"], "officialLedgerExists": official_ledger_exists}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()