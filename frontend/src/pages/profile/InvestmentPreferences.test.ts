import { beforeEach, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { ApiError } from '../../api/auth'
import {
  getInvestmentPreferences,
  resetInvestmentPreferences,
  saveInvestmentPreferences,
  skipInvestmentPreferenceOnboarding,
  type InvestmentPreferenceView,
} from '../../api/investmentPreferences'
import { getPreferences as getGlobalAlertPreferences } from '../../api/alerts'
import { useAuthStore } from '../../stores/auth'
import { useInvestmentPreferencesStore } from '../../stores/investmentPreferences'
import InvestmentPreferences from './InvestmentPreferences.vue'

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

vi.mock('../../api/alerts', () => ({
  getPreferences: vi.fn(),
}))

function makeView(overrides: Partial<InvestmentPreferenceView> = {}): InvestmentPreferenceView {
  const templates = [
    {
      code: 'CONSERVATIVE' as const,
      templateVersion: 'strategy-template-v1',
      label: '稳健型',
      description: '控波动',
      buySummary: '30/30/40',
      sellSummary: '15/6/6',
      dataRequirements: ['RAW 日线'],
      editableNotes: ['可修改'],
      defaults: {
        styleTemplate: 'CONSERVATIVE' as const,
        templateVersion: 'strategy-template-v1',
        horizon: 'MEDIUM_LONG' as const,
        customHoldDays: 60,
        reviewCycleDays: 20,
        entryBias: 'RIGHT' as const,
        leftBudgetPct: 0,
        rightBudgetPct: 100,
        maxSingleStockPct: 15,
        indicators: ['MA', 'MACD', 'RSI', 'VOLUME'] as ('MA' | 'MACD' | 'RSI' | 'VOLUME' | 'PREDICTION_5D')[],
        notifyInApp: true,
        notifyEmail: false,
        dailyDigest: true,
        quietHoursEnabled: false,
        quietStartHour: 22,
        quietEndHour: 8,
        notifyFrequency: 'DAILY' as const,
        defaultBuyRules: { tranchePcts: [30, 30, 40], minIntervalDays: 5, useTrendConfirm: true, usePullback: false, predictionOptional: true },
        defaultSellRules: { takeProfitPct: 15, trailingDrawdownPct: 6, stopLossPct: 6, maxHoldDays: 60, techSellEnabled: true },
      },
    },
    {
      code: 'BALANCED' as const,
      templateVersion: 'strategy-template-v1',
      label: '均衡型',
      description: '兼顾收益与风险',
      buySummary: '40/30/20/10',
      sellSummary: '20/8/8',
      dataRequirements: ['RAW 日线', '五日预测可选'],
      editableNotes: ['可修改'],
      defaults: {
        styleTemplate: 'BALANCED' as const,
        templateVersion: 'strategy-template-v1',
        horizon: 'SWING' as const,
        customHoldDays: 20,
        reviewCycleDays: 10,
        entryBias: 'HYBRID' as const,
        leftBudgetPct: 40,
        rightBudgetPct: 60,
        maxSingleStockPct: 25,
        indicators: ['MA', 'MACD', 'RSI', 'VOLUME', 'PREDICTION_5D'] as ('MA' | 'MACD' | 'RSI' | 'VOLUME' | 'PREDICTION_5D')[],
        notifyInApp: true,
        notifyEmail: false,
        dailyDigest: true,
        quietHoursEnabled: false,
        quietStartHour: 22,
        quietEndHour: 8,
        notifyFrequency: 'DAILY' as const,
        defaultBuyRules: { tranchePcts: [40, 30, 20, 10], minIntervalDays: 3, useTrendConfirm: true, usePullback: true, predictionOptional: true },
        defaultSellRules: { takeProfitPct: 20, trailingDrawdownPct: 8, stopLossPct: 8, maxHoldDays: 20, techSellEnabled: true },
      },
    },
  ]
  return {
    ...templates[1].defaults,
    onboardingState: 'PENDING',
    emailVerified: false,
    customized: false,
    revision: 1,
    updatedAt: '2026-12-28T05:00:00Z',
    disclaimer: '仅用于模拟体验',
    templates,
    indicatorCatalog: [
      { code: 'MA', label: '均线', dependency: 'RAW 日线', window: '60日', status: 'AVAILABLE', statusNote: '可用', unavailableReason: null },
      { code: 'MACD', label: 'MACD', dependency: 'RAW 日线', window: '35日', status: 'AVAILABLE', statusNote: '可用', unavailableReason: null },
      { code: 'RSI', label: 'RSI14', dependency: 'RAW 日线', window: '15日', status: 'AVAILABLE', statusNote: '可用', unavailableReason: null },
      { code: 'VOLUME', label: '成交量', dependency: 'RAW 日线', window: '20日', status: 'AVAILABLE', statusNote: '可用', unavailableReason: null },
      { code: 'PREDICTION_5D', label: 'Transformer 五日预测', dependency: '五日预测快照', window: '5日', status: 'EXPERIMENTAL', statusNote: '实验参考', unavailableReason: '不可用时可继续配置其他指标' },
    ],
    ...overrides,
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.clearAllMocks()
  vi.mocked(getGlobalAlertPreferences).mockResolvedValue({
    emailEnabled: false,
    revision: 1,
    emailVerified: false,
    deliveryAvailability: 'NOT_ENABLED',
  })
})

function setupAuth(userId: string) {
  const auth = useAuthStore()
  auth.profile = {
    userId,
    nickname: '测试',
    email: 't@example.test',
    role: 'USER',
    emailVerified: false,
    experimentAllowed: false,
    avatarStyle: 'default',
    revision: 1,
  } as typeof auth.profile
  return auth
}

it('shows template diff preview and keeps original draft when canceled', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView())
  setupAuth('u-1')
  const w = mount(InvestmentPreferences)
  await flushPromises()

  expect(w.get('[data-test="investment-pref-summary"]').text()).toContain('均衡型')
  await w.get('[data-test="preview-template-CONSERVATIVE"]').trigger('click')
  const diff = w.get('[data-test="template-diff-panel"]')
  expect(diff.text()).toContain('稳健型')
  expect(diff.text()).toContain('投资风格')

  await w.get('[data-test="template-diff-cancel"]').trigger('click')
  expect(w.find('[data-test="template-diff-panel"]').exists()).toBe(false)
  expect(w.get('[data-test="investment-pref-summary"]').text()).toContain('均衡型')
  expect(saveInvestmentPreferences).not.toHaveBeenCalled()
  w.unmount()
})

it('blocks save when hybrid budgets exceed 100% and disables email when unverified', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView({ emailVerified: false }))
  setupAuth('u-1')
  const w = mount(InvestmentPreferences)
  await flushPromises()

  expect((w.get('[data-test="notify-email"]').element as HTMLInputElement).disabled).toBe(true)
  expect(w.get('[data-test="indicator-item-PREDICTION_5D"]').text()).toContain('不可用时可继续配置其他指标')

  await w.get('[data-test="left-budget-input"]').setValue('70')
  await w.get('[data-test="right-budget-input"]').setValue('50')
  expect(w.get('[data-test="hybrid-budget-sum"]').text()).toContain('120%')

  await w.get('[data-test="investment-pref-save"]').trigger('click')
  await flushPromises()
  expect(w.get('[data-test="investment-pref-error"]').text()).toContain('不超过 100%')
  expect(saveInvestmentPreferences).not.toHaveBeenCalled()
  w.unmount()
})

it('preserves user draft on revision conflict and clears store on account switch', async () => {
  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView({ emailVerified: true, revision: 2 }))
  vi.mocked(saveInvestmentPreferences).mockRejectedValue(new ApiError('REVISION_CONFLICT', '版本冲突', 409))
  const auth = setupAuth('u-1')
  const store = useInvestmentPreferencesStore()
  const w = mount(InvestmentPreferences)
  await flushPromises()

  await w.get('[data-test="single-stock-cap-input"]').setValue('18')
  await w.get('[data-test="investment-pref-save"]').trigger('click')
  await flushPromises()

  expect(w.get('[data-test="revision-conflict-banner"]').text()).toContain('当前草稿已保留')
  expect((w.get('[data-test="single-stock-cap-input"]').element as HTMLInputElement).value).toBe('18')

  vi.mocked(getInvestmentPreferences).mockResolvedValue(makeView({ styleTemplate: 'CONSERVATIVE', revision: 1 }))
  auth.profile = { ...auth.profile!, userId: 'u-2' }
  await flushPromises()

  expect(store.owner).toBe('u-2')
  expect(w.get('[data-test="investment-pref-summary"]').text()).toContain('稳健型')
  expect(resetInvestmentPreferences).not.toHaveBeenCalled()
  expect(skipInvestmentPreferenceOnboarding).not.toHaveBeenCalled()
  w.unmount()
})
