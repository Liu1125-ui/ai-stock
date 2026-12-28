<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import InfoTip from '../../components/InfoTip.vue'
import PageState from '../../components/PageState.vue'
import { stockRoute } from '../../router/listContext'
import { useWatchlistStore } from '../../stores/watchlist'
import { useCompareTray } from '../../stores/compareTray'
import { openQuickOrder } from '../../components/quickActions'
import {
  fetchMomentumReviews,
  fetchMomentumSignals,
  type MomentumSignalsResponse,
  type MomentumSnapshotReview,
  type StockSignal,
} from '../../api/signals'
import {
  boardLabel,
  deltaVsMedian,
  excludeSummaryText,
  forwardReturnLabel,
  signalAmount,
  signalPct,
  signalPrice,
  signalToneClass,
  sourceKindLabel,
} from './signalView'

const props = defineProps<{ owner: string }>()
const emit = defineEmits<{ watchlistChanged: [] }>()

const route = useRoute()
const watchlist = useWatchlistStore()
const compareTray = useCompareTray()

const board = ref('')
const excludeSt = ref(true)
const minAmountWan = ref(5000)
const sortBy = ref('score')

const data = ref<MomentumSignalsResponse | null>(null)
const reviews = ref<MomentumSnapshotReview[]>([])
const loading = ref(false)
const reviewLoading = ref(false)
const error = ref('')
const reviewError = ref('')
const busyId = ref('')
const actionMsg = ref('')

let seq = 0
let pollTimer: ReturnType<typeof setTimeout> | undefined

const savedSet = computed(() => new Set(watchlist.items.map((item) => item.instrumentId)))
const excludeText = computed(() => excludeSummaryText(data.value?.excludeReasons))

function clearPoll() {
  if (pollTimer !== undefined) {
    clearTimeout(pollTimer)
    pollTimer = undefined
  }
}

async function loadSignals(silent = false) {
  if (!props.owner) return
  clearPoll()
  const turn = ++seq
  if (!silent) loading.value = true
  error.value = ''
  try {
    const resp = await fetchMomentumSignals({
      board: board.value || undefined,
      excludeSt: excludeSt.value,
      minAmountWan: minAmountWan.value,
      sortBy: sortBy.value,
      limit: 20,
    })
    if (turn !== seq) return
    data.value = resp
    if (resp.state === 'RUNNING' || resp.state === 'IDLE') {
      pollTimer = setTimeout(() => {
        void loadSignals(true)
      }, 3000)
    }
  } catch (e) {
    if (turn === seq) {
      error.value = (e as Error).message || '动量榜单读取失败，请重试。'
    }
  } finally {
    if (turn === seq) loading.value = false
  }
}

async function loadReviews() {
  if (!props.owner) return
  reviewLoading.value = true
  reviewError.value = ''
  try {
    reviews.value = await fetchMomentumReviews(10)
  } catch (e) {
    reviewError.value = (e as Error).message || '历史复盘读取失败。'
  } finally {
    reviewLoading.value = false
  }
}

async function addWatch(instrumentId: string) {
  if (busyId.value || savedSet.value.has(instrumentId)) return
  busyId.value = instrumentId
  actionMsg.value = ''
  try {
    await watchlist.add(instrumentId)
    actionMsg.value = `已将 ${instrumentId} 加入自选`
    emit('watchlistChanged')
  } catch (e) {
    actionMsg.value = (e as Error).message || '加入自选失败'
  } finally {
    busyId.value = ''
  }
}

function canQuickBuy(instrumentId: string) {
  return /^(SH|SZ)[0-9]{6}$/i.test(instrumentId.trim())
}

function openBuyDraft(item: StockSignal) {
  openQuickOrder({
    instrumentId: item.instrumentId,
    name: item.name,
    close: item.close,
    side: 1,
  })
}

function refreshAll() {
  void loadSignals()
  void loadReviews()
}

watch([board, excludeSt, minAmountWan, sortBy], () => {
  void loadSignals()
})

watch(
  () => props.owner,
  (owner) => {
    clearPoll()
    data.value = null
    reviews.value = []
    error.value = ''
    reviewError.value = ''
    actionMsg.value = ''
    if (owner) refreshAll()
  },
)

onMounted(() => {
  if (props.owner) refreshAll()
})

onBeforeUnmount(() => {
  seq++
  clearPoll()
})
</script>

<template>
  <section class="signals-tab" aria-label="走势偏强观察">
    <div class="tab-head">
      <div>
        <div class="title-line">
          <h2>走势偏强观察（涨幅动量候选）</h2>
          <InfoTip label="评分规则与口径说明">
            <p>基于已发布未复权（RAW）历史日线计算，非实时，不构成买卖建议。</p>
            <p>100 分透明权重：中期趋势 30 分（20日/60日涨幅、均线多头）+ 短期动量 25 分（5日/1日温和走强；单日 ≥7% 或 5日 &gt;15% 降权并标为过热警示）+ 位置动能 25 分（站稳 MA20、MACD 多头、RSI14 50–70）+ 量价配合 20 分（温和放量、收阳或回踩企稳）。</p>
            <p>按板块常规涨跌幅上限检测疑似除权除息/异常跳变并默认剔除。</p>
          </InfoTip>
        </div>
        <p class="subtitle">
          <template v-if="data?.tradeDate">
            参考交易日 {{ data.tradeDate }} · 参与 {{ data.participated }} 只 · 剔除 {{ data.excluded }} 只
            <template v-if="excludeText">（{{ excludeText }}）</template>
          </template>
          <template v-else>
            {{ data?.basisNote || '基于已发布未复权历史日线 · 仅供辅助观察，不构成买卖建议' }}
          </template>
        </p>
      </div>
      <button type="button" class="btn-outline" :disabled="loading" @click="refreshAll">
        {{ loading ? '加载中…' : '刷新榜单' }}
      </button>
    </div>

    <div class="filter-bar">
      <label>
        板块
        <select v-model="board" aria-label="筛选板块">
          <option value="">全部</option>
          <option value="MAIN">主板</option>
          <option value="CHINEXT">创业板</option>
          <option value="STAR">科创板</option>
        </select>
      </label>
      <label>
        最低5日均额
        <select v-model.number="minAmountWan" aria-label="最低5日均额">
          <option :value="5000">5,000 万</option>
          <option :value="10000">1 亿</option>
          <option :value="30000">3 亿</option>
          <option :value="0">不限</option>
        </select>
      </label>
      <label>
        排序
        <select v-model="sortBy" aria-label="排序方式">
          <option value="score">综合动量分</option>
          <option value="ret5d">近 5 日涨幅</option>
          <option value="ret20d">近 20 日涨幅</option>
          <option value="ret1d">当日涨幅</option>
          <option value="amount">近 5 日均额</option>
        </select>
      </label>
      <label class="checkbox-label">
        <input v-model="excludeSt" type="checkbox" />
        剔除当前 ST/*ST
      </label>
    </div>

    <p v-if="actionMsg" role="status" class="action-toast">{{ actionMsg }}</p>

    <PageState v-if="error && !data" kind="error" :message="error" action-label="重试" @action="loadSignals()" />
    <p v-else-if="error" role="alert" class="warn-strip">
      {{ error }}（已保留上次结果）
      <button type="button" class="inline-btn" @click="loadSignals()">重试</button>
    </p>

    <PageState
      v-if="!error && (!data || ((data.state === 'RUNNING' || data.state === 'IDLE') && !data.steady.length && !data.overheated.length))"
      kind="loading"
      message="正在扫描全市场日线并计算动量指标（首次计算约需数秒）…"
    />
    <PageState
      v-else-if="data?.state === 'FAILED' && !data.steady.length && !data.overheated.length"
      kind="error"
      message="全市场动量扫描暂未完成，请稍后重试。"
      action-label="重新扫描"
      @action="loadSignals()"
    />

    <template v-else-if="data">
      <section class="group-card" data-test="steady-group">
        <div class="group-head">
          <h3>稳健走强观察 <span class="count-pill">{{ data.steady.length }}</span></h3>
          <span class="group-hint">得分 ≥ 70 且无短线过热/追高警示标签</span>
        </div>

        <p v-if="!data.steady.length" class="empty-line">当前筛选条件下没有符合稳健走强观察的股票，可放宽成交额或切换板块。</p>
        <div v-else class="signal-list">
          <article v-for="item in data.steady" :key="item.instrumentId" class="signal-row">
            <div class="stock-col">
              <div class="stock-title">
                <router-link :to="stockRoute('/market/' + item.instrumentId, route.fullPath)" class="stock-name">
                  {{ item.name }}
                </router-link>
                <span class="board-pill">{{ boardLabel(item.board) }}</span>
              </div>
              <span class="stock-code">{{ item.instrumentId }}</span>
              <div v-if="item.positiveTags.length" class="tag-list">
                <span v-for="tag in item.positiveTags" :key="tag" class="tag positive">{{ tag }}</span>
              </div>
            </div>

            <div class="metrics-col">
              <div class="metric-cell">
                <span class="m-label">收盘价</span>
                <strong class="m-val num" :title="item.close ?? undefined">{{ signalPrice(item.close) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">当日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret1d)">{{ signalPct(item.ret1d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">5日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret5d)">{{ signalPct(item.ret5d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">20日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret20d)">{{ signalPct(item.ret20d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">5日均额</span>
                <strong class="m-val num">{{ signalAmount(item.avgAmount5Yuan) }}</strong>
              </div>
            </div>

            <div class="score-col">
              <div class="score-top">
                <span class="m-label">动量分</span>
                <strong class="num score-num">{{ item.momentumScore ?? '—' }}</strong>
              </div>
              <div class="score-bar" aria-hidden="true">
                <span class="score-fill" :style="{ width: (item.momentumScore ?? 0) + '%' }" />
              </div>
              <small v-if="item.breakdown" class="score-sub">
                趋势{{ item.breakdown.trend }} · 短线{{ item.breakdown.shortMomentum }} · 动能{{ item.breakdown.position }} · 量价{{ item.breakdown.volumePrice }}
              </small>
            </div>

            <div class="ops-col">
              <div class="ops-row">
                <button
                  type="button"
                  class="btn-primary-soft"
                  :disabled="busyId === item.instrumentId || savedSet.has(item.instrumentId)"
                  @click="addWatch(item.instrumentId)"
                >
                  {{ savedSet.has(item.instrumentId) ? '已在自选' : '加入自选' }}
                </button>
                <button
                  type="button"
                  class="btn-ghost"
                  @click="compareTray.toggle(item.instrumentId, item.name)"
                >
                  {{ compareTray.has(item.instrumentId) ? '移出对比' : '+ 对比' }}
                </button>
              </div>
              <button
                v-if="canQuickBuy(item.instrumentId)"
                type="button"
                class="btn-buy-soft"
                title="打开模拟限价委托草稿（预填收盘价，需手动确认提交，不自动下单）"
                @click="openBuyDraft(item)"
              >
                模拟买入
              </button>
            </div>
          </article>
        </div>
      </section>

      <details class="group-card overheated-group" data-test="overheated-group">
        <summary class="group-head clickable">
          <h3>强势偏热警示 <span class="count-pill warn">{{ data.overheated.length }}</span></h3>
          <span class="group-hint">短期涨幅较大（5日 &gt; 15% 或当日 ≥ 7% 或 RSI14 ≥ 70），谨防高位回调</span>
        </summary>
        <p v-if="!data.overheated.length" class="empty-line">当前筛选条件下无强势偏热标的。</p>
        <div v-else class="signal-list compact-top">
          <article v-for="item in data.overheated" :key="item.instrumentId" class="signal-row is-warn">
            <div class="stock-col">
              <div class="stock-title">
                <router-link :to="stockRoute('/market/' + item.instrumentId, route.fullPath)" class="stock-name">
                  {{ item.name }}
                </router-link>
                <span class="board-pill">{{ boardLabel(item.board) }}</span>
              </div>
              <span class="stock-code">{{ item.instrumentId }}</span>
              <div class="tag-list">
                <span v-for="tag in item.riskTags" :key="tag" class="tag warn">{{ tag }}</span>
              </div>
            </div>
            <div class="metrics-col">
              <div class="metric-cell">
                <span class="m-label">收盘价</span>
                <strong class="m-val num">{{ signalPrice(item.close) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">当日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret1d)">{{ signalPct(item.ret1d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">5日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret5d)">{{ signalPct(item.ret5d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">20日</span>
                <strong class="m-val num" :class="signalToneClass(item.ret20d)">{{ signalPct(item.ret20d) }}</strong>
              </div>
              <div class="metric-cell">
                <span class="m-label">RSI14</span>
                <strong class="m-val num">{{ item.rsi14 ? Number(item.rsi14).toFixed(1) : '—' }}</strong>
              </div>
            </div>
            <div class="ops-col">
              <button
                type="button"
                class="btn-outline"
                :disabled="busyId === item.instrumentId || savedSet.has(item.instrumentId)"
                @click="addWatch(item.instrumentId)"
              >
                {{ savedSet.has(item.instrumentId) ? '已在自选' : '加入观察' }}
              </button>
            </div>
          </article>
        </div>
      </details>
    </template>

    <section class="group-card review-group" data-test="momentum-reviews">
      <div class="group-head">
        <div>
          <h3>历史观察榜单与事后复盘</h3>
          <span class="group-hint">按点时历史快照核验后续 5/10 个交易日真实涨跌，并与同日全市场可比中位数对照；跑输同样照实展示。</span>
        </div>
        <button type="button" class="btn-outline" :disabled="reviewLoading" @click="loadReviews">
          {{ reviewLoading ? '读取中…' : '刷新复盘' }}
        </button>
      </div>
      <p v-if="reviewError" role="alert" class="warn-strip">{{ reviewError }}</p>
      <p v-else-if="!reviews.length && !reviewLoading" class="empty-line">暂无历史快照记录，等待全市场首次扫描完成后自动归档与回放。</p>
      <div v-else class="review-list">
        <details v-for="rev in reviews" :key="rev.tradeDate" class="review-card">
          <summary class="review-summary">
            <div class="rev-date">
              <strong>{{ rev.tradeDate }}</strong>
              <span class="source-pill">{{ sourceKindLabel(rev.sourceKind) }}</span>
              <span class="rev-sub">稳健 {{ rev.steadyCount }} · 偏热 {{ rev.overheatedCount }}</span>
            </div>
            <div class="rev-metrics">
              <div class="rev-box">
                <span class="m-label">5日后稳健均值 / 市场中位数</span>
                <span class="num">
                  <template v-if="rev.eval5dDate">
                    <strong :class="signalToneClass(rev.eval5dSteadyMean)">{{ signalPct(rev.eval5dSteadyMean) }}</strong>
                    <span class="sep">vs</span>
                    <span :class="signalToneClass(rev.eval5dMarketMedian)">{{ signalPct(rev.eval5dMarketMedian) }}</span>
                    <span v-if="deltaVsMedian(rev.eval5dSteadyMean, rev.eval5dMarketMedian)" class="delta-pill" :class="deltaVsMedian(rev.eval5dSteadyMean, rev.eval5dMarketMedian)!.tone">
                      {{ deltaVsMedian(rev.eval5dSteadyMean, rev.eval5dMarketMedian)!.text }}
                    </span>
                  </template>
                  <template v-else>待到期</template>
                </span>
              </div>
              <div class="rev-box">
                <span class="m-label">10日后稳健均值 / 市场中位数</span>
                <span class="num">
                  <template v-if="rev.eval10dDate">
                    <strong :class="signalToneClass(rev.eval10dSteadyMean)">{{ signalPct(rev.eval10dSteadyMean) }}</strong>
                    <span class="sep">vs</span>
                    <span :class="signalToneClass(rev.eval10dMarketMedian)">{{ signalPct(rev.eval10dMarketMedian) }}</span>
                    <span v-if="deltaVsMedian(rev.eval10dSteadyMean, rev.eval10dMarketMedian)" class="delta-pill" :class="deltaVsMedian(rev.eval10dSteadyMean, rev.eval10dMarketMedian)!.tone">
                      {{ deltaVsMedian(rev.eval10dSteadyMean, rev.eval10dMarketMedian)!.text }}
                    </span>
                  </template>
                  <template v-else>待到期</template>
                </span>
              </div>
            </div>
          </summary>

          <div class="rev-detail">
            <p class="rev-caption">
              <template v-if="rev.eval5dDate">
                5日核验至 {{ rev.eval5dDate }}（稳健胜率 {{ rev.eval5dSteadyWinRate ?? '—' }}%，有效 {{ rev.eval5dSteadyValid ?? 0 }} 只；偏热均值 {{ signalPct(rev.eval5dOverheatedMean) }}；市场样本 {{ rev.eval5dMarketCount ?? 0 }} 只）
              </template>
              <template v-else>5日核验尚未到期。</template>
              <template v-if="rev.eval10dDate">
                · 10日核验至 {{ rev.eval10dDate }}（稳健胜率 {{ rev.eval10dSteadyWinRate ?? '—' }}%，有效 {{ rev.eval10dSteadyValid ?? 0 }} 只；偏热均值 {{ signalPct(rev.eval10dOverheatedMean) }}）
              </template>
            </p>
            <div v-if="rev.steadyItems.length" class="rev-items">
              <div v-for="item in rev.steadyItems" :key="item.instrumentId" class="rev-item-row">
                <span class="rank">#{{ item.rankNo }}</span>
                <router-link :to="'/market/' + item.instrumentId" class="rev-stock">{{ item.displayName }} <small>{{ item.instrumentId }}</small></router-link>
                <span class="num">基准 {{ signalPrice(item.baseClose) }}</span>
                <span class="num">分 {{ item.momentumScore }}</span>
                <span class="num" :class="signalToneClass(item.fwd5dReturn)">5日 {{ forwardReturnLabel(item.fwd5dReturn, item.fwd5dStatus) }}</span>
                <span class="num" :class="signalToneClass(item.fwd10dReturn)">10日 {{ forwardReturnLabel(item.fwd10dReturn, item.fwd10dStatus) }}</span>
              </div>
            </div>
          </div>
        </details>
      </div>
    </section>
  </section>
</template>

<style scoped>
.signals-tab { display: flex; flex-direction: column; gap: 14px }
.tab-head { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 10px 14px }
.title-line { display: flex; align-items: center; gap: 4px }
h2 { margin: 0; font-size: 19px; color: var(--ink) }
h3 { margin: 0; font-size: 15px; display: inline-flex; align-items: center; gap: 6px; color: var(--ink) }
.subtitle { margin: 3px 0 0; font-size: 12.5px; color: var(--muted) }
.filter-bar {
  display: flex; flex-wrap: wrap; align-items: center; gap: 10px 14px;
  padding: 10px 12px; border: 1px solid var(--border); border-radius: 10px; background: var(--canvas);
}
.filter-bar label { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; color: var(--muted) }
.filter-bar select {
  font: inherit; font-size: 13px; padding: 5px 8px; min-height: 34px;
  border: 1px solid var(--border); border-radius: 6px; background: var(--surface); color: var(--ink);
}
.checkbox-label { cursor: pointer; color: var(--ink) }
.action-toast { margin: 0; padding: 6px 12px; border-radius: 8px; background: color-mix(in srgb, var(--accent) 10%, transparent); color: var(--accent); font-size: 13px }
.warn-strip { margin: 0; padding: 8px 12px; border-radius: 8px; background: var(--canvas); border-left: 3px solid #d97706; font-size: 13px; color: var(--ink) }
.inline-btn { margin-left: 8px; border: 1px solid var(--border); background: var(--surface); border-radius: 6px; padding: 2px 10px; cursor: pointer; color: var(--accent) }
.group-card { border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; background: var(--surface) }
.overheated-group { border-inline-start: 3px solid light-dark(#d97706, #f59e0b) }
.group-head { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 6px 12px; margin-bottom: 10px }
.group-head.clickable { cursor: pointer; margin-bottom: 0; list-style: none }
.group-head.clickable::-webkit-details-marker { display: none }
.group-hint { font-size: 12px; color: var(--muted) }
.count-pill { padding: 1px 7px; border-radius: 999px; font-size: 11.5px; background: color-mix(in srgb, var(--accent) 12%, transparent); color: var(--accent) }
.count-pill.warn { background: color-mix(in srgb, #d97706 16%, transparent); color: light-dark(#9a3412, #fdba74) }
.empty-line { margin: 8px 0 0; font-size: 13px; color: var(--muted) }
.signal-list { display: flex; flex-direction: column; gap: 10px }
.compact-top { margin-top: 12px }
.signal-row {
  display: grid; grid-template-columns: minmax(170px, 1.4fr) minmax(240px, 2fr) minmax(130px, 1fr) auto;
  gap: 12px; align-items: center; padding: 12px; border: 1px solid var(--border); border-radius: 10px; background: light-dark(white, #172231);
}
.signal-row.is-warn { grid-template-columns: minmax(170px, 1.4fr) minmax(240px, 2fr) auto; background: color-mix(in srgb, #d97706 4%, light-dark(white, #172231)) }
.stock-title { display: flex; align-items: center; gap: 6px; flex-wrap: wrap }
.stock-name { font-weight: 700; font-size: 15px; color: var(--ink); text-decoration: none }
.stock-name:hover { color: var(--accent); text-decoration: underline }
.board-pill { font-size: 11px; padding: 1px 6px; border-radius: 4px; background: var(--canvas); color: var(--muted) }
.stock-code { font-size: 12px; color: var(--muted); display: block }
.tag-list { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 4px }
.tag { font-size: 11px; padding: 1px 6px; border-radius: 999px }
.tag.positive { background: color-mix(in srgb, var(--accent) 10%, transparent); color: var(--accent) }
.tag.warn { background: color-mix(in srgb, #d97706 16%, transparent); color: light-dark(#9a3412, #fdba74) }
.metrics-col { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 6px }
.metric-cell { display: flex; flex-direction: column; gap: 2px; min-width: 0 }
.m-label { font-size: 11px; color: var(--muted); white-space: nowrap }
.m-val { font-size: 13.5px; color: var(--ink) }
.num { font-variant-numeric: tabular-nums }
.is-rise { color: var(--rise-color, #d93025) }
.is-fall { color: var(--fall-color, #188038) }
.is-flat { color: var(--muted) }
.score-col { display: flex; flex-direction: column; gap: 4px }
.score-top { display: flex; justify-content: space-between; align-items: baseline }
.score-num { font-size: 16px; color: var(--accent) }
.score-bar { height: 6px; border-radius: 999px; background: var(--canvas); overflow: hidden }
.score-fill { display: block; height: 100%; background: var(--accent); border-radius: 999px }
.score-sub { font-size: 10.5px; color: var(--muted) }
.ops-col { display: flex; flex-direction: column; gap: 6px; align-items: stretch; min-width: 156px }
.signal-row.is-warn .ops-col { min-width: auto; align-items: flex-end }
.ops-row { display: flex; gap: 6px; justify-content: flex-end }
.ops-row > button { flex: 1; white-space: nowrap }
button { font: inherit; font-size: 13px; min-height: 36px; padding: 4px 11px; border-radius: 7px; cursor: pointer }
button:disabled { opacity: 0.55; cursor: default }
.btn-outline { border: 1px solid var(--border); background: var(--surface); color: var(--ink) }
.btn-primary-soft { border: 1px solid color-mix(in srgb, var(--accent) 40%, var(--border)); background: color-mix(in srgb, var(--accent) 10%, var(--surface)); color: var(--accent); font-weight: 600 }
.btn-buy-soft {
  border: 1px solid color-mix(in srgb, var(--rise-color, #d93025) 40%, var(--border));
  background: var(--rise-bg, color-mix(in srgb, #d93025 8%, var(--surface)));
  color: var(--rise-color, #d93025);
  font-weight: 600;
  white-space: nowrap;
}
.btn-buy-soft:hover { border-color: var(--rise-color, #d93025) }
.btn-ghost { border: 1px solid var(--border); background: transparent; color: var(--muted) }
.review-list { display: flex; flex-direction: column; gap: 8px }
.review-card { border: 1px solid var(--border); border-radius: 10px; background: light-dark(white, #172231); overflow: hidden }
.review-summary {
  display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 16px;
  padding: 10px 12px; cursor: pointer;
}
.rev-date { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 8px }
.source-pill { font-size: 11px; padding: 1px 6px; border-radius: 999px; background: var(--canvas); color: var(--muted) }
.rev-sub { font-size: 12px; color: var(--muted) }
.rev-metrics { display: flex; flex-wrap: wrap; gap: 10px 18px }
.rev-box { display: flex; flex-direction: column; gap: 2px; font-size: 13px }
.sep { margin: 0 5px; color: var(--muted); font-size: 11.5px }
.delta-pill { margin-left: 6px; font-size: 11.5px; font-weight: 600 }
.rev-detail { padding: 10px 12px 12px; border-top: 1px solid var(--border); background: var(--canvas) }
.rev-caption { margin: 0 0 8px; font-size: 12px; color: var(--muted) }
.rev-items { display: flex; flex-direction: column; gap: 4px }
.rev-item-row {
  display: grid; grid-template-columns: 36px minmax(140px, 1.4fr) repeat(4, minmax(84px, 1fr));
  gap: 8px; align-items: center; font-size: 12.5px; padding: 4px 6px; border-radius: 6px; background: var(--surface);
}
.rank { color: var(--muted); font-weight: 600 }
.rev-stock { color: var(--ink); text-decoration: none; font-weight: 600 }
.rev-stock small { color: var(--muted); font-weight: 400 }
@media (max-width: 960px) {
  .signal-row, .signal-row.is-warn { grid-template-columns: 1fr; gap: 10px }
  .ops-col, .signal-row.is-warn .ops-col { align-items: flex-start; min-width: 0 }
  .ops-row { justify-content: flex-start; width: 100%; max-width: 240px }
  .btn-buy-soft { width: 100%; max-width: 240px }
  .rev-item-row { grid-template-columns: 32px 1fr 1fr; }
}
@media (max-width: 560px) {
  .metrics-col { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
</style>
