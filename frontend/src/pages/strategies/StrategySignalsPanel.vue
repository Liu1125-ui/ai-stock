<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { summaries } from '../../api/market'
import {
  BATCH_STATE_LABELS,
  NOTIFY_STATUS_LABELS,
  SIGNAL_DIRECTION_LABELS,
  SIGNAL_STATUS_LABELS,
  STATUS_LABELS,
  createOrderDraftFromSignal,
  evaluateStrategiesNow,
  formatFen,
  listStrategies,
  listStrategyBatches,
  listStrategySignals,
  markSignalReadState,
  previewStrategyExplanation,
  retrySignalEmail,
  type EvalBatchView,
  type ExplanationPreview,
  type SignalView,
  type StrategySummary,
} from '../../api/strategies'

const props = defineProps<{ owner: string; refreshKey: number }>()
const route = useRoute()
const router = useRouter()

const signals = ref<SignalView[]>([])
const stockNames = ref<Record<string, string>>({})
const strategyMap = ref<Map<string, StrategySummary>>(new Map())

function stockLabel(id: string): string {
  const n = stockNames.value[id]
  return n ? `${n}（${id}）` : id
}
async function hydrateNames(list: SignalView[]) {
  const ids = [...new Set(list.map(s => s.instrumentId))].filter(id => !stockNames.value[id] && /^(SH|SZ)[0-9]{6}$/.test(id))
  if (!ids.length) return
  try {
    const qs = await summaries(ids)
    const next = { ...stockNames.value }
    for (const q of qs) {
      const n = q.displayName?.trim()
      if (q.displayNameVerified && n && n !== q.instrumentId) next[q.instrumentId] = n
    }
    stockNames.value = next
  } catch { /* optional */ }
}
const strategiesLoaded = ref(false)
const latestBatch = ref<EvalBatchView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const draftError = ref<{ signalId: string; message: string } | null>(null)
const stockFilter = ref(typeof route.query.stock === 'string' ? route.query.stock : '')
const statusFilter = ref(typeof route.query.status === 'string' ? route.query.status : '')
const explainTarget = ref<ExplanationPreview | null>(null)
const explainConsent = ref(false)
let loadSeq = 0

const activeStrategyCount = computed(() => {
  let n = 0
  for (const s of strategyMap.value.values()) if (s.status === 'ACTIVE') n++
  return n
})
const todaySignalCount = computed(() => {
  const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
  return signals.value.filter(s => s.tradeDate === today).length
})
const pendingSignalCount = computed(() =>
  signals.value.filter(s => s.readState === 'UNREAD' && (s.status === 'TRIGGERED' || s.status === 'CONFLICT' || s.status === 'PENDING_DATA')).length,
)

function dirIcon(dir: string): string {
  switch (dir) {
    case 'BUY': return '▲'
    case 'SELL': return '▼'
    case 'CONFLICT': return '⚠'
    case 'REVIEW': return '◉'
    default: return '○'
  }
}

async function load() {
  if (!props.owner) return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  draftError.value = null
  void router.replace({
    query: {
      ...route.query,
      tab: 'signals',
      stock: stockFilter.value.trim().toUpperCase() || undefined,
      status: statusFilter.value || undefined,
    },
  })
  try {
    const [sigList, stratList, batchList] = await Promise.all([
      listStrategySignals({
        instrumentId: stockFilter.value.trim().toUpperCase() || undefined,
        status: statusFilter.value || undefined,
        limit: 50,
      }),
      listStrategies().then(res => { strategiesLoaded.value = true; return res }).catch(() => { strategiesLoaded.value = false; return null }),
      listStrategyBatches(1).catch(() => [] as EvalBatchView[]),
    ])
    if (seq !== loadSeq) return
    signals.value = sigList
    void hydrateNames(sigList)
    if (stratList) {
      const nextMap = new Map<string, StrategySummary>()
      for (const s of stratList) nextMap.set(s.strategyId, s)
      strategyMap.value = nextMap
    }
    latestBatch.value = batchList[0] ?? null
  } catch (e) {
    if (seq !== loadSeq) return
    error.value = (e as Error).message || '读取策略信号失败'
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

watch([() => props.owner, () => props.refreshKey], ([id], prev) => {
  if (prev && id !== prev[0]) {
    loadSeq++
    signals.value = []
    strategyMap.value = new Map()
    strategiesLoaded.value = false
    latestBatch.value = null
    error.value = ''
    notice.value = ''
    explainTarget.value = null
  }
  if (id) void load()
}, { immediate: true })

async function runEvaluation() {
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    const batch = await evaluateStrategiesNow()
    const stText = BATCH_STATE_LABELS[batch.state] ?? '已处理'
    notice.value = `检查完成（${stText}）：核对 ${batch.checkedCount} 项，触发 ${batch.triggeredCount} 项，待数据 ${batch.pendingDataCount} 项${batch.errorSummary ? '（' + batch.errorSummary + '）' : ''}`
    await load()
  } catch (e) {
    error.value = (e as Error).message || '手动核对失败'
  } finally {
    busy.value = false
  }
}

function openManualDraft(sig: SignalView) {
  void router.push({
    path: '/simulation',
    query: { tab: 'trade', instrumentId: sig.instrumentId, side: sig.direction, from: 'strategy-signal' },
  })
}

async function openDraft(sig: SignalView) {
  if (busy.value || draftBlockReason(sig)) return
  const owner = props.owner
  busy.value = true
  draftError.value = null
  try {
    const draft = await createOrderDraftFromSignal(sig.signalId)
    if (owner !== props.owner) return
    await router.push({
      path: '/simulation',
      query: {
        tab: 'trade',
        instrumentId: draft.instrumentId,
        side: draft.side,
        qty: draft.suggestedQty > 0 ? String(draft.suggestedQty) : undefined,
        strategyId: draft.strategyId,
        signalId: draft.signalId,
      },
    })
  } catch (e) {
    if (owner === props.owner) draftError.value = { signalId: sig.signalId, message: (e as Error).message || '生成委托草稿失败' }
  } finally {
    busy.value = false
  }
}

async function setState(sig: SignalView, state: 'READ' | 'IGNORED') {
  try {
    await markSignalReadState(sig.signalId, state)
    await load()
  } catch (e) {
    error.value = (e as Error).message || '更新信号状态失败'
  }
}

async function retryMail(sig: SignalView) {
  try {
    await retrySignalEmail(sig.signalId)
    notice.value = '已将邮件投递重新置为待重试（不影响站内消息状态）。'
    await load()
  } catch (e) {
    error.value = (e as Error).message || '重试邮件失败'
  }
}

function draftBlockReason(sig: SignalView): string {
  if (sig.direction !== 'BUY' && sig.direction !== 'SELL') return '仅买卖方向可下单'
  if (sig.status !== 'TRIGGERED') return `状态为「${SIGNAL_STATUS_LABELS[sig.status] ?? '不可用'}」，不可下单`
  if (!strategiesLoaded.value) return '策略状态暂未加载，请刷新后再试'
  const strat = strategyMap.value.get(sig.strategyId)
  if (!strat) return '未找到所属策略，暂不可下单'
  if (strat.status === 'PAUSED') return '策略已暂停，不可下单'
  if (strat.status === 'ARCHIVED') return '策略已归档（只读）'
  if (strat.status !== 'ACTIVE') return `策略状态为「${STATUS_LABELS[strat.status] ?? '非运行中'}」，不可下单`
  if (sig.strategyVersion !== strat.currentVersion) {
    return `旧版本 v${sig.strategyVersion}（当前 v${strat.currentVersion}），不可下单`
  }
  return ''
}

function notifyLabel(code: string): string {
  return NOTIFY_STATUS_LABELS[code] ?? '未知状态'
}

async function openExplain(sig: SignalView, consent = false) {
  try {
    explainTarget.value = await previewStrategyExplanation('SIGNAL', sig.signalId, consent)
    explainConsent.value = consent
  } catch (e) {
    error.value = (e as Error).message || '读取解释摘要失败'
  }
}
</script>

<template>
  <section class="panel" data-test="strategy-signals-panel">
    <div class="panel-head">
      <div>
        <h2>策略信号中心</h2>
        <p class="hint small">所有信号均展示行情日期、规则版本与计算依据；点击模拟买入/卖出仅生成委托草稿，不会自动下单。</p>
      </div>
      <button type="button" class="primary" data-test="evaluate-strategies-btn" :disabled="busy" @click="runEvaluation">
        {{ busy ? '核对中…' : '立即按最新收盘核对' }}
      </button>
    </div>

    <div class="kpi-strip" data-test="signals-overview-strip">
      <div><span>启用策略</span><strong>{{ activeStrategyCount }}</strong></div>
      <div><span>今日信号</span><strong>{{ todaySignalCount }}</strong></div>
      <div><span>待处理信号</span><strong>{{ pendingSignalCount }}</strong></div>
      <div><span>最近检查</span><strong>{{ latestBatch ? `${latestBatch.tradeDate}（${BATCH_STATE_LABELS[latestBatch.state] ?? '已处理'}）` : '暂无记录' }}</strong></div>
    </div>

    <div class="filter-bar">
      <input v-model="stockFilter" type="text" placeholder="按股票代码筛选（如 SH600036）" aria-label="股票代码筛选" />
      <select v-model="statusFilter" aria-label="信号状态筛选">
        <option value="">全部状态</option>
        <option value="TRIGGERED">已触发</option>
        <option value="CONFLICT">买卖冲突</option>
        <option value="PENDING_DATA">待数据</option>
        <option value="RISK_LIMITED">风险限制</option>
        <option value="CHECK_FAILED">检查失败</option>
        <option value="NOT_MET">未满足</option>
      </select>
      <button type="button" @click="load">筛选</button>
    </div>

    <p v-if="error" role="alert" class="msg-error">{{ error }}</p>
    <p v-if="notice" role="status" class="msg-ok">{{ notice }}</p>

    <div v-if="explainTarget" class="explain-card" data-test="signal-explain-card">
      <h3>AI 解释与规则事实摘要<span v-if="explainTarget.model" class="pill">{{ explainTarget.model }}</span></h3>
      <p class="fact">{{ explainTarget.factSummary }}</p>
      <div v-if="explainTarget.paragraphs?.length" class="ai-paragraphs" data-test="signal-ai-paragraphs">
        <p v-for="(p, idx) in explainTarget.paragraphs" :key="idx" class="ai-para">
          <strong>{{ p.kind === 'overview' ? '概览' : p.kind === 'readout' ? '规则解读' : '风险与边界' }}：</strong>{{ p.text }}
        </p>
      </div>
      <p class="hint">{{ explainTarget.statusMessage }}</p>
      <div class="actions">
        <button v-if="explainTarget.consentRequired" type="button" class="primary" @click="explainTarget && openExplain({ signalId: explainTarget.targetId } as SignalView, true)">
          我已核对摘要并确认生成 AI 解读
        </button>
        <button type="button" @click="explainTarget = null">关闭</button>
      </div>
    </div>

    <p v-if="loading" role="status" class="hint">正在读取策略信号…</p>
    <p v-else-if="signals.length === 0" class="empty-note">当前暂无策略信号。启用策略并点击「立即按最新收盘核对」即可生成。</p>
    <div v-else class="signal-list">
      <article v-for="sig in signals" :key="sig.signalId" class="signal-card" :data-status="sig.status" data-test="signal-card">
        <div class="card-head">
          <div>
            <strong>{{ stockLabel(sig.instrumentId) }}</strong>
            <span class="pill" :class="sig.direction.toLowerCase()">{{ dirIcon(sig.direction) }} {{ SIGNAL_DIRECTION_LABELS[sig.direction] }}</span>
            <span class="pill">{{ SIGNAL_STATUS_LABELS[sig.status] }}</span>
            <span class="pill">第 {{ sig.strategyVersion }} 版</span>
          </div>
          <span class="date">{{ sig.tradeDate }}</span>
        </div>
        <p class="meta">
          参考价：{{ formatFen(sig.referencePriceFen) }} · 建议数量：{{ sig.suggestedQty }} 股
          <span v-if="sig.evidence?.budgetSide" class="pill">{{ sig.evidence.budgetSide === 'LEFT' ? '左侧预算' : '右侧预算' }}</span>
          · 站内：{{ notifyLabel(sig.notifyInAppStatus) }} · 邮件：{{ notifyLabel(sig.notifyEmailStatus) }}
          <template v-if="sig.revisionReason">（{{ sig.revisionReason }}）</template>
        </p>
        <p v-if="sig.evidence?.dcaCalendarState === 'PENDING_CALENDAR' || sig.evidence?.dcaExecutionDate" class="meta">
          定投日历：{{ sig.evidence?.dcaCalendarState === 'PENDING_CALENDAR' ? '交易日历待确认（未推进计划期）' : `已确认执行日 ${sig.evidence?.dcaExecutionDate}` }}
          <template v-if="Array.isArray(sig.evidence?.dcaPlannedDates) && (sig.evidence.dcaPlannedDates as string[]).length">
            （计划日：{{ (sig.evidence.dcaPlannedDates as string[]).join('、') }}）
          </template>
        </p>
        <p v-if="sig.evidence?.prediction" class="meta pred-meta">
          关联五日预测：原点 {{ (sig.evidence.prediction as Record<string, unknown>).originDate }}
          · 第5日变化 {{ (sig.evidence.prediction as Record<string, unknown>).day5ChangePct }}%
          · 已核验 {{ (sig.evidence.prediction as Record<string, unknown>).verifiedDays }}/{{ (sig.evidence.prediction as Record<string, unknown>).totalDays }} 日
          <span v-if="(sig.evidence.prediction as Record<string, unknown>).expired" class="pill">已过期</span>
        </p>
        <details class="evidence-details">
          <summary>查看判定依据与风险限制</summary>
          <p class="evidence-line">{{ (sig.evidence?.conditionSummary as string) || '无摘要' }}</p>
          <ul v-if="Array.isArray(sig.evidence?.orderedReasons) && (sig.evidence.orderedReasons as string[]).length">
            <li v-for="(r, i) in (sig.evidence.orderedReasons as string[])" :key="i">{{ r }}</li>
          </ul>
        </details>
        <div class="card-actions">
          <button
            v-if="!draftBlockReason(sig)"
            type="button"
            class="mini primary"
            data-test="strategy-linked-order"
            :disabled="busy"
            @click="openDraft(sig)"
          >
            {{ sig.direction === 'BUY' ? '去模拟买入（草稿）' : '去模拟卖出（草稿）' }}
          </button>
          <span v-if="(sig.direction === 'BUY' || sig.direction === 'SELL') && draftBlockReason(sig)" class="block-hint" data-test="signal-draft-blocked-reason">
            {{ draftBlockReason(sig) }}
          </span>
          <span v-if="draftError?.signalId === sig.signalId" role="alert" class="block-hint">{{ draftError.message }}</span>
          <button
            v-if="sig.status === 'TRIGGERED' && (sig.direction === 'BUY' || sig.direction === 'SELL') && (draftBlockReason(sig) || draftError?.signalId === sig.signalId)"
            type="button"
            class="mini"
            data-test="strategy-manual-order"
            :disabled="busy"
            @click="openManualDraft(sig)"
          >去模拟{{ sig.direction === 'BUY' ? '买入' : '卖出' }}（不关联策略）</button>
          <button type="button" class="mini" @click="openExplain(sig)">AI 解释预览</button>
          <button v-if="sig.readState === 'UNREAD'" type="button" class="mini" @click="setState(sig, 'READ')">标为已读</button>
          <button v-if="sig.readState !== 'IGNORED'" type="button" class="mini" @click="setState(sig, 'IGNORED')">忽略</button>
          <button v-if="sig.notifyEmailStatus === 'FAILED' || sig.notifyEmailStatus === 'SKIPPED'" type="button" class="mini" @click="retryMail(sig)">
            重试邮件
          </button>
        </div>
      </article>
    </div>
  </section>
</template>

<style scoped>
.panel { display: grid; gap: 14px }
.panel-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px }
.panel-head h2 { margin: 0 0 4px; font-size: 19px }
.kpi-strip { display: grid; grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); gap: 8px }
.kpi-strip div { padding: 8px 12px; border-radius: 10px; background: var(--canvas); display: grid; gap: 2px; min-width: 0 }
.kpi-strip span { font-size: 12px; color: var(--muted) }
.kpi-strip strong { font-size: 14px; overflow-wrap: anywhere }
.filter-bar { display: flex; flex-wrap: wrap; gap: 8px }
.filter-bar input, .filter-bar select { max-width: 100%; min-height: 38px; padding: 5px 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit }
.filter-bar input { min-width: 240px; flex: 1 1 240px; max-width: 320px }
.explain-card { border: 1px solid var(--accent); border-radius: 10px; padding: 12px 14px; background: var(--canvas); display: grid; gap: 8px }
.explain-card h3, .fact, .ai-para { margin: 0 }
.ai-paragraphs { display: grid; gap: 6px; padding: 8px 10px; border-radius: 8px; background: var(--surface); border: 1px solid var(--border); font-size: 13px; line-height: 1.6 }
.pred-meta { color: var(--accent) }
.signal-list { display: grid; gap: 10px }
.signal-card { border: 1px solid var(--border); border-radius: 12px; padding: 12px 14px; background: var(--surface); display: grid; gap: 6px }
.card-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px }
.pill { display: inline-block; margin-left: 6px; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600; background: var(--canvas); color: var(--muted) }
.pill.buy { background: var(--rise-bg); color: var(--rise-color) }
.pill.sell { background: var(--fall-bg); color: var(--fall-color) }
.pill.conflict { background: light-dark(#fff3db, #3f2f12); color: light-dark(#9a6100, #ffd480) }
.date, .meta { margin: 0; font-size: 13px; color: var(--muted) }
.evidence-details summary { cursor: pointer; font-size: 13px; color: var(--accent) }
.evidence-line { margin: 6px 0 4px; font-size: 13px }
.card-actions, .actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center }
.block-hint { font-size: 12px; color: light-dark(#9a3412, #fdba74) }
.empty-note { margin: 0; padding: 16px; border: 1px dashed var(--border); border-radius: 10px; color: var(--muted); text-align: center }
.msg-error { margin: 0; color: light-dark(#b42318, #ff9b9b) }
.msg-ok { margin: 0; color: var(--accent) }
button { font: inherit; min-height: 38px; padding: 6px 12px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); cursor: pointer }
button.mini { min-height: 34px; padding: 4px 10px; font-size: 13px }
button.primary { background: var(--action-bg, #315ed0); border-color: transparent; color: #fff; font-weight: 600 }
</style>
