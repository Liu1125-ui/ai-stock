<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { summaries } from '../../api/market'
import {
  BATCH_SOURCE_LABELS,
  BATCH_STATE_LABELS,
  DECISION_LABELS,
  FAILURE_UNIT_LABELS,
  NOTIFY_STATUS_LABELS,
  SIGNAL_DIRECTION_LABELS,
  SIGNAL_STATUS_LABELS,
  SNAPSHOT_STATE_LABELS,
  addThesisReview,
  formatFen,
  generateReviewSnapshot,
  getStrategyStats,
  listReviewSnapshots,
  listSnapshotExplanations,
  listStrategies,
  listStrategyBatches,
  listStrategyExecutions,
  listStrategyPlans,
  listStrategySignals,
  listThesisReviews,
  previewSnapshotExplanation,
  type BoundExplanationView,
  type EvalBatchView,
  type ExecutionView,
  type ExplanationPreview,
  type PlanProgressView,
  type ReviewSnapshotView,
  type SignalView,
  type StrategyStatsView,
  type StrategySummary,
  type ThesisDecision,
  type ThesisReviewView,
} from '../../api/strategies'

const props = defineProps<{ owner: string; refreshKey: number }>()

const strategies = ref<StrategySummary[]>([])
const selectedId = ref('')
const stats = ref<StrategyStatsView | null>(null)
const plans = ref<PlanProgressView[]>([])
const executions = ref<ExecutionView[]>([])
const signals = ref<SignalView[]>([])
const reviews = ref<ThesisReviewView[]>([])
const batches = ref<EvalBatchView[]>([])
const snapshots = ref<ReviewSnapshotView[]>([])
const selectedSnapshotId = ref('')
const snapshotDate = ref(new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
const snapshotBusy = ref(false)
const snapshotExplain = ref<ExplanationPreview | null>(null)
const savedExplanations = ref<BoundExplanationView[]>([])
const error = ref('')
const notice = ref('')
const stockNames = ref<Record<string, string>>({})
let loadEpoch = 0

function stockLabel(id: string): string {
  const n = stockNames.value[id]
  return n ? `${n}（${id}）` : id
}
async function hydrateNames(idsRaw: string[]) {
  const ids = [...new Set(idsRaw)].filter(id => !stockNames.value[id] && /^(SH|SZ)[0-9]{6}$/.test(id))
  if (!ids.length) return
  try {
    const qs = await summaries(ids)
    const next = { ...stockNames.value }
    for (const q of qs) {
      const n = q.displayName?.trim()
      if (q.displayNameVerified && n && n !== q.instrumentId) next[q.instrumentId] = n
    }
    stockNames.value = next
  } catch { /* optional labels */ }
}
const EXPLAIN_KIND_LABELS: Record<string, string> = { overview: '概览', readout: '规则解读', risk: '风险与边界' }
const EXPLAIN_STATUS_LABELS: Record<string, string> = { SUCCEEDED: '已生成', UNAVAILABLE: '暂不可用', NOT_CONFIGURED: '未配置', AWAITING_CONSENT: '待确认', FAILED: '失败' }
function calcVersionLabel(code: string): string {
  const m = code.match(/^daily-review-v(\d+)$/)
  return m ? `日复盘口径第 ${m[1]} 版` : code
}
function formatFactSummary(text: string): string {
  return text
    .replace(/修订 v(\d+)/g, '第 $1 版')
    .replace(/\bCOMPLETE\b/g, '完整')
    .replace(/\bWAITING_SETTLEMENT\b/g, '待结算')
    .replace(/\bWAITING_MARKET\b/g, '待收盘行情')
    .replace(/\bPARTIAL_VALUATION\b/g, '部分估值')
}

const selectedSnapshot = computed(() =>
  snapshots.value.find(s => s.snapshotId === selectedSnapshotId.value) ?? snapshots.value[0] ?? null,
)

function batchEligibleText(b: EvalBatchView): string {
  if (b.eligibleRecorded === false) return '符合策略数未记录'
  const n = b.eligibleStrategyCount ?? b.eligibleCount ?? 0
  return `符合 ${n} 条策略`
}

const signalMap = computed(() => {
  const m = new Map<string, SignalView>()
  for (const s of signals.value) m.set(s.signalId, s)
  return m
})

const timelineItems = computed(() => {
  const rows: { key: string; date: string; stage: string; text: string }[] = []
  for (const s of signals.value.slice(0, 10)) {
    rows.push({
      key: 'sig-' + s.signalId,
      date: s.tradeDate,
      stage: '规则触发',
      text: `${stockLabel(s.instrumentId)} · ${SIGNAL_DIRECTION_LABELS[s.direction]}（${SIGNAL_STATUS_LABELS[s.status]}）· 建议 ${s.suggestedQty} 股 · 站内${NOTIFY_STATUS_LABELS[s.notifyInAppStatus] ?? '未知'}`,
    })
  }
  for (const e of executions.value.slice(0, 10)) {
    const sig = e.signalId ? signalMap.value.get(e.signalId) : null
    rows.push({
      key: 'exe-' + e.executionId,
      date: e.tradeDate || '—',
      stage: '模拟成交',
      text: `${e.side > 0 ? '买入' : '卖出'} ${e.qty} 股 × ${formatFen(e.priceFen)}${sig ? `（原建议 ${sig.suggestedQty} 股）` : ''} · 费用 ${formatFen(e.feeFen)}`,
    })
  }
  for (const r of reviews.value.slice(0, 10)) {
    rows.push({
      key: 'rev-' + r.reviewId,
      date: (r.createdAt || '').slice(0, 10) || '—',
      stage: '逻辑复核',
      text: `${stockLabel(r.instrumentId)} · ${DECISION_LABELS[r.decision] ?? r.decision}`,
    })
  }
  return rows.sort((a, b) => b.date.localeCompare(a.date)).slice(0, 20)
})

const reviewForm = reactive({
  instrumentId: 'SH600036',
  reasonsText: '趋势符合预期',
  expectedHoldDays: 20,
  invalidationNote: '',
  nextReviewDate: '',
  decision: 'HOLD' as ThesisDecision,
  userNote: '',
})

async function loadAll() {
  if (!props.owner) return
  const epoch = ++loadEpoch
  error.value = ''
  try {
    const [list, batchList] = await Promise.all([listStrategies(), listStrategyBatches(10)])
    if (epoch !== loadEpoch) return
    strategies.value = list
    batches.value = batchList
    if ((!selectedId.value || !list.some(s => s.strategyId === selectedId.value)) && list.length > 0) {
      selectedId.value = list[0].strategyId
    }
    if (selectedId.value) await loadStrategyDetail(selectedId.value, epoch)
  } catch (e) {
    if (epoch !== loadEpoch) return
    error.value = (e as Error).message || '读取复盘数据失败'
  }
}

async function loadStrategyDetail(id: string, epoch = loadEpoch) {
  try {
    const [st, pl, ex, rv, sg, sn] = await Promise.all([
      getStrategyStats(id),
      listStrategyPlans(id),
      listStrategyExecutions(id),
      listThesisReviews(id),
      listStrategySignals({ strategyId: id, limit: 30 }),
      listReviewSnapshots(id).catch(() => [] as ReviewSnapshotView[]),
    ])
    if (epoch !== loadEpoch || selectedId.value !== id) return
    stats.value = st
    plans.value = pl
    executions.value = ex
    reviews.value = rv
    signals.value = sg
    snapshots.value = sn
    void hydrateNames([...pl.map(p => p.instrumentId), ...rv.map(r => r.instrumentId), ...sg.map(s => s.instrumentId)])
    if (sn.length && (!selectedSnapshotId.value || !sn.some(s => s.snapshotId === selectedSnapshotId.value))) {
      selectedSnapshotId.value = sn[0].snapshotId
    } else if (!sn.length) {
      selectedSnapshotId.value = ''
      savedExplanations.value = []
      snapshotExplain.value = null
    }
    if (selectedSnapshotId.value) {
      void loadSnapshotExplanations(selectedSnapshotId.value, epoch)
    }
    const selected = strategies.value.find(s => s.strategyId === id)
    if (selected?.targetIds?.length) reviewForm.instrumentId = selected.targetIds[0]
  } catch (e) {
    if (epoch !== loadEpoch) return
    error.value = (e as Error).message || '读取策略详情失败'
  }
}

async function loadSnapshotExplanations(snapId: string, epoch = loadEpoch) {
  try {
    const list = await listSnapshotExplanations(snapId)
    if (epoch !== loadEpoch || selectedSnapshotId.value !== snapId) return
    savedExplanations.value = list
  } catch {
    if (epoch === loadEpoch) savedExplanations.value = []
  }
}

async function onGenerateSnapshot() {
  if (!selectedId.value || snapshotBusy.value) return
  snapshotBusy.value = true
  error.value = ''
  notice.value = ''
  try {
    const created = await generateReviewSnapshot({
      strategyId: selectedId.value,
      reviewDate: snapshotDate.value || null,
    })
    const list = await listReviewSnapshots(selectedId.value)
    snapshots.value = list
    selectedSnapshotId.value = created.snapshotId
    snapshotExplain.value = null
    await loadSnapshotExplanations(created.snapshotId)
    notice.value = `已生成或复用复盘快照 ${created.reviewDate} · v${created.revisionNo}（${SNAPSHOT_STATE_LABELS[created.state] ?? created.state}）。`
  } catch (e) {
    error.value = (e as Error).message || '生成复盘快照失败'
  } finally {
    snapshotBusy.value = false
  }
}

async function onExplainSnapshot(consent: boolean) {
  const snap = selectedSnapshot.value
  if (!snap || snapshotBusy.value) return
  snapshotBusy.value = true
  error.value = ''
  try {
    const res = await previewSnapshotExplanation({
      snapshotId: snap.snapshotId,
      revisionNo: snap.revisionNo,
      consent,
      idempotencyKey: consent ? `ui:${snap.snapshotId}:v${snap.revisionNo}` : undefined,
    })
    snapshotExplain.value = res
    if (consent) await loadSnapshotExplanations(snap.snapshotId)
  } catch (e) {
    error.value = (e as Error).message || '生成历史快照 AI 解读失败'
  } finally {
    snapshotBusy.value = false
  }
}

watch(selectedSnapshotId, id => {
  snapshotExplain.value = null
  if (id) void loadSnapshotExplanations(id)
})

watch([() => props.owner, () => props.refreshKey], ([id], prev) => {
  if (prev && id !== prev[0]) {
    loadEpoch++
    strategies.value = []
    selectedId.value = ''
    stats.value = null
    plans.value = []
    executions.value = []
    signals.value = []
    reviews.value = []
    batches.value = []
    snapshots.value = []
    selectedSnapshotId.value = ''
    snapshotExplain.value = null
    savedExplanations.value = []
    error.value = ''
    notice.value = ''
  }
  if (id) void loadAll()
}, { immediate: true })

watch(selectedId, id => {
  if (id) void loadStrategyDetail(id)
})

async function submitReview() {
  if (!selectedId.value) return
  error.value = ''
  notice.value = ''
  const code = reviewForm.instrumentId.trim().toUpperCase()
  if (!/^(SH|SZ)[0-9]{6}$/.test(code)) {
    error.value = '股票代码格式不正确（仅支持沪深 A 股，如 SH600036）'
    return
  }
  const reasons = reviewForm.reasonsText.split(/[,，]/).map(s => s.trim()).filter(Boolean)
  if (reasons.length === 0) {
    error.value = '请至少填写一条买入或持有理由'
    return
  }
  try {
    await addThesisReview({
      strategyId: selectedId.value,
      instrumentId: code,
      buyReasons: reasons,
      expectedHoldDays: reviewForm.expectedHoldDays,
      invalidationNote: reviewForm.invalidationNote || null,
      nextReviewDate: reviewForm.nextReviewDate || null,
      decision: reviewForm.decision,
      userNote: reviewForm.userNote || null,
    })
    notice.value = '持有逻辑复核已记录。'
    reviewForm.userNote = ''
    await loadStrategyDetail(selectedId.value)
  } catch (e) {
    error.value = (e as Error).message || '保存复核记录失败'
  }
}
</script>

<template>
  <section class="panel" data-test="strategy-review-panel">
    <div class="panel-head">
      <div>
        <h2>执行进度、复盘与统计</h2>
        <p class="hint small">复用既有预测复盘与历史回测引擎，不重复建设或重复累计共享持仓盈亏。</p>
      </div>
      <div class="links">
        <router-link class="link-btn" to="/simulation?tab=review">打开预测复盘</router-link>
        <router-link class="link-btn" to="/backtest">打开策略回测与对比</router-link>
      </div>
    </div>

    <p v-if="error" role="alert" class="msg-error">{{ error }}</p>
    <p v-if="notice" role="status" class="msg-ok">{{ notice }}</p>

    <p v-if="!strategies.length" class="empty-note">
      暂无可复盘策略。请先前往 <router-link to="/strategies?tab=manage">策略管理</router-link> 新建策略。
    </p>
    <label v-else class="selector">选择策略查看复盘
      <select v-model="selectedId">
        <option v-for="s in strategies" :key="s.strategyId" :value="s.strategyId">{{ s.name }}（第 {{ s.currentVersion }} 版）</option>
      </select>
    </label>

    <div v-if="stats" class="kpi-grid" data-test="strategy-stats-grid">
      <div><span>触发次数</span><strong>{{ stats.triggerCount }}</strong></div>
      <div><span>实际执行</span><strong>{{ stats.executedCount }}</strong></div>
      <div><span>执行率</span><strong>{{ stats.executionRatePct }}</strong></div>
      <div><span>平仓胜率</span><strong>{{ stats.winRatePct }}</strong></div>
      <div><span>盈亏比</span><strong>{{ stats.profitFactor }}</strong></div>
      <div><span>平均持有</span><strong>{{ stats.avgHoldDays }}</strong></div>
      <div><span>累计费用</span><strong>{{ formatFen(stats.totalFeesFen) }}</strong></div>
      <div><span>已实现盈亏</span><strong>{{ formatFen(stats.realizedPnlFen) }}</strong></div>
    </div>
    <p v-if="stats" class="hint small">{{ stats.attributionNote }}</p>

    <div v-if="plans.length" class="sub-card">
      <h3>建仓进度与持仓跟踪（按成交与挂单重算）</h3>
      <div v-for="p in plans" :key="p.strategyId + p.instrumentId" class="plan-row">
        <strong>{{ stockLabel(p.instrumentId) }}</strong>
        <span>
          预算 {{ formatFen(p.budgetFen) }} · 已成交 {{ formatFen(p.filledCostFen) }} · 预占 {{ formatFen(p.reservedFen) }} · 剩余 {{ formatFen(p.remainingFen) }}
          <template v-if="p.firstFillDate"> · 首次建仓 {{ p.firstFillDate }}</template>
          <template v-if="p.peakCloseFen"> · 追踪峰值 {{ formatFen(p.peakCloseFen) }}</template>
          <template v-if="p.executedLevels?.length"> · 已执行档位：{{ p.executedLevels.join('、') }}</template>
        </span>
        <div v-if="p.hybridBudget" class="hybrid-box" data-test="plan-hybrid-budget">
          <span>左侧 {{ p.hybridBudget.left.pct }}%：上限 {{ formatFen(p.hybridBudget.left.capFen) }} · 已用 {{ formatFen(p.hybridBudget.left.filledCostFen) }} · 预占 {{ formatFen(p.hybridBudget.left.reservedFen) }} · 剩 {{ formatFen(p.hybridBudget.left.remainingFen) }}<strong v-if="p.hybridBudget.left.overLimit" class="warn-tag">（超限）</strong></span>
          <span>右侧 {{ p.hybridBudget.right.pct }}%：上限 {{ formatFen(p.hybridBudget.right.capFen) }} · 已用 {{ formatFen(p.hybridBudget.right.filledCostFen) }} · 预占 {{ formatFen(p.hybridBudget.right.reservedFen) }} · 剩 {{ formatFen(p.hybridBudget.right.remainingFen) }}<strong v-if="p.hybridBudget.right.overLimit" class="warn-tag">（超限）</strong></span>
          <span v-if="p.hybridBudget.unallocatedFen > 0" class="hint small">未分配 {{ formatFen(p.hybridBudget.unallocatedFen) }}（不自动划归任一侧）</span>
          <span v-if="p.hybridBudget.hasUnattributed" class="warn-tag">存在未归属来源的历史占用（成交 {{ formatFen(p.hybridBudget.unattributedFilledFen) }} / 预占 {{ formatFen(p.hybridBudget.unattributedReservedFen) }}），新增委托已拦停待核对</span>
        </div>
      </div>
    </div>

    <div v-if="selectedId" class="sub-card" data-test="strategy-snapshots-card">
      <div class="panel-head">
        <h3>每日不可变复盘快照（只读版本链）</h3>
        <div class="snap-controls">
          <input v-model="snapshotDate" type="date" aria-label="复盘截止日期" />
          <button type="button" class="mini primary" :disabled="snapshotBusy" data-test="generate-snapshot-btn" @click="onGenerateSnapshot">
            {{ snapshotBusy ? '生成中…' : '生成 / 校验当日快照' }}
          </button>
        </div>
      </div>
      <p v-if="!snapshots.length" class="hint small">尚无已存档的每日复盘快照；点击「生成 / 校验当日快照」可固定当前截止日输入与指标（重复点击幂等复用，后续更正只追加修订版）。</p>
      <template v-else>
        <label class="selector">切换快照版本
          <select v-model="selectedSnapshotId" data-test="snapshot-version-select">
            <option v-for="sn in snapshots" :key="sn.snapshotId" :value="sn.snapshotId">
              {{ sn.reviewDate }} · {{ sn.revisionNo === 1 ? '原版' : '修订版' }} 第 {{ sn.revisionNo }} 版（{{ SNAPSHOT_STATE_LABELS[sn.state] ?? sn.state }}）
            </option>
          </select>
        </label>
        <div v-if="selectedSnapshot" class="snap-detail" data-test="snapshot-detail">
          <p v-if="selectedSnapshot.hasNewerRevision" class="warn-banner" data-test="snapshot-newer-banner">
            有更新版本（当前正在只读查看第 {{ selectedSnapshot.revisionNo }} 版，最新为第 {{ selectedSnapshot.latestRevisionNo }} 版）。本页所有数值均严格固定于第 {{ selectedSnapshot.revisionNo }} 版。
          </p>
          <div class="kpi-grid">
            <div><span>快照状态</span><strong>{{ SNAPSHOT_STATE_LABELS[selectedSnapshot.state] ?? selectedSnapshot.state }}</strong></div>
            <div><span>期末现金</span><strong>{{ formatFen(selectedSnapshot.summary.endingCashFen) }}</strong></div>
            <div><span>已实现净盈亏</span><strong>{{ formatFen(selectedSnapshot.summary.realizedPnlFen) }}</strong></div>
            <div><span>浮动盈亏</span><strong>{{ selectedSnapshot.summary.floatingPnlFen == null ? '缺价未估' : formatFen(selectedSnapshot.summary.floatingPnlFen) }}</strong></div>
            <div><span>累计费用</span><strong>{{ formatFen(selectedSnapshot.summary.totalFeesFen) }}</strong></div>
            <div><span>平仓笔数 / 胜率</span><strong>{{ selectedSnapshot.summary.closedTrades }} 笔 / {{ selectedSnapshot.summary.winRatePct }}</strong></div>
          </div>
          <p class="hint small" :title="selectedSnapshot.calcVersion">
            {{ calcVersionLabel(selectedSnapshot.calcVersion) }} · 策略第 {{ selectedSnapshot.strategyVersion }} 版
            <template v-if="selectedSnapshot.marketVersionId"> · 行情版本 {{ selectedSnapshot.marketVersionId.slice(0, 8) }}</template>
            <template v-if="selectedSnapshot.revisionReason"> · 原因：{{ selectedSnapshot.revisionReason }}</template>
          </p>
          <p v-if="selectedSnapshot.summary.missingReasons?.length" class="warn-tag small">
            资料缺口：{{ selectedSnapshot.summary.missingReasons.join('；') }}
          </p>
          <div class="snap-explain-actions">
            <button type="button" class="mini" :disabled="snapshotBusy" data-test="preview-snapshot-explain-btn" @click="onExplainSnapshot(false)">
              预览此版本 AI 解读摘要
            </button>
          </div>
          <div v-if="snapshotExplain" class="explain-box" data-test="snapshot-explain-box">
            <p class="fact">{{ snapshotExplain.factSummary }}</p>
            <p v-if="snapshotExplain.hasNewerSnapshot" class="warn-tag small">提示：有更新快照第 {{ snapshotExplain.latestRevisionNo }} 版，本解释严格绑定第 {{ snapshotExplain.revisionNo }} 版。</p>
            <div v-if="snapshotExplain.paragraphs?.length">
              <p v-for="(p, i) in snapshotExplain.paragraphs" :key="i" class="hint small"><strong>{{ EXPLAIN_KIND_LABELS[p.kind] ?? p.kind }}：</strong>{{ p.text }}</p>
            </div>
            <p class="hint small">{{ snapshotExplain.statusMessage }}</p>
            <button v-if="snapshotExplain.consentRequired" type="button" class="mini primary" :disabled="snapshotBusy" data-test="confirm-snapshot-explain-btn" @click="onExplainSnapshot(true)">
              确认并生成第 {{ selectedSnapshot.revisionNo }} 版快照 AI 解读
            </button>
          </div>
          <ul v-if="savedExplanations.length" class="history-list" data-test="snapshot-saved-explanations">
            <li v-for="exp in savedExplanations" :key="exp.explanationId || exp.snapshotId + exp.revisionNo">
              <strong>绑定第 {{ exp.revisionNo }} 版</strong>（{{ EXPLAIN_STATUS_LABELS[exp.status] ?? exp.status }}<template v-if="exp.modelVersion"> · {{ exp.modelVersion }}</template>）— {{ formatFactSummary(exp.factSummary) }}
              <span v-if="exp.hasNewerSnapshot" class="warn-tag"> · 有更新第 {{ exp.latestRevisionNo }} 版</span>
            </li>
          </ul>
        </div>
      </template>
    </div>

    <div v-if="executions.length" class="sub-card" data-test="strategy-executions-list">
      <h3>关联成交记录（共 {{ executions.length }} 笔）</h3>
      <ul class="history-list">
        <li v-for="e in executions" :key="e.executionId">
          {{ e.tradeDate || '—' }} · {{ e.side > 0 ? '买入' : '卖出' }} {{ e.qty }} 股 × {{ formatFen(e.priceFen) }}
          <template v-if="e.signalId && signalMap.get(e.signalId)">（原建议 {{ signalMap.get(e.signalId)?.suggestedQty }} 股）</template>
          · 费用 {{ formatFen(e.feeFen) }}
          <template v-if="e.budgetSide"> · {{ e.budgetSide === 'LEFT' ? '左侧预算' : '右侧预算' }}</template>
          · 版本 v{{ e.strategyVersion }} · {{ e.linkKind === 'BASIS' ? '策略依据' : e.linkKind === 'POST_HOC' ? '事后对照' : '待确认' }}
        </li>
      </ul>
    </div>
    <p v-else-if="selectedId" class="hint small">暂无关联模拟成交；前往 <router-link to="/strategies?tab=signals">策略信号</router-link> 或 <router-link to="/simulation">模拟炒股</router-link> 手动确认委托并成交后自动汇总。</p>

    <div v-if="timelineItems.length" class="sub-card" data-test="strategy-timeline">
      <h3>策略流转时间轴（检查 → 通知 → 成交 → 复核）</h3>
      <ul class="history-list">
        <li v-for="item in timelineItems" :key="item.key">
          <strong>{{ item.date }} · {{ item.stage }}</strong> — {{ item.text }}
        </li>
      </ul>
    </div>

    <form v-if="selectedId" class="sub-card" @submit.prevent="submitReview">
      <h3>记录持有逻辑复核</h3>
      <div class="grid">
        <label>股票代码<input v-model="reviewForm.instrumentId" type="text" placeholder="SH600036" /></label>
        <label>预期持有（交易日）<input v-model.number="reviewForm.expectedHoldDays" type="number" min="1" max="750" /></label>
        <label>下次复核日期<input v-model="reviewForm.nextReviewDate" type="date" /></label>
        <label>本次决定
          <select v-model="reviewForm.decision">
            <option value="HOLD">继续持有</option>
            <option value="REDUCE">计划减仓</option>
            <option value="EXIT">计划清仓</option>
            <option value="WATCH">重新观察</option>
          </select>
        </label>
        <label>买入理由（逗号分隔）<input v-model="reviewForm.reasonsText" type="text" /></label>
        <label>失效条件<input v-model="reviewForm.invalidationNote" type="text" placeholder="例如：跌破 MA20 且放量" /></label>
        <label>复核备注<input v-model="reviewForm.userNote" type="text" /></label>
      </div>
      <button type="submit" class="primary">保存复核记录</button>
    </form>

    <div v-if="reviews.length" class="sub-card">
      <h3>历次复核记录</h3>
      <ul class="history-list">
        <li v-for="r in reviews" :key="r.reviewId">
          <strong>{{ stockLabel(r.instrumentId) }} · {{ DECISION_LABELS[r.decision] ?? r.decision }}</strong><template v-if="r.buyReasons.length"> — {{ r.buyReasons.join('、') }}</template>
          <span v-if="r.invalidationNote">（失效：{{ r.invalidationNote }}）</span>
          <span v-if="r.userNote"> · {{ r.userNote }}</span>
        </li>
      </ul>
    </div>

    <div class="sub-card" data-test="strategy-batches-card">
      <h3>最近调度核对批次（仅展示本人汇总）</h3>
      <p v-if="!batches.length" class="hint small" data-test="strategy-batches-empty">暂无可确认归属的历史批次。</p>
      <ul v-else class="history-list">
        <li v-for="b in batches" :key="b.batchId">
          {{ b.tradeDate }} · {{ BATCH_SOURCE_LABELS[b.triggerSource] ?? '定时核对' }} · <strong>{{ BATCH_STATE_LABELS[b.state] ?? '已处理' }}</strong>
          （{{ batchEligibleText(b) }} / 核对 {{ b.checkedCount }} 个标的 / 触发 {{ b.triggeredCount }} / 待数据 {{ b.pendingDataCount }} / 失败 {{ b.failedCount }}<template v-if="b.failureUnit">（{{ FAILURE_UNIT_LABELS[b.failureUnit] ?? b.failureUnit }}）</template> · {{ b.durationMs }}ms）
          <span v-if="b.skipReason"> — 跳过/说明：{{ b.skipReason }}</span>
          <span v-if="b.errorSummary && b.errorSummary !== b.skipReason"> — {{ b.errorSummary }}</span>
        </li>
      </ul>
    </div>
  </section>
</template>

<style scoped>
.panel { display: grid; gap: 14px }
.panel-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px }
.panel-head h2 { margin: 0 0 4px; font-size: 19px }
.links { display: flex; flex-wrap: wrap; gap: 8px }
.link-btn { display: inline-flex; align-items: center; min-height: 38px; padding: 4px 12px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--accent); font-size: 13px }
.selector { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 14px; min-width: 0 }
select, input { min-width: 0; max-width: 100%; min-height: 38px; padding: 5px 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 10px }
.kpi-grid div { padding: 10px 12px; border-radius: 10px; background: var(--canvas); display: grid; gap: 4px }
.kpi-grid span { font-size: 12px; color: var(--muted) }
.kpi-grid strong { font-size: 16px }
.sub-card { border: 1px solid var(--border); border-radius: 12px; padding: 12px 14px; background: var(--surface); display: grid; gap: 10px }
.sub-card h3 { margin: 0; font-size: 15px }
.grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px }
.grid label { display: grid; gap: 4px; font-size: 13px; color: var(--muted) }
.plan-row { display: grid; gap: 4px; font-size: 13px }
.hybrid-box { display: grid; gap: 3px; padding: 6px 10px; border-radius: 8px; background: var(--canvas); font-size: 12px }
.snap-controls { display: flex; flex-wrap: wrap; gap: 8px; align-items: center }
.snap-detail { display: grid; gap: 8px }
.snap-explain-actions { display: flex; flex-wrap: wrap; gap: 8px }
.explain-box { border: 1px solid var(--accent); border-radius: 10px; padding: 10px 12px; background: var(--canvas); display: grid; gap: 6px }
.explain-box .fact { margin: 0; font-size: 13px }
.warn-banner { margin: 0; padding: 8px 10px; border-radius: 8px; background: light-dark(#fff3db, #3f2f12); color: light-dark(#9a6100, #ffd480); font-size: 12.5px }
.warn-tag { color: light-dark(#b45309, #fbbf24); font-weight: 600 }
button.mini { min-height: 34px; padding: 4px 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit; font-size: 13px; cursor: pointer }
button.mini.primary { border: 0; background: var(--action-bg, #315ed0); color: #fff; font-weight: 600 }
.history-list { margin: 0; padding-left: 18px; display: grid; gap: 6px; font-size: 13px; color: var(--muted) }
.msg-error { margin: 0; color: light-dark(#b42318, #ff9b9b) }
.msg-ok { margin: 0; color: var(--accent) }
.hint { margin: 0; color: var(--muted) }
.empty-note { margin: 0; padding: 14px; border: 1px dashed var(--border); border-radius: 10px; color: var(--muted); font-size: 14px; text-align: center }
button.primary { justify-self: start; min-height: 40px; padding: 6px 14px; border: 0; border-radius: 8px; background: var(--action-bg, #315ed0); color: #fff; font: inherit; font-weight: 600; cursor: pointer }
</style>
