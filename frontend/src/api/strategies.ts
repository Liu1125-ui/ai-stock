import { request } from './auth'

export type StrategyScopeType = 'INSTRUMENTS' | 'WATCHLIST' | 'SIM_HOLDINGS'
export type StrategyBucket = 'CORE' | 'FLEXIBLE' | 'THEME'
export type StrategyStatus = 'DRAFT' | 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'ARCHIVED'
export type EntryPlanKind = 'TRANCHE' | 'GRID' | 'DCA' | 'SINGLE'
export type SignalDirection = 'BUY' | 'SELL' | 'CONFLICT' | 'REVIEW' | 'HOLD'
export type SignalStatus = 'PENDING_DATA' | 'NOT_MET' | 'TRIGGERED' | 'RISK_LIMITED' | 'CHECK_FAILED' | 'CONFLICT'
export type SignalReadState = 'UNREAD' | 'READ' | 'IGNORED' | 'EXPIRED'
export type ThesisDecision = 'HOLD' | 'REDUCE' | 'EXIT' | 'WATCH'

export interface TranchePlanConfig {
  budgetFen: number
  tranchePcts: number[]
  minIntervalDays: number
  endDate: string | null
}

export interface GridPlanConfig {
  basePriceFen: number
  spacingMode: 'AMOUNT' | 'RATIO'
  spacingValue: number
  maxLevels: number
  perLevelBudgetFen: number
  totalBudgetCapFen: number
  floorPriceFen: number
  allowRepeat: boolean
}

export interface DcaPlanConfig {
  frequency: 'WEEKLY' | 'MONTHLY' | 'EVERY_N_DAYS'
  intervalValue: number
  amountMode: 'AMOUNT' | 'QTY'
  fixedValue: number
  startDate: string
  endDate: string | null
}

export type EntryBias = 'LEFT' | 'RIGHT' | 'HYBRID'
export type BudgetSide = 'LEFT' | 'RIGHT'

export interface EntryPlanConfig {
  planKind: EntryPlanKind
  budgetFen: number
  tranche: TranchePlanConfig | null
  grid: GridPlanConfig | null
  dca: DcaPlanConfig | null
  cooldownDays: number
  entryBias?: EntryBias | null
  leftBudgetPct?: number | null
  rightBudgetPct?: number | null
}

export interface TakeProfitTier {
  profitPct: number
  sellPct: number
  sellRemaining: boolean
}

export interface ExitPlanConfig {
  fixedTakeProfitPct: number | null
  fixedTakeProfitSellPct: number | null
  tieredTakeProfit: TakeProfitTier[]
  trailingActivationPct: number | null
  trailingDrawdownPct: number | null
  fixedStopLossPriceFen: number | null
  fixedStopLossPct: number | null
  maxLossAmountFen: number | null
  techSellMaDeadCross: boolean
  techSellMacdDeadCross: boolean
  techSellRsiFromHigh: number | null
  techSellBreakRecentLow: boolean
  techSellVolumeDrop: boolean
  maxHoldTradingDays: number | null
  remindOnPredictionVerified: boolean
}

export interface RiskLimitsConfig {
  maxTotalPositionPct: number
  minCashReservePct: number
  maxSingleStockPct: number
  maxIndustryPct: number | null
  dailyMaxBuyFen: number | null
  dailyMaxTrades: number | null
  maxConsecutiveAddOns: number | null
  maxDrawdownStopBuyPct: number | null
  consecutiveLossCooldownCount: number | null
  cooldownTradingDays: number
}

export interface ConditionLeaf {
  field: string
  op: 'EQ' | 'GT' | 'GTE' | 'LT' | 'LTE'
  threshold: number
  unit: 'BOOL' | 'PCT' | 'SCORE' | 'DAYS' | 'RATIO'
  windowDays: number | null
  budgetSide?: BudgetSide | null
}

export interface ConditionGroup {
  logic: 'ALL' | 'ANY'
  conditions: ConditionLeaf[]
  budgetSide?: BudgetSide | null
}

export interface ConditionTree {
  rootLogic: 'ALL' | 'ANY'
  groups: ConditionGroup[]
}

export interface HoldThesisConfig {
  buyReasons: string[]
  expectedHoldDays: number
  invalidationNote: string | null
  nextReviewDate: string | null
}

export interface StrategySummary {
  strategyId: string
  name: string
  scopeType: StrategyScopeType
  targetIds: string[]
  bucket: StrategyBucket
  status: StrategyStatus
  currentVersion: number
  revision: number
  templateSource: string
  templateVersion: string
  entryPlan: EntryPlanConfig
  exitPlan: ExitPlanConfig
  riskLimits: RiskLimitsConfig
  conditionTree: ConditionTree
  holdThesis: HoldThesisConfig | null
  effectiveAt: string | null
  updatedAt: string | null
}

export interface StrategyWriteInput {
  name: string
  scopeType: StrategyScopeType
  targetIds: string[]
  bucket: StrategyBucket
  status: StrategyStatus
  templateSource: string
  entryPlan: EntryPlanConfig
  exitPlan: ExitPlanConfig
  riskLimits: RiskLimitsConfig
  conditionTree: ConditionTree
  holdThesis: HoldThesisConfig | null
  expectedRevision: number | null
}

export interface SignalView {
  signalId: string
  strategyId: string
  strategyVersion: number
  instrumentId: string
  tradeDate: string
  direction: SignalDirection
  tierKey: string
  status: SignalStatus
  readState: SignalReadState
  suggestedQty: number
  referencePriceFen: number | null
  evidence: Record<string, unknown>
  dataVersionId: string | null
  revisionReason: string | null
  notifyInAppStatus: string
  notifyEmailStatus: string
  notifyEmailAttempts: number
  createdAt: string | null
}

export interface DraftOrderSuggestion {
  instrumentId: string
  side: string
  suggestedQty: number
  referencePriceFen: number | null
  strategyId: string
  strategyVersion: number
  signalId: string
  note: string
  signalTradeDate?: string | null
  signalPriceFen?: number | null
  signalDataVersionId?: string | null
  latestPriceFen?: number | null
  latestTradeDate?: string | null
  latestProvider?: string | null
  latestVersionId?: string | null
  latestQuoteState?: string | null
  priceGapFen?: number | null
  priceGapPct?: string | null
  strategyStatus?: string | null
  signalStatus?: string | null
  expiresAfterDate?: string | null
  existingOrderId?: string | null
  quoteWarning?: string | null
  budgetSide?: BudgetSide | null
}

export interface EffectiveQuoteView {
  instrumentId: string
  state: 'AVAILABLE' | 'SUSPENDED' | 'NO_DATA' | 'UNAVAILABLE'
  tradeDate: string | null
  closeFen: number | null
  prevCloseFen: number | null
  provider: string | null
  versionId: string | null
  suspended: boolean
  staleDate: boolean
  lastTradableDate: string | null
  lastTradableCloseFen: number | null
}

export interface HybridSideBudget {
  side: BudgetSide
  pct: number
  capFen: number
  filledCostFen: number
  reservedFen: number
  remainingFen: number
  overLimit: boolean
}

export interface HybridBudgetSnapshot {
  hybrid: boolean
  totalBudgetFen: number
  unallocatedFen: number
  unattributedFilledFen: number
  unattributedReservedFen: number
  hasUnattributed: boolean
  left: HybridSideBudget
  right: HybridSideBudget
}

export interface PlanProgressView {
  strategyId: string
  instrumentId: string
  bucket: StrategyBucket
  planKind: EntryPlanKind
  budgetFen: number
  filledCostFen: number
  reservedFen: number
  remainingFen: number
  initialHoldQty: number
  executedLevels: string[]
  peakCloseFen: number | null
  firstFillDate: string | null
  status: string
  hybridBudget?: HybridBudgetSnapshot | null
}

export interface ExecutionView {
  executionId: string
  strategyId: string
  strategyVersion: number
  signalId: string | null
  predictionId: string | null
  orderId: string | null
  tradeSeq: number | null
  linkKind: string
  side: number
  qty: number
  priceFen: number
  feeFen: number
  tradeDate: string | null
  correctedFromId: string | null
  createdAt: string | null
  budgetSide?: BudgetSide | null
}

export interface ThesisReviewView {
  reviewId: string
  strategyId: string
  instrumentId: string
  buyReasons: string[]
  expectedHoldDays: number
  invalidationNote: string | null
  nextReviewDate: string | null
  decision: ThesisDecision
  userNote: string | null
  createdAt: string | null
}

export interface EvalBatchView {
  batchId: string
  triggerSource: string
  tradeDate: string
  state: string
  eligibleCount?: number
  eligibleRecorded?: boolean
  eligibleStrategyCount?: number | null
  checkedCount: number
  triggeredCount: number
  pendingDataCount: number
  failedCount: number
  durationMs: number
  skipReason?: string | null
  failureUnit?: string | null
  metricsVersion?: string | null
  errorSummary: string | null
  startedAt: string | null
  finishedAt: string | null
}

export interface StrategyStatsView {
  strategyId: string
  triggerCount: number
  executedCount: number
  executionRatePct: string
  closedTrades: number
  winningTrades: number
  winRatePct: string
  profitFactor: string
  avgHoldDays: string
  totalFeesFen: number
  realizedPnlFen: number
  attributionNote: string
}

export interface ValuationCapabilityView {
  status: string
  message: string
  availableNow: string[]
  missingDependencies: string[]
}

export interface ExplainParagraph {
  kind: string
  text: string
  refs: string[]
}

export interface ExplanationPreview {
  targetType: string
  targetId: string
  factSummary: string
  aiConfigured: boolean
  consentRequired: boolean
  statusMessage: string
  aiStatus?: string
  model?: string | null
  paragraphs?: ExplainParagraph[]
  explanationId?: string | null
  snapshotId?: string | null
  revisionNo?: number | null
  hasNewerSnapshot?: boolean | null
  latestRevisionNo?: number | null
  promptVersion?: string | null
}

export interface SnapshotSummaryData {
  triggerCount: number
  executedSignalCount: number
  executionRatePct: string
  closedTrades: number
  winningTrades: number
  winRatePct: string
  totalFeesFen: number
  realizedPnlFen: number
  floatingPnlFen: number | null
  endingCashFen: number
  valuationComplete: boolean
  missingReasons: string[]
  signalIds: string[]
  orderIds: string[]
  executionIds: string[]
}

export interface ReviewSnapshotView {
  snapshotId: string
  strategyId: string
  strategyVersion: number
  reviewDate: string
  revisionNo: number
  previousSnapshotId: string | null
  revisionReason: string | null
  state: 'WAITING_SETTLEMENT' | 'WAITING_MARKET' | 'PARTIAL_VALUATION' | 'COMPLETE'
  calcVersion: string
  inputHash: string
  marketVersionId: string | null
  summary: SnapshotSummaryData
  hasNewerRevision: boolean
  latestRevisionNo: number
  createdAt: string | null
}

export interface BoundExplanationView {
  explanationId: string | null
  snapshotId: string
  revisionNo: number
  modelVersion: string | null
  promptVersion: string
  status: string
  factSummary: string
  paragraphs: ExplainParagraph[]
  message: string | null
  hasNewerSnapshot: boolean
  latestRevisionNo: number
  createdAt: string | null
}

export const SNAPSHOT_STATE_LABELS: Record<string, string> = {
  WAITING_SETTLEMENT: '等待结算',
  WAITING_MARKET: '等待行情',
  PARTIAL_VALUATION: '部分估值',
  COMPLETE: '完整复盘',
}

export const FAILURE_UNIT_LABELS: Record<string, string> = {
  USER: '按用户',
  STRATEGY_PAIR: '按检查对',
}

export const CONDITION_FIELDS: { value: string; label: string; unit: ConditionLeaf['unit']; hint: string }[] = [
  { value: 'ma5CrossMa20', label: 'MA5 上穿 MA20（右侧）', unit: 'BOOL', hint: '1 表示前日≤今日>' },
  { value: 'macdGoldenCross', label: 'MACD 金叉（右侧）', unit: 'BOOL', hint: '1 表示前日 DIF≤DEA 今日>' },
  { value: 'breakoutHigh20', label: '突破近 20 日高点（不含当日）', unit: 'BOOL', hint: '1 表示突破' },
  { value: 'closeAboveMa20', label: '收盘站上 MA20', unit: 'BOOL', hint: '1 表示站上' },
  { value: 'closeBelowMa20Pct', label: '低于 MA20 幅度（左侧）', unit: 'PCT', hint: '百分比，如 3' },
  { value: 'drawdown20Pct', label: '距近 20 日高点回撤（左侧）', unit: 'PCT', hint: '百分比，如 8' },
  { value: 'rsi14', label: 'RSI14 强弱值', unit: 'SCORE', hint: '0–100，如 35 或 50' },
  { value: 'consecutiveDownDays', label: '连续下跌天数（左侧）', unit: 'DAYS', hint: '整数天数' },
  { value: 'volRatio5v20', label: '5/20 日量比', unit: 'RATIO', hint: '如 1.2' },
  { value: 'pred5dChangePct', label: '五日预测第 5 日变化（实验）', unit: 'PCT', hint: '依赖已生成未过期预测' },
  { value: 'predUpDays', label: '五日预测高于原点天数（实验）', unit: 'DAYS', hint: '0–5 天' },
  { value: 'predMinDropPct', label: '五日预测最低跌幅（实验）', unit: 'PCT', hint: '如 -5' },
]

export const BUCKET_LABELS: Record<StrategyBucket, string> = {
  CORE: '核心底仓',
  FLEXIBLE: '弹性仓位',
  THEME: '主题仓位',
}

export const SCOPE_LABELS: Record<StrategyScopeType, string> = {
  INSTRUMENTS: '指定股票',
  WATCHLIST: '全部自选股',
  SIM_HOLDINGS: '全部模拟持仓',
}

export const STATUS_LABELS: Record<StrategyStatus, string> = {
  DRAFT: '草稿',
  ACTIVE: '运行中',
  PAUSED: '已暂停',
  COMPLETED: '已完成',
  ARCHIVED: '已归档',
}

export const SIGNAL_DIRECTION_LABELS: Record<SignalDirection, string> = {
  BUY: '买入提醒',
  SELL: '卖出提醒',
  CONFLICT: '方向冲突',
  REVIEW: '人工复核',
  HOLD: '继续观察',
}

export const SIGNAL_STATUS_LABELS: Record<SignalStatus, string> = {
  PENDING_DATA: '待数据',
  NOT_MET: '未满足',
  TRIGGERED: '已触发',
  RISK_LIMITED: '风险限制',
  CHECK_FAILED: '检查失败',
  CONFLICT: '买卖冲突',
}

export const NOTIFY_STATUS_LABELS: Record<string, string> = {
  PENDING: '待发送',
  SENT: '已发送',
  FAILED: '发送失败',
  SKIPPED: '已跳过',
  DISABLED: '已关闭',
  UNKNOWN: '结果不确定',
  UNVERIFIED: '邮箱未验证',
  DEFERRED_QUIET_HOURS: '免打扰暂缓',
}

export const BATCH_STATE_LABELS: Record<string, string> = {
  RUNNING: '检查中',
  PENDING_DATA: '待数据',
  DONE: '已完成',
  PARTIAL: '部分完成',
  FAILED: '失败',
}

export const BATCH_SOURCE_LABELS: Record<string, string> = {
  SCHEDULER_2100: '定时收盘检查',
  SCHEDULED: '定时收盘检查',
  USER_MANUAL: '手动核对',
}

export const DECISION_LABELS: Record<string, string> = {
  HOLD: '继续持有',
  REDUCE: '计划减仓',
  EXIT: '计划清仓',
  WATCH: '重新观察',
}

export const INDICATOR_LABELS: Record<string, string> = {
  MA: '均线（MA）',
  MACD: 'MACD',
  RSI: 'RSI',
  VOLUME: '成交量',
  PREDICTION_5D: '五日预测（实验）',
}

export function formatFen(fen: number | null | undefined): string {
  if (fen == null) return '—'
  return (fen / 100).toFixed(2) + ' 元'
}

export const listStrategies = () => request<StrategySummary[]>('/users/me/strategies')
export const createStrategy = (input: StrategyWriteInput) => request<StrategySummary>('/users/me/strategies', 'POST', input)
export const updateStrategy = (id: string, input: StrategyWriteInput) =>
  request<StrategySummary>(`/users/me/strategies/${encodeURIComponent(id)}`, 'PUT', input)
export const copyStrategy = (id: string) => request<StrategySummary>(`/users/me/strategies/${encodeURIComponent(id)}/copy`, 'POST', {})
export const changeStrategyStatus = (id: string, status: StrategyStatus, expectedRevision: number) =>
  request<StrategySummary>(`/users/me/strategies/${encodeURIComponent(id)}/status`, 'POST', { status, expectedRevision })
export const evaluateStrategiesNow = () => request<EvalBatchView>('/users/me/strategies/evaluate', 'POST', {})

export const listStrategySignals = (params: { instrumentId?: string; strategyId?: string; status?: string; limit?: number } = {}) => {
  const q = new URLSearchParams()
  if (params.instrumentId) q.set('instrumentId', params.instrumentId)
  if (params.strategyId) q.set('strategyId', params.strategyId)
  if (params.status) q.set('status', params.status)
  if (params.limit) q.set('limit', String(params.limit))
  const qs = q.toString()
  return request<SignalView[]>(`/users/me/strategy-signals${qs ? '?' + qs : ''}`)
}
export const markSignalReadState = (id: string, readState: SignalReadState) =>
  request<SignalView>(`/users/me/strategy-signals/${encodeURIComponent(id)}/read-state`, 'POST', { readState })
export const retrySignalEmail = (id: string) =>
  request<SignalView>(`/users/me/strategy-signals/${encodeURIComponent(id)}/retry-email`, 'POST', {})
export const createOrderDraftFromSignal = (id: string) =>
  request<DraftOrderSuggestion>(`/users/me/strategy-signals/${encodeURIComponent(id)}/order-draft`, 'POST', {})

export const listStrategyPlans = (strategyId?: string) =>
  request<PlanProgressView[]>(`/users/me/strategy-plans${strategyId ? '?strategyId=' + encodeURIComponent(strategyId) : ''}`)
export const listStrategyExecutions = (strategyId?: string) =>
  request<ExecutionView[]>(`/users/me/strategy-executions${strategyId ? '?strategyId=' + encodeURIComponent(strategyId) : ''}`)
export const listThesisReviews = (strategyId: string) =>
  request<ThesisReviewView[]>(`/users/me/strategy-reviews?strategyId=${encodeURIComponent(strategyId)}`)
export const addThesisReview = (body: {
  strategyId: string
  instrumentId: string
  buyReasons: string[]
  expectedHoldDays: number
  invalidationNote: string | null
  nextReviewDate: string | null
  decision: ThesisDecision
  userNote: string | null
}) => request<ThesisReviewView>('/users/me/strategy-reviews', 'POST', body)

export const getStrategyStats = (strategyId: string) =>
  request<StrategyStatsView>(`/users/me/strategies/${encodeURIComponent(strategyId)}/stats`)
export const previewStrategyExplanation = (targetType: 'SIGNAL' | 'STRATEGY', targetId: string, consent: boolean) =>
  request<ExplanationPreview>('/users/me/strategy-explanations', 'POST', { targetType, targetId, consent })
export const previewSnapshotExplanation = (params: {
  snapshotId: string
  revisionNo: number
  consent: boolean
  idempotencyKey?: string
}) =>
  request<ExplanationPreview>('/users/me/strategy-explanations', 'POST', {
    targetType: 'REVIEW_SNAPSHOT',
    targetId: params.snapshotId,
    snapshotId: params.snapshotId,
    revisionNo: params.revisionNo,
    consent: params.consent,
    idempotencyKey: params.idempotencyKey,
  })
export const listReviewSnapshots = (strategyId?: string, reviewDate?: string) => {
  const q = new URLSearchParams()
  if (strategyId) q.set('strategyId', strategyId)
  if (reviewDate) q.set('reviewDate', reviewDate)
  const qs = q.toString()
  return request<ReviewSnapshotView[]>(`/users/me/strategy-review-snapshots${qs ? '?' + qs : ''}`)
}
export const generateReviewSnapshot = (body: { strategyId: string; reviewDate?: string | null; revisionReason?: string | null }) =>
  request<ReviewSnapshotView>('/users/me/strategy-review-snapshots/generate', 'POST', body)
export const getReviewSnapshot = (snapshotId: string) =>
  request<ReviewSnapshotView>(`/users/me/strategy-review-snapshots/${encodeURIComponent(snapshotId)}`)
export const listSnapshotExplanations = (snapshotId: string) =>
  request<BoundExplanationView[]>(`/users/me/strategy-review-snapshots/${encodeURIComponent(snapshotId)}/explanations`)
export const getStrategyCapabilities = () => request<ValuationCapabilityView>('/users/me/strategy-capabilities')
export const listStrategyBatches = (limit = 20) => request<EvalBatchView[]>(`/users/me/strategy-batches?limit=${limit}`)
export const getEffectiveQuote = (instrumentId: string) =>
  request<EffectiveQuoteView>(`/users/me/strategy-quotes?instrumentId=${encodeURIComponent(instrumentId)}`)
