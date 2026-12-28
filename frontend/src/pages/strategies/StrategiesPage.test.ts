import { beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { getInvestmentPreferences, type InvestmentPreferenceView } from '../../api/investmentPreferences'
import { getPreferences as getGlobalAlertPreferences } from '../../api/alerts'
import {
  createOrderDraftFromSignal,
  getStrategyCapabilities,
  listReviewSnapshots,
  listSnapshotExplanations,
  listStrategies,
  listStrategyBatches,
  listStrategyExecutions,
  listStrategyPlans,
  listStrategySignals,
  listThesisReviews,
  getStrategyStats,
  previewSnapshotExplanation,
} from '../../api/strategies'
import { useAuthStore } from '../../stores/auth'
import StrategiesPage from './StrategiesPage.vue'

vi.mock('../../api/investmentPreferences', async () => {
  const actual = await vi.importActual<typeof import('../../api/investmentPreferences')>('../../api/investmentPreferences')
  return {
    ...actual,
    getInvestmentPreferences: vi.fn(),
    saveInvestmentPreferences: vi.fn(),
    resetInvestmentPreferences: vi.fn(),
    skipInvestmentPreferenceOnboarding: vi.fn(),
  }
})
vi.mock('../../api/alerts', () => ({ getPreferences: vi.fn() }))
const routerPush = vi.hoisted(() => vi.fn())
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush, replace: vi.fn() }),
  useRoute: () => ({ query: {} }),
  matchedRouteKey: Symbol('matched'),
  onBeforeRouteLeave: vi.fn(),
}))
vi.mock('../../api/strategies', async () => {
  const actual = await vi.importActual<typeof import('../../api/strategies')>('../../api/strategies')
  return {
    ...actual,
    listStrategies: vi.fn(),
    listStrategySignals: vi.fn(),
    createOrderDraftFromSignal: vi.fn(),
    listStrategyBatches: vi.fn(),
    listStrategyPlans: vi.fn(),
    listStrategyExecutions: vi.fn(),
    listThesisReviews: vi.fn(),
    getStrategyStats: vi.fn(),
    listReviewSnapshots: vi.fn(),
    listSnapshotExplanations: vi.fn(),
    previewSnapshotExplanation: vi.fn(),
    getStrategyCapabilities: vi.fn(),
  }
})

function makeView(state: 'PENDING' | 'SAVED' | 'SKIPPED'): InvestmentPreferenceView {
  return {
    styleTemplate: 'BALANCED',
    templateVersion: 'strategy-template-v1',
    horizon: 'SWING',
    customHoldDays: 20,
    reviewCycleDays: 10,
    entryBias: 'HYBRID',
    leftBudgetPct: 40,
    rightBudgetPct: 60,
    maxSingleStockPct: 25,
    indicators: ['MA', 'MACD', 'RSI', 'VOLUME'],
    notifyInApp: true,
    notifyEmail: false,
    dailyDigest: true,
    quietHoursEnabled: false,
    quietStartHour: 22,
    quietEndHour: 8,
    notifyFrequency: 'DAILY',
    defaultBuyRules: { tranchePcts: [40, 30, 20, 10], minIntervalDays: 3, useTrendConfirm: true, usePullback: true, predictionOptional: true },
    defaultSellRules: { takeProfitPct: 20, trailingDrawdownPct: 8, stopLossPct: 8, maxHoldDays: 20, techSellEnabled: true },
    onboardingState: state,
    emailVerified: true,
    customized: false,
    revision: 1,
    updatedAt: null,
    disclaimer: '仅用于模拟体验',
    templates: [],
    indicatorCatalog: [],
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.clearAllMocks()
  vi.mocked(getGlobalAlertPreferences).mockResolvedValue({
    emailEnabled: false, revision: 1, emailVerified: true, deliveryAvailability: 'NOT_ENABLED',
  })
  vi.mocked(listStrategies).mockResolvedValue([])
  vi.mocked(listStrategySignals).mockResolvedValue([])
  vi.mocked(listStrategyBatches).mockResolvedValue([])
  vi.mocked(listStrategyPlans).mockResolvedValue([])
  vi.mocked(listStrategyExecutions).mockResolvedValue([])
  vi.mocked(listThesisReviews).mockResolvedValue([])
  vi.mocked(listReviewSnapshots).mockResolvedValue([])
  vi.mocked(listSnapshotExplanations).mockResolvedValue([])
  vi.mocked(getStrategyStats).mockResolvedValue({
    strategyId: 's-1', triggerCount: 0, executedCount: 0, executionRatePct: '样本不足',
    closedTrades: 0, winningTrades: 0, winRatePct: '样本不足', profitFactor: '样本不足',
    avgHoldDays: '样本不足', totalFeesFen: 0, realizedPnlFen: 0, attributionNote: '隔离测试',
  })
  vi.mocked(getStrategyCapabilities).mockResolvedValue({
    status: 'BLOCKED_BY_DATA',
    message: '估值止盈暂不可自动触发',
    availableNow: ['pe_ttm'],
    missingDependencies: ['缺少历史 PE/PB 序列'],
  })
  const auth = useAuthStore()
  auth.profile = {
    userId: 'u-1', nickname: '小明', email: 'm@example.test',
    role: 'USER', emailVerified: true, experimentAllowed: false, avatarStyle: 'default', revision: 1,
  } as typeof auth.profile
})

it('shows onboarding wizard when preferences are PENDING', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('PENDING'))
  const w = mount(StrategiesPage, { global: { stubs: { 'router-link': true } } })
  await flushPromises()
  expect(w.find('[data-test="strategies-wizard-card"]').exists()).toBe(true)
  expect(w.text()).toContain('初始化你的投资偏好')
  w.unmount()
})

it('shows tabs, strategy manager, signals, and honest BLOCKED_BY_DATA capability panel when SAVED', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('SAVED'))
  const w = mount(StrategiesPage, { global: { stubs: { 'router-link': { template: '<a><slot/></a>' } } } })
  await flushPromises()
  expect(w.find('[data-test="strategies-overview"]').exists()).toBe(true)
  expect(w.get('[data-test="strategies-overview"]').text()).toContain('均衡型')

  await w.get('[data-test="tab-manage"]').trigger('click')
  await flushPromises()
  expect(w.find('[data-test="strategy-manager-panel"]').exists()).toBe(true)

  await w.get('[data-test="tab-signals"]').trigger('click')
  await flushPromises()
  expect(w.find('[data-test="strategy-signals-panel"]').exists()).toBe(true)

  await w.get('[data-test="tab-capabilities"]').trigger('click')
  await flushPromises()
  expect(w.get('[data-test="strategy-capabilities-panel"]').text()).toContain('数据受阻')
  expect(w.get('[data-test="strategy-capabilities-panel"]').text()).toContain('缺少历史 PE/PB 序列')

  await w.get('[data-test="tab-overview"]').trigger('click')
  await w.get('[data-test="toggle-edit-preferences"]').trigger('click')
  expect(w.find('[data-test="strategies-wizard-card"]').exists()).toBe(true)
  w.unmount()
})

it('hides edit button for archived strategies and shows readonly hint (H02/B02)', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('SAVED'))
  vi.mocked(listStrategies).mockResolvedValue([{
    strategyId: 'arch-1', name: '归档测试', scopeType: 'INSTRUMENTS', targetIds: ['SH600036'],
    bucket: 'FLEXIBLE', status: 'ARCHIVED', currentVersion: 2, revision: 3, templateSource: 'CUSTOM',
    templateVersion: 'strategy-template-v1',
    entryPlan: { planKind: 'TRANCHE', budgetFen: 1000000, tranche: { budgetFen: 1000000, tranchePcts: [40, 30, 20, 10], minIntervalDays: 3, endDate: null }, grid: null, dca: null, cooldownDays: 2 },
    exitPlan: { fixedTakeProfitPct: 20, fixedTakeProfitSellPct: 100, tieredTakeProfit: [], trailingActivationPct: 0, trailingDrawdownPct: 8, fixedStopLossPriceFen: null, fixedStopLossPct: 8, maxLossAmountFen: null, techSellMaDeadCross: true, techSellMacdDeadCross: true, techSellRsiFromHigh: null, techSellBreakRecentLow: false, techSellVolumeDrop: false, maxHoldTradingDays: 20, remindOnPredictionVerified: true },
    riskLimits: { maxTotalPositionPct: 80, minCashReservePct: 20, maxSingleStockPct: 25, maxIndustryPct: 40, dailyMaxBuyFen: null, dailyMaxTrades: null, maxConsecutiveAddOns: null, maxDrawdownStopBuyPct: 10, consecutiveLossCooldownCount: 3, cooldownTradingDays: 2 },
    conditionTree: { rootLogic: 'ALL', groups: [{ logic: 'ALL', conditions: [{ field: 'ma5CrossMa20', op: 'EQ', threshold: 1, unit: 'BOOL', windowDays: 20 }] }] },
    holdThesis: null, effectiveAt: null, updatedAt: null,
  }])
  const w = mount(StrategiesPage, { global: { stubs: { 'router-link': { template: '<a><slot/></a>' } } } })
  await flushPromises()
  await w.get('[data-test="tab-manage"]').trigger('click')
  await flushPromises()
  expect(w.find('[data-test="edit-strategy-btn"]').exists()).toBe(false)
  expect(w.find('[data-test="archived-readonly-hint"]').exists()).toBe(true)
  w.unmount()
})

it('shows unknown eligible count for legacy batches and empty attribution state (H06/E07)', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('SAVED'))
  vi.mocked(listStrategyBatches).mockResolvedValue([])
  const wEmpty = mount(StrategiesPage, { global: { stubs: { 'router-link': { template: '<a><slot/></a>' } } } })
  await flushPromises()
  await wEmpty.get('[data-test="tab-review"]').trigger('click')
  await flushPromises()
  expect(wEmpty.get('[data-test="strategy-batches-empty"]').text()).toContain('暂无可确认归属的历史批次')
  wEmpty.unmount()

  vi.mocked(listStrategyBatches).mockResolvedValue([{
    batchId: 'legacy-1', triggerSource: 'USER_MANUAL', tradeDate: '2026-12-25', state: 'DONE',
    eligibleCount: 0, eligibleRecorded: false, eligibleStrategyCount: null,
    checkedCount: 2, triggeredCount: 0, pendingDataCount: 0, failedCount: 0,
    durationMs: 10, errorSummary: null, failureUnit: 'USER', metricsVersion: 'legacy-pre-v29',
    startedAt: null, finishedAt: null,
  }])
  const wLegacy = mount(StrategiesPage, { global: { stubs: { 'router-link': { template: '<a><slot/></a>' } } } })
  await flushPromises()
  await wLegacy.get('[data-test="tab-review"]').trigger('click')
  await flushPromises()
  expect(wLegacy.get('[data-test="strategy-batches-card"]').text()).toContain('符合策略数未记录')
  expect(wLegacy.get('[data-test="strategy-batches-card"]').text()).toContain('核对 2 个标的')
  wLegacy.unmount()
})

it('switches immutable review snapshot versions and binds AI preview strictly to selected revision (F09/G05)', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('SAVED'))
  vi.mocked(listStrategies).mockResolvedValue([{
    strategyId: 's-1', name: '混合策略', scopeType: 'INSTRUMENTS', targetIds: ['SH600036'],
    bucket: 'FLEXIBLE', status: 'ACTIVE', currentVersion: 1, revision: 1, templateSource: 'CUSTOM',
    templateVersion: 'strategy-template-v1',
    entryPlan: { planKind: 'SINGLE', budgetFen: 2000000, tranche: null, grid: null, dca: null, cooldownDays: 0, entryBias: 'HYBRID', leftBudgetPct: 40, rightBudgetPct: 60 },
    exitPlan: { fixedTakeProfitPct: 20, fixedTakeProfitSellPct: 100, tieredTakeProfit: [], trailingActivationPct: 0, trailingDrawdownPct: 8, fixedStopLossPriceFen: null, fixedStopLossPct: 8, maxLossAmountFen: null, techSellMaDeadCross: true, techSellMacdDeadCross: true, techSellRsiFromHigh: null, techSellBreakRecentLow: false, techSellVolumeDrop: false, maxHoldTradingDays: 20, remindOnPredictionVerified: true },
    riskLimits: { maxTotalPositionPct: 80, minCashReservePct: 20, maxSingleStockPct: 25, maxIndustryPct: 40, dailyMaxBuyFen: null, dailyMaxTrades: null, maxConsecutiveAddOns: null, maxDrawdownStopBuyPct: 10, consecutiveLossCooldownCount: 3, cooldownTradingDays: 2 },
    conditionTree: { rootLogic: 'ALL', groups: [{ logic: 'ALL', budgetSide: 'LEFT', conditions: [{ field: 'rsi14', op: 'LT', threshold: 35, unit: 'SCORE', windowDays: 14, budgetSide: 'LEFT' }] }] },
    holdThesis: null, effectiveAt: null, updatedAt: null,
  }])
  vi.mocked(listReviewSnapshots).mockResolvedValue([
    {
      snapshotId: 'snap-v2', strategyId: 's-1', strategyVersion: 1, reviewDate: '2026-12-28',
      revisionNo: 2, previousSnapshotId: 'snap-v1', revisionReason: '手续费更正', state: 'COMPLETE',
      calcVersion: 'daily-review-v1', inputHash: 'h2', marketVersionId: 'm1',
      summary: { triggerCount: 1, executedSignalCount: 1, executionRatePct: '100.00%', closedTrades: 1, winningTrades: 1, winRatePct: '100.00%', totalFeesFen: 2100, realizedPnlFen: 17900, floatingPnlFen: 0, endingCashFen: 1017900, valuationComplete: true, missingReasons: [], signalIds: [], orderIds: [], executionIds: [] },
      hasNewerRevision: false, latestRevisionNo: 2, createdAt: null,
    },
    {
      snapshotId: 'snap-v1', strategyId: 's-1', strategyVersion: 1, reviewDate: '2026-12-28',
      revisionNo: 1, previousSnapshotId: null, revisionReason: '首次生成', state: 'COMPLETE',
      calcVersion: 'daily-review-v1', inputHash: 'h1', marketVersionId: 'm1',
      summary: { triggerCount: 1, executedSignalCount: 1, executionRatePct: '100.00%', closedTrades: 1, winningTrades: 1, winRatePct: '100.00%', totalFeesFen: 1100, realizedPnlFen: 18900, floatingPnlFen: 0, endingCashFen: 1018900, valuationComplete: true, missingReasons: [], signalIds: [], orderIds: [], executionIds: [] },
      hasNewerRevision: true, latestRevisionNo: 2, createdAt: null,
    },
  ])
  vi.mocked(previewSnapshotExplanation).mockResolvedValue({
    targetType: 'REVIEW_SNAPSHOT', targetId: 'snap-v1', snapshotId: 'snap-v1', revisionNo: 1,
    hasNewerSnapshot: true, latestRevisionNo: 2, factSummary: '已实现净盈亏 189.00 元',
    aiConfigured: false, consentRequired: true, statusMessage: '请先确认', aiStatus: 'AWAITING_CONSENT',
  })
  const w = mount(StrategiesPage, { global: { stubs: { 'router-link': { template: '<a><slot/></a>' } } } })
  await flushPromises()
  await w.get('[data-test="tab-review"]').trigger('click')
  await flushPromises()
  await w.get('[data-test="snapshot-version-select"]').setValue('snap-v1')
  await flushPromises()
  expect(w.get('[data-test="snapshot-newer-banner"]').text()).toContain('有更新版本')
  expect(w.get('[data-test="snapshot-detail"]').text()).toContain('189.00 元')
  await w.get('[data-test="preview-snapshot-explain-btn"]').trigger('click')
  await flushPromises()
  expect(previewSnapshotExplanation).toHaveBeenCalledWith(expect.objectContaining({ snapshotId: 'snap-v1', revisionNo: 1, consent: false }))
  expect(w.get('[data-test="snapshot-explain-box"]').text()).toContain('189.00 元')
  w.unmount()
})

it('offers independent simulation for archived signals and keeps the current strategy draft linked', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView('SAVED'))
  const base = { currentVersion: 2 } 
  vi.mocked(listStrategies).mockResolvedValue([
    { ...base, strategyId: 'archived', status: 'ARCHIVED' },
    { ...base, strategyId: 'active', status: 'ACTIVE' },
  ] as Awaited<ReturnType<typeof listStrategies>>)
  const signal = { strategyVersion: 2, status: 'TRIGGERED', readState: 'READ', evidence: {}, tradeDate: '2026-12-28' } as const
  vi.mocked(listStrategySignals).mockResolvedValue([
    { ...signal, signalId: 'buy', strategyId: 'archived', instrumentId: 'SH600036', direction: 'BUY' },
    { ...signal, signalId: 'sell', strategyId: 'active', instrumentId: 'SZ300921', direction: 'SELL' },
  ] as Awaited<ReturnType<typeof listStrategySignals>>)
  vi.mocked(createOrderDraftFromSignal).mockResolvedValue({
    instrumentId: 'SZ300921', side: 'SELL', suggestedQty: 100, strategyId: 'active', signalId: 'sell',
  } as Awaited<ReturnType<typeof createOrderDraftFromSignal>>)
  const w = mount(StrategiesPage, { global: { stubs: { 'router-link': true } } })
  await flushPromises()
  await w.get('[data-test="tab-signals"]').trigger('click')
  await flushPromises()
  expect(w.get('[data-test="signal-draft-blocked-reason"]').text()).toContain('已归档')
  expect(w.findAll('[data-test="strategy-linked-order"]')).toHaveLength(1)
  await w.get('[data-test="strategy-manual-order"]').trigger('click')
  expect(createOrderDraftFromSignal).not.toHaveBeenCalled()
  expect(routerPush).toHaveBeenLastCalledWith({ path: '/simulation', query: {
    tab: 'trade', instrumentId: 'SH600036', side: 'BUY', from: 'strategy-signal',
  } })
  await w.get('[data-test="strategy-linked-order"]').trigger('click')
  await flushPromises()
  expect(createOrderDraftFromSignal).toHaveBeenCalledWith('sell')
  expect(routerPush).toHaveBeenLastCalledWith({ path: '/simulation', query: {
    tab: 'trade', instrumentId: 'SZ300921', side: 'SELL', qty: '100', strategyId: 'active', signalId: 'sell',
  } })
  w.unmount()
})
