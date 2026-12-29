<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import InfoTip from '../../components/InfoTip.vue'
import PageState from '../../components/PageState.vue'
import { stockRoute } from '../../router/listContext'
import { openQuickAlert, openQuickOrder } from '../../components/quickActions'
import {
  fetchPositionSignals,
  type HoldingSignal,
  type PositionSignalSource,
  type PositionSignalsResponse,
} from '../../api/signals'
import { levelLabel, signalPct, signalPrice, signalToneClass } from './signalView'

const props = defineProps<{ owner: string; initialSource?: PositionSignalSource }>()
const route = useRoute()

const source = ref<PositionSignalSource>(props.initialSource || 'REAL')
const data = ref<PositionSignalsResponse | null>(null)
const loading = ref(false)
const error = ref('')
let seq = 0
let pollTimer: number | null = null
let pollCount = 0
const MAX_POLLS = 20

function stopPolling() {
  if (pollTimer !== null) {
    window.clearTimeout(pollTimer)
    pollTimer = null
  }
}

onUnmounted(stopPolling)

async function load(isPoll = false) {
  if (!props.owner) return
  if (!isPoll) {
    stopPolling()
    pollCount = 0
  }
  const turn = ++seq
  loading.value = true
  error.value = ''
  try {
    const resp = await fetchPositionSignals(source.value)
    if (turn === seq) {
      data.value = resp
      if (resp.marketUnavailable && pollCount < MAX_POLLS) {
        pollCount++
        stopPolling()
        pollTimer = window.setTimeout(() => void load(true), 3000)
      } else {
        stopPolling()
      }
    }
  } catch (e) {
    if (turn === seq) error.value = (e as Error).message || '持仓卖出信号读取失败，请重试。'
  } finally {
    if (turn === seq) loading.value = false
  }
}

watch(
  [() => props.owner, source],
  ([owner]) => {
    if (owner) void load()
    else data.value = null
  },
  { immediate: true },
)

const isWatchSource = computed(() => source.value === 'WATCH')
const emptyText = computed(() => {
  if (source.value === 'REAL') return '当前「我的持仓」为空，录入持仓或启用组合账本后即可评估止盈止损与转弱信号。'
  if (source.value === 'SIM') return '当前「模拟持仓」为空，可在模拟账户登记流水或成交委托后再来查看。'
  return '当前还没有自选股，可前往「走势偏强观察」添加。'
})

function openSellDraft(item: HoldingSignal) {
  openQuickOrder({
    instrumentId: item.instrumentId,
    name: item.name,
    close: item.close,
    side: -1,
  })
}

function openAlertDraft(item: HoldingSignal) {
  openQuickAlert({
    instrumentId: item.instrumentId,
    name: item.name,
    close: item.close,
    cost: item.averageCost,
  })
}
</script>

<template>
  <section class="sell-tab" aria-label="持仓卖出观察">
    <div class="tab-head">
      <div>
        <div class="title-line">
          <h2>持仓卖出与转弱观察</h2>
          <InfoTip label="判定阈值与说明">
            <p>使用固定默认阈值：止盈参考线 +20%、止损参考线 -8%、距 20 日收盘高点回撤 10%。</p>
            <p>遇疑似除权除息/异常跳变或停牌时不直接触发止损；「自选转弱观察」仅作中性技术提示，不对未持有股票标注“可抛售”。点击“预填模拟卖出”只打开草稿，绝不自动下单。</p>
          </InfoTip>
        </div>
        <p class="subtitle">
          默认阈值：止盈 +20% · 止损 -8% · 20日高点回撤 10%
          <template v-if="data?.tradeDate"> · 行情截至 {{ data.tradeDate }}</template>
        </p>
      </div>
      <button type="button" class="btn-outline" :disabled="loading" @click="load()">
        {{ loading ? '核对中…' : '刷新信号' }}
      </button>
    </div>

    <div class="source-switch" role="group" aria-label="选择数据源">
      <button type="button" :aria-pressed="source === 'REAL'" @click="source = 'REAL'">我的持仓</button>
      <button type="button" :aria-pressed="source === 'SIM'" @click="source = 'SIM'">模拟持仓</button>
      <button type="button" :aria-pressed="source === 'WATCH'" @click="source = 'WATCH'">自选转弱观察（未持有）</button>
    </div>

    <p v-if="data?.marketUnavailable" role="status" class="warn-strip">
      {{ data.marketMessage }}
      <button type="button" class="inline-btn" @click="load()">重试</button>
    </p>
    <PageState v-if="error && !data" kind="error" :message="error" action-label="重试" @action="load()" />
    <p v-else-if="error" role="alert" class="warn-strip">
      {{ error }}
      <button type="button" class="inline-btn" @click="load()">重试</button>
    </p>

    <PageState v-if="loading && !data" kind="loading" message="正在核对持仓与最新日线指标…" />

    <template v-else-if="data">
      <div v-if="data.items.length" class="counts-strip">
        <span v-if="!isWatchSource" class="cnt high">高关注 {{ data.counts.high }}</span>
        <span v-if="!isWatchSource" class="cnt medium">中关注 {{ data.counts.medium }}</span>
        <span class="cnt review">需核对 {{ data.counts.review }}</span>
        <span class="cnt watch">观察 {{ data.counts.watch }}</span>
        <span class="cnt muted">无法评估 {{ data.counts.unavailable }}</span>
        <span class="cnt ok">暂未触发 {{ data.counts.ok }}</span>
      </div>

      <section v-if="!data.items.length" class="empty-box">
        <p>{{ emptyText }}</p>
        <div class="empty-links">
          <router-link v-if="source === 'REAL'" to="/portfolio">前往我的持仓</router-link>
          <router-link v-else-if="source === 'SIM'" to="/simulation">前往模拟账户</router-link>
          <router-link v-else to="/watchlist?tab=momentum">去走势偏强观察挑选</router-link>
        </div>
      </section>

      <div v-else class="holding-list">
        <article
          v-for="item in data.items"
          :key="item.instrumentId"
          class="holding-card"
          :class="'lvl-' + item.level.toLowerCase()"
        >
          <header class="card-head">
            <div class="title-group">
              <span class="level-badge" :class="'lvl-' + item.level.toLowerCase()">
                {{ item.owned ? levelLabel(item.level) : (item.level === 'WATCH' ? '技术观察' : levelLabel(item.level)) }}
              </span>
              <router-link :to="stockRoute('/market/' + item.instrumentId, route.fullPath)" class="stock-name">
                {{ item.name }}
              </router-link>
              <span class="stock-code">{{ item.instrumentId }}</span>
            </div>
            <div class="head-ops">
              <router-link :to="stockRoute('/market/' + item.instrumentId, route.fullPath)" class="link-op">看日线</router-link>
              <button v-if="item.owned" type="button" class="btn-outline" @click="openAlertDraft(item)">设预警</button>
              <button
                v-if="item.owned && item.source === 'SIM'"
                type="button"
                class="btn-sell-soft"
                :disabled="Number(item.availableSellQty) <= 0"
                @click="openSellDraft(item)"
              >
                {{ Number(item.availableSellQty) > 0 ? '预填模拟卖出' : '无可卖股数' }}
              </button>
            </div>
          </header>

          <div class="kv-grid">
            <div>
              <span class="m-label">收盘价</span>
              <strong class="num">{{ signalPrice(item.close) }}</strong>
            </div>
            <div v-if="item.owned">
              <span class="m-label">平均成本</span>
              <strong class="num">{{ item.averageCost ? signalPrice(item.averageCost) : '未填写' }}</strong>
            </div>
            <div v-if="item.owned">
              <span class="m-label">浮动盈亏</span>
              <strong class="num" :class="signalToneClass(item.profitPct)">{{ item.profitPct != null ? signalPct(item.profitPct) : '—' }}</strong>
            </div>
            <div v-if="item.owned">
              <span class="m-label">{{ item.source === 'SIM' ? '持仓 / 可卖 / 冻结' : '持仓数量' }}</span>
              <strong class="num">
                <template v-if="item.source === 'SIM'">
                  {{ item.quantity }} / {{ item.availableSellQty }} / {{ item.frozenSellQty }} 股
                </template>
                <template v-else>{{ item.quantity }} 股</template>
              </strong>
            </div>
            <div>
              <span class="m-label">距20日高点回撤</span>
              <strong class="num">{{ item.drawdown20Pct != null ? Number(item.drawdown20Pct).toFixed(2) + '%' : '—' }}</strong>
            </div>
            <div>
              <span class="m-label">5日 / 20日涨跌</span>
              <strong class="num">
                <span :class="signalToneClass(item.ret5d)">{{ signalPct(item.ret5d) }}</span>
                <span class="sep">/</span>
                <span :class="signalToneClass(item.ret20d)">{{ signalPct(item.ret20d) }}</span>
              </strong>
            </div>
          </div>

          <p class="summary-line">{{ item.summary }}</p>

          <ul v-if="item.triggers.length" class="trigger-list">
            <li v-for="t in item.triggers" :key="t.code">
              <span class="t-label">{{ t.label }}</span>
              <span class="t-detail">{{ t.detail }}</span>
            </li>
          </ul>
        </article>
      </div>
    </template>
  </section>
</template>

<style scoped>
.sell-tab { display: flex; flex-direction: column; gap: 14px }
.tab-head { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 10px 14px }
.title-line { display: flex; align-items: center; gap: 4px }
h2 { margin: 0; font-size: 19px; color: var(--ink) }
.subtitle { margin: 3px 0 0; font-size: 12.5px; color: var(--muted) }
.source-switch { display: flex; flex-wrap: wrap; gap: 8px }
.source-switch button {
  font: inherit; font-size: 13.5px; padding: 7px 14px; min-height: 38px;
  border: 1px solid var(--border); border-radius: 999px; background: var(--surface); color: var(--ink); cursor: pointer;
}
.source-switch button[aria-pressed='true'] {
  background: var(--accent); border-color: var(--accent); color: white; font-weight: 600;
}
.counts-strip { display: flex; flex-wrap: wrap; gap: 8px }
.cnt { font-size: 12.5px; font-weight: 600; padding: 3px 10px; border-radius: 999px; background: var(--canvas); color: var(--ink) }
.cnt.high { background: color-mix(in srgb, #dc2626 14%, transparent); color: light-dark(#b42318, #fca5a5) }
.cnt.medium { background: color-mix(in srgb, #d97706 14%, transparent); color: light-dark(#9a3412, #fdba74) }
.cnt.review { background: color-mix(in srgb, #7c3aed 14%, transparent); color: light-dark(#5b21b6, #ddd6fe) }
.cnt.watch { background: color-mix(in srgb, var(--accent) 12%, transparent); color: var(--accent) }
.cnt.muted { color: var(--muted) }
.cnt.ok { color: light-dark(#166534, #86efac) }
.warn-strip { margin: 0; padding: 8px 12px; border-radius: 8px; background: var(--canvas); border-left: 3px solid #d97706; font-size: 13px }
.inline-btn { margin-left: 8px; border: 1px solid var(--border); background: var(--surface); border-radius: 6px; padding: 2px 10px; cursor: pointer; color: var(--accent) }
.empty-box { padding: 26px 18px; border: 1px dashed var(--border); border-radius: 12px; text-align: center; color: var(--muted) }
.empty-links { margin-top: 10px }
.empty-links a { color: var(--accent); font-weight: 600 }
.holding-list { display: flex; flex-direction: column; gap: 10px }
.holding-card {
  border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; background: light-dark(white, #172231);
}
.holding-card.lvl-high { border-inline-start: 4px solid #dc2626 }
.holding-card.lvl-medium { border-inline-start: 4px solid #d97706 }
.holding-card.lvl-review { border-inline-start: 4px solid #7c3aed }
.holding-card.lvl-watch { border-inline-start: 4px solid var(--accent) }
.card-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; margin-bottom: 10px }
.title-group { display: flex; align-items: center; gap: 8px; flex-wrap: wrap }
.level-badge { font-size: 11.5px; font-weight: 700; padding: 2px 8px; border-radius: 999px; background: var(--canvas); color: var(--muted) }
.level-badge.lvl-high { background: color-mix(in srgb, #dc2626 14%, transparent); color: light-dark(#b42318, #fca5a5) }
.level-badge.lvl-medium { background: color-mix(in srgb, #d97706 14%, transparent); color: light-dark(#9a3412, #fdba74) }
.level-badge.lvl-review { background: color-mix(in srgb, #7c3aed 14%, transparent); color: light-dark(#5b21b6, #ddd6fe) }
.level-badge.lvl-watch { background: color-mix(in srgb, var(--accent) 12%, transparent); color: var(--accent) }
.stock-name { font-size: 15px; font-weight: 700; color: var(--ink); text-decoration: none }
.stock-code { font-size: 12px; color: var(--muted) }
.head-ops { display: flex; align-items: center; gap: 8px; flex-wrap: wrap }
.link-op { font-size: 13px; color: var(--accent); text-decoration: none }
button { font: inherit; font-size: 13px; min-height: 34px; padding: 4px 10px; border-radius: 7px; cursor: pointer }
button:disabled { opacity: 0.55; cursor: default }
.btn-outline { border: 1px solid var(--border); background: var(--surface); color: var(--ink) }
.btn-sell-soft { border: 1px solid color-mix(in srgb, #dc2626 35%, var(--border)); background: color-mix(in srgb, #dc2626 8%, var(--surface)); color: light-dark(#b42318, #fca5a5); font-weight: 600 }
.kv-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); gap: 8px 12px }
.kv-grid > div { display: flex; flex-direction: column; gap: 2px }
.m-label { font-size: 11px; color: var(--muted) }
.num { font-variant-numeric: tabular-nums }
.sep { margin: 0 4px; color: var(--muted) }
.is-rise { color: var(--rise-color, #d93025) }
.is-fall { color: var(--fall-color, #188038) }
.is-flat { color: var(--muted) }
.summary-line { margin: 10px 0 0; font-size: 13px; color: var(--ink) }
.trigger-list { margin: 8px 0 0; padding: 8px 12px 8px 26px; border-radius: 8px; background: var(--canvas); display: flex; flex-direction: column; gap: 4px; font-size: 12.5px }
.t-label { font-weight: 700; color: var(--ink); margin-right: 6px }
.t-detail { color: var(--muted) }
</style>
