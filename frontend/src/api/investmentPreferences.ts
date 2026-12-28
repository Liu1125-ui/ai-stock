import { request } from './auth'

export type StyleTemplateCode = 'CONSERVATIVE' | 'BALANCED' | 'AGGRESSIVE' | 'LONG_TERM' | 'CUSTOM'
export type InvestmentHorizon = 'SHORT' | 'SWING' | 'MEDIUM_LONG' | 'LONG' | 'CUSTOM'
export type EntryBias = 'LEFT' | 'RIGHT' | 'HYBRID'
export type IndicatorCode = 'MA' | 'MACD' | 'RSI' | 'VOLUME' | 'PREDICTION_5D'
export type NotifyFrequency = 'IMMEDIATE' | 'DAILY' | 'DIGEST_ONLY'
export type InvestmentOnboardingState = 'PENDING' | 'SAVED' | 'SKIPPED'

export interface BuyDefaults {
  tranchePcts: number[]
  minIntervalDays: number
  useTrendConfirm: boolean
  usePullback: boolean
  predictionOptional: boolean
}

export interface SellDefaults {
  takeProfitPct: number
  trailingDrawdownPct: number
  stopLossPct: number
  maxHoldDays: number
  techSellEnabled: boolean
}

export interface PreferenceDraft {
  styleTemplate: StyleTemplateCode
  horizon: InvestmentHorizon
  customHoldDays: number
  reviewCycleDays: number
  entryBias: EntryBias
  leftBudgetPct: number
  rightBudgetPct: number
  maxSingleStockPct: number
  indicators: IndicatorCode[]
  notifyInApp: boolean
  notifyEmail: boolean
  dailyDigest: boolean
  quietHoursEnabled: boolean
  quietStartHour: number
  quietEndHour: number
  notifyFrequency: NotifyFrequency
  defaultBuyRules: BuyDefaults
  defaultSellRules: SellDefaults
}

export interface PreferenceDefaults extends PreferenceDraft {
  templateVersion: string
}

export interface StyleTemplate {
  code: StyleTemplateCode
  templateVersion: string
  label: string
  description: string
  buySummary: string
  sellSummary: string
  dataRequirements: string[]
  editableNotes: string[]
  defaults: PreferenceDefaults
}

export interface IndicatorMeta {
  code: IndicatorCode
  label: string
  dependency: string
  window: string
  status: 'AVAILABLE' | 'EXPERIMENTAL' | 'UNAVAILABLE'
  statusNote: string
  unavailableReason: string | null
}

export interface InvestmentPreferenceView extends PreferenceDraft {
  templateVersion: string
  onboardingState: InvestmentOnboardingState
  emailVerified: boolean
  customized: boolean
  revision: number
  updatedAt: string | null
  disclaimer: string
  templates: StyleTemplate[]
  indicatorCatalog: IndicatorMeta[]
}

export interface InvestmentPreferenceInput extends PreferenceDraft {
  revision: number
}

export interface PreferenceDiffRow {
  field: string
  before: string
  after: string
}

export const HORIZON_OPTIONS: { value: InvestmentHorizon; label: string; holdDays: number; reviewDays: number; note: string }[] = [
  { value: 'SHORT', label: '短线', holdDays: 10, reviewDays: 5, note: '默认 10 个交易日复核期限，每 5 个交易日复查' },
  { value: 'SWING', label: '波段', holdDays: 20, reviewDays: 10, note: '默认 20 个交易日复核期限，每 10 个交易日复查' },
  { value: 'MEDIUM_LONG', label: '中长线', holdDays: 60, reviewDays: 20, note: '默认 60 个交易日复核期限，每 20 个交易日复查' },
  { value: 'LONG', label: '长期', holdDays: 120, reviewDays: 30, note: '默认 120 个交易日复核期限，每 30 个交易日复查' },
  { value: 'CUSTOM', label: '自定义交易日数', holdDays: 20, reviewDays: 10, note: '自行设定预期持有交易日数与复核周期' },
]

export const ENTRY_BIAS_OPTIONS: { value: EntryBias; label: string; description: string }[] = [
  { value: 'LEFT', label: '左侧交易', description: '关注回调、超跌或均线偏离，分批承接并预留回撤缓冲。' },
  { value: 'RIGHT', label: '右侧交易', description: '关注均线上穿、金叉或放量突破，等待趋势确认后再参与。' },
  { value: 'HYBRID', label: '混合交易', description: '同时配置左侧与右侧两组预算占比，共用同一单股仓位上限。' },
]

export const NOTIFY_FREQUENCY_OPTIONS: { value: NotifyFrequency; label: string; description: string }[] = [
  { value: 'IMMEDIATE', label: '触发后及时提醒', description: '收盘核对触发新信号后尽快生成站内/邮件通知（受免打扰控制）。' },
  { value: 'DAILY', label: '每日一次汇总', description: '每个交易日收盘核对完成后合并发送当日策略提醒。' },
  { value: 'DIGEST_ONLY', label: '仅每日摘要', description: '不逐条推送，只保留每日策略状态摘要。' },
]

export function horizonLabel(code: string): string {
  return HORIZON_OPTIONS.find(o => o.value === code)?.label || code
}

export function entryBiasLabel(code: string): string {
  return ENTRY_BIAS_OPTIONS.find(o => o.value === code)?.label || code
}

export function frequencyLabel(code: string): string {
  return NOTIFY_FREQUENCY_OPTIONS.find(o => o.value === code)?.label || code
}

export function styleTemplateLabel(code: string, templates?: StyleTemplate[]): string {
  const hit = templates?.find(t => t.code === code)
  if (hit) return hit.label
  const fallback: Record<string, string> = {
    CONSERVATIVE: '稳健型',
    BALANCED: '均衡型',
    AGGRESSIVE: '进取型',
    LONG_TERM: '长期持有型',
    CUSTOM: '自定义型',
  }
  return fallback[code] || code
}

export function cloneDraft(source: PreferenceDraft): PreferenceDraft {
  return {
    styleTemplate: source.styleTemplate,
    horizon: source.horizon,
    customHoldDays: source.customHoldDays,
    reviewCycleDays: source.reviewCycleDays,
    entryBias: source.entryBias,
    leftBudgetPct: source.leftBudgetPct,
    rightBudgetPct: source.rightBudgetPct,
    maxSingleStockPct: source.maxSingleStockPct,
    indicators: [...source.indicators],
    notifyInApp: source.notifyInApp,
    notifyEmail: source.notifyEmail,
    dailyDigest: source.dailyDigest,
    quietHoursEnabled: source.quietHoursEnabled,
    quietStartHour: source.quietStartHour,
    quietEndHour: source.quietEndHour,
    notifyFrequency: source.notifyFrequency,
    defaultBuyRules: {
      ...source.defaultBuyRules,
      tranchePcts: [...source.defaultBuyRules.tranchePcts],
    },
    defaultSellRules: { ...source.defaultSellRules },
  }
}

export function formatQuietHours(draft: Pick<PreferenceDraft, 'quietHoursEnabled' | 'quietStartHour' | 'quietEndHour'>): string {
  if (!draft.quietHoursEnabled) return '未开启'
  return `${String(draft.quietStartHour).padStart(2, '0')}:00–${String(draft.quietEndHour).padStart(2, '0')}:00`
}

export function validatePreferenceDraft(draft: PreferenceDraft, emailVerified: boolean): string {
  if (!Number.isInteger(draft.customHoldDays) || draft.customHoldDays < 1 || draft.customHoldDays > 750) {
    return '预期持有交易日数需在 1 至 750 之间'
  }
  if (!Number.isInteger(draft.reviewCycleDays) || draft.reviewCycleDays < 1 || draft.reviewCycleDays > 365) {
    return '复核周期交易日数需在 1 至 365 之间'
  }
  if (!Number.isInteger(draft.maxSingleStockPct) || draft.maxSingleStockPct < 1 || draft.maxSingleStockPct > 100) {
    return '单只股票仓位上限需在 1% 至 100% 之间'
  }
  if (draft.entryBias === 'HYBRID') {
    const sum = draft.leftBudgetPct + draft.rightBudgetPct
    if (draft.leftBudgetPct < 0 || draft.rightBudgetPct < 0 || sum <= 0 || sum > 100) {
      return `混合模式下左侧与右侧预算占比之和须大于 0% 且不超过 100%（当前合计 ${sum}%）`
    }
  }
  if (draft.indicators.length === 0) {
    return '请至少选择一项关注指标'
  }
  if (draft.notifyEmail && !emailVerified) {
    return '邮箱尚未验证，请先前往个人中心「账号安全」完成验证后再开启邮件提醒'
  }
  const trancheSum = draft.defaultBuyRules.tranchePcts.reduce((acc, n) => acc + n, 0)
  if (draft.defaultBuyRules.tranchePcts.length === 0 || trancheSum !== 100) {
    return `默认分批建仓各批比例合计须等于 100%（当前 ${trancheSum}%）`
  }
  if (draft.defaultBuyRules.minIntervalDays < 0 || draft.defaultBuyRules.minIntervalDays > 60) {
    return '两次建仓最小间隔需在 0 至 60 个交易日之间'
  }
  if (draft.quietHoursEnabled) {
    if (!Number.isInteger(draft.quietStartHour) || draft.quietStartHour < 0 || draft.quietStartHour > 23
        || !Number.isInteger(draft.quietEndHour) || draft.quietEndHour < 0 || draft.quietEndHour > 23) {
      return '免打扰起止小时需为 0 至 23 之间的整数'
    }
  }
  const s = draft.defaultSellRules
  if (s.takeProfitPct < 1 || s.takeProfitPct > 500 || s.trailingDrawdownPct < 1 || s.trailingDrawdownPct > 80
      || s.stopLossPct < 1 || s.stopLossPct > 80 || s.maxHoldDays < 1 || s.maxHoldDays > 750) {
    return '默认卖出阈值超出允许范围，请核对止盈、回撤、止损与持有期限'
  }
  return ''
}

export function diffPreferenceDraft(
  current: PreferenceDraft,
  target: PreferenceDraft,
  templates?: StyleTemplate[],
): PreferenceDiffRow[] {
  const rows: PreferenceDiffRow[] = []
  const check = (field: string, before: string, after: string) => {
    if (before !== after) rows.push({ field, before, after })
  }
  check('投资风格', styleTemplateLabel(current.styleTemplate, templates), styleTemplateLabel(target.styleTemplate, templates))
  check('投资周期', `${horizonLabel(current.horizon)}（${current.customHoldDays}日/复核${current.reviewCycleDays}日）`,
    `${horizonLabel(target.horizon)}（${target.customHoldDays}日/复核${target.reviewCycleDays}日）`)
  check('建仓偏好', `${entryBiasLabel(current.entryBias)}（左${current.leftBudgetPct}% / 右${current.rightBudgetPct}%）`,
    `${entryBiasLabel(target.entryBias)}（左${target.leftBudgetPct}% / 右${target.rightBudgetPct}%）`)
  check('单股仓位上限', `${current.maxSingleStockPct}%`, `${target.maxSingleStockPct}%`)
  check('关注指标', current.indicators.join('、'), target.indicators.join('、'))
  check('分批建仓', `${current.defaultBuyRules.tranchePcts.join('/')}%（间隔${current.defaultBuyRules.minIntervalDays}日）`,
    `${target.defaultBuyRules.tranchePcts.join('/')}%（间隔${target.defaultBuyRules.minIntervalDays}日）`)
  check('默认退出阈值', `止盈${current.defaultSellRules.takeProfitPct}% / 回撤${current.defaultSellRules.trailingDrawdownPct}% / 止损${current.defaultSellRules.stopLossPct}%`,
    `止盈${target.defaultSellRules.takeProfitPct}% / 回撤${target.defaultSellRules.trailingDrawdownPct}% / 止损${target.defaultSellRules.stopLossPct}%`)
  check('提醒频率', frequencyLabel(current.notifyFrequency), frequencyLabel(target.notifyFrequency))
  check('免打扰时段', formatQuietHours(current), formatQuietHours(target))
  return rows
}

export const getInvestmentPreferences = () =>
  request<InvestmentPreferenceView>('/users/me/investment-preferences')

export const saveInvestmentPreferences = (input: InvestmentPreferenceInput) =>
  request<InvestmentPreferenceView>('/users/me/investment-preferences', 'PUT', input)

export const resetInvestmentPreferences = (revision: number, styleTemplate: StyleTemplateCode) =>
  request<InvestmentPreferenceView>('/users/me/investment-preferences/reset', 'POST', { revision, styleTemplate })

export const skipInvestmentPreferenceOnboarding = () =>
  request<InvestmentPreferenceView>('/users/me/investment-preferences/skip', 'POST', {})
