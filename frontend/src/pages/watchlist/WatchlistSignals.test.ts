import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import MomentumSignalsTab from './MomentumSignalsTab.vue'
import HoldingsSellSignalsTab from './HoldingsSellSignalsTab.vue'
import { deltaVsMedian, forwardReturnLabel, excludeSummaryText } from './signalView'
import { useWatchlistStore } from '../../stores/watchlist'
import * as signalsApi from '../../api/signals'
import * as quickActions from '../../components/quickActions'

vi.mock('../../api/signals', () => ({
  fetchMomentumSignals: vi.fn(),
  fetchMomentumReviews: vi.fn(),
  fetchPositionSignals: vi.fn(),
}))

function createTestRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/watchlist', component: { template: '<div/>' } },
      { path: '/market/:id', component: { template: '<div/>' } },
      { path: '/portfolio', component: { template: '<div/>' } },
      { path: '/simulation', component: { template: '<div/>' } },
    ],
  })
}

beforeEach(() => {
  vi.resetAllMocks()
})

it('computes honest review deltas and forward labels', () => {
  expect(deltaVsMedian('2.50', '1.00')?.text).toBe('+1.50 百分点')
  expect(deltaVsMedian('0.50', '1.20')?.text).toBe('-0.70 百分点')
  expect(forwardReturnLabel(null, 'ABNORMAL_JUMP')).toBe('异常跳变剔除')
  expect(forwardReturnLabel(null, 'MISSING')).toBe('缺失/停牌')
  expect(excludeSummaryText({ suspended: 3, abnormalJump: 2 })).toContain('停牌 3')
})

it('renders steady vs overheated tiers, review section, and adds stock to watchlist', async () => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const watch = useWatchlistStore()
  watch.items = []
  const addSpy = vi.spyOn(watch, 'add').mockImplementation(async (id) => {
    const created = { instrumentId: id, createdAt: '2026-12-27T00:00:00Z' }
    watch.items = [created]
    return created
  })
  vi.mocked(signalsApi.fetchMomentumSignals).mockResolvedValue({
    state: 'DONE',
    version: 'momentum-signals-v1',
    basisNote: 'RAW',
    stRuleNote: 'ST',
    tradeDate: '2026-12-25',
    finishedAt: '2026-12-27T00:00:00Z',
    scanned: 100,
    participated: 90,
    excluded: 10,
    excludeReasons: { suspended: 5, abnormalJump: 5 },
    minAmountWan: 5000,
    excludeSt: true,
    sortBy: 'score',
    steady: [{
      instrumentId: 'SH600030', name: '中信证券', board: 'MAIN', stCurrentName: false,
      tradeDate: '2026-12-25', participated: true, excludeReason: null,
      close: '25.236', ret1d: '1.25', ret5d: '4.50', ret10d: '6.00', ret20d: '8.20', ret60d: '12.00',
      avgAmount5Yuan: '150000000', volRatio5v20: '1.5', ma5: '25', ma10: '24', ma20: '23', ma60: '22',
      dif: '0.2', dea: '0.1', macd: '0.2', rsi14: '60', highClose20: '25.3', highClose60: '26',
      drawdown20Pct: '0.2', drawdown60Pct: '2.9', abnormalJump: false, recentJumpDate: null,
      momentumScore: 95, breakdown: { trend: 30, shortMomentum: 25, position: 25, volumePrice: 15 },
      tier: 'STEADY', positiveTags: ['均线多头排列'], riskTags: [], weakTags: [],
    }],
    overheated: [{
      instrumentId: 'SZ000001', name: '平安银行', board: 'MAIN', stCurrentName: false,
      tradeDate: '2026-12-25', participated: true, excludeReason: null,
      close: '12.10', ret1d: '8.50', ret5d: '18.20', ret10d: '20', ret20d: '22', ret60d: '25',
      avgAmount5Yuan: '200000000', volRatio5v20: '3.8', ma5: '11', ma10: '10', ma20: '9', ma60: '8',
      dif: '0.5', dea: '0.2', macd: '0.6', rsi14: '78.4', highClose20: '12.1', highClose60: '12.1',
      drawdown20Pct: '0', drawdown60Pct: '0', abnormalJump: false, recentJumpDate: null,
      momentumScore: 76, breakdown: { trend: 30, shortMomentum: 12, position: 20, volumePrice: 14 },
      tier: 'OVERHEATED', positiveTags: [], riskTags: ['短线偏热', 'RSI偏高'], weakTags: ['RSI_OVERBOUGHT'],
    }],
  })
  vi.mocked(signalsApi.fetchMomentumReviews).mockResolvedValue([{
    tradeDate: '2026-12-11', sourceKind: 'BACKFILL_PIT', scannedCount: 100, participatedCount: 90,
    excludedCount: 10, steadyCount: 1, overheatedCount: 0,
    eval5dDate: '2026-12-18', eval5dMarketMedian: '1.20', eval5dMarketCount: 85,
    eval5dSteadyMean: '0.40', eval5dSteadyWinRate: '40.00', eval5dSteadyValid: 1,
    eval5dOverheatedMean: '-1.50', eval5dOverheatedValid: 0,
    eval10dDate: null, eval10dMarketMedian: null, eval10dMarketCount: null,
    eval10dSteadyMean: null, eval10dSteadyWinRate: null, eval10dSteadyValid: null,
    eval10dOverheatedMean: null, eval10dOverheatedValid: null,
    steadyItems: [], overheatedItems: [],
  }])

  const orderSpy = vi.spyOn(quickActions, 'openQuickOrder').mockImplementation(() => {})
  const router = createTestRouter()
  await router.push('/watchlist?tab=momentum')
  const w = mount(MomentumSignalsTab, { props: { owner: 'u1' }, global: { plugins: [pinia, router] } })
  try {
    await flushPromises()
    expect(w.get('[data-test="steady-group"]').text()).toContain('中信证券')
    expect(w.get('[data-test="steady-group"]').text()).toContain('25.24')
    expect(w.get('[data-test="overheated-group"]').text()).toContain('短线偏热')
    expect(w.get('[data-test="momentum-reviews"]').text()).toContain('-0.80 百分点')
    await w.get('.btn-primary-soft').trigger('click')
    await flushPromises()
    expect(addSpy).toHaveBeenCalledWith('SH600030')
    expect(w.get('.btn-primary-soft').text()).toBe('已在自选')
    await w.get('[data-test="steady-group"] .btn-buy-soft').trigger('click')
    expect(orderSpy).toHaveBeenCalledWith({ instrumentId: 'SH600030', name: '中信证券', close: '25.236', side: 1 })
    expect(w.get('[data-test="overheated-group"]').find('.btn-buy-soft').exists()).toBe(false)
  } finally {
    w.unmount()
  }
})

it('renders holding sell signals, opens prefilled draft without auto-order, and handles empty watch neutrals', async () => {
  const pinia = createPinia()
  setActivePinia(pinia)
  const orderSpy = vi.spyOn(quickActions, 'openQuickOrder').mockImplementation(() => {})
  vi.mocked(signalsApi.fetchPositionSignals).mockResolvedValue({
    source: 'SIM',
    tradeDate: '2026-12-25',
    basisNote: 'RAW',
    marketUnavailable: false,
    marketMessage: '',
    thresholds: { takeProfitPct: '20', stopLossPct: '-8', drawdown20Pct: '10' },
    counts: { high: 1, medium: 0, watch: 0, review: 0, unavailable: 0, ok: 0 },
    items: [{
      instrumentId: 'SH600030', name: '中信证券', source: 'SIM', owned: true,
      quantity: '300', frozenSellQty: '100', availableSellQty: '200',
      averageCost: '28.00', close: '25.00', tradeDate: '2026-12-25', profitPct: '-10.71',
      ret1d: '-2.00', ret5d: '-5.00', ret20d: '-8.00', drawdown20Pct: '11.20', rsi14: '36',
      abnormalJump: false, recentJumpDate: null, level: 'HIGH', summary: '触发 2 项关注信号：触及止损参考线',
      triggers: [{ code: 'STOP_LOSS', label: '触及止损参考线', level: 'HIGH', detail: '当前浮动盈亏 -10.71% ≤ 默认止损线 -8%' }],
    }],
  })
  const router = createTestRouter()
  await router.push('/watchlist?tab=sell-signals&source=SIM')
  const w = mount(HoldingsSellSignalsTab, { props: { owner: 'u1', initialSource: 'SIM' }, global: { plugins: [pinia, router] } })
  try {
    await flushPromises()
    expect(w.text()).toContain('300 / 200 / 100 股')
    expect(w.text()).toContain('触及止损参考线')
    await w.get('.btn-sell-soft').trigger('click')
    expect(orderSpy).toHaveBeenCalledWith({ instrumentId: 'SH600030', name: '中信证券', close: '25.00', side: -1 })
  } finally {
    w.unmount()
  }
})
