import { request } from './auth'

export interface ScoreBreakdown {
  trend: number
  shortMomentum: number
  position: number
  volumePrice: number
}

export interface StockSignal {
  instrumentId: string
  name: string
  board: string
  stCurrentName: boolean
  tradeDate: string | null
  participated: boolean
  excludeReason: string | null
  close: string | null
  ret1d: string | null
  ret5d: string | null
  ret10d: string | null
  ret20d: string | null
  ret60d: string | null
  avgAmount5Yuan: string | null
  volRatio5v20: string | null
  ma5: string | null
  ma10: string | null
  ma20: string | null
  ma60: string | null
  dif: string | null
  dea: string | null
  macd: string | null
  rsi14: string | null
  highClose20: string | null
  highClose60: string | null
  drawdown20Pct: string | null
  drawdown60Pct: string | null
  abnormalJump: boolean
  recentJumpDate: string | null
  momentumScore: number | null
  breakdown: ScoreBreakdown | null
  tier: 'STEADY' | 'OVERHEATED' | 'NORMAL'
  positiveTags: string[]
  riskTags: string[]
  weakTags: string[]
}

export interface MomentumSignalsResponse {
  state: 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED'
  version: string
  basisNote: string
  stRuleNote: string
  tradeDate: string | null
  finishedAt: string | null
  scanned: number
  participated: number
  excluded: number
  excludeReasons: Record<string, number>
  minAmountWan: number
  excludeSt: boolean
  sortBy: string
  steady: StockSignal[]
  overheated: StockSignal[]
}

export interface MomentumReviewItem {
  tier: 'STEADY' | 'OVERHEATED'
  rankNo: number
  instrumentId: string
  displayName: string
  board: string
  baseClose: string
  momentumScore: number
  ret5d: string | null
  ret20d: string | null
  fwd5dReturn: string | null
  fwd5dStatus: string | null
  fwd10dReturn: string | null
  fwd10dStatus: string | null
}

export interface MomentumSnapshotReview {
  tradeDate: string
  sourceKind: 'LIVE_CLOSE' | 'BACKFILL_PIT' | string
  scannedCount: number
  participatedCount: number
  excludedCount: number
  steadyCount: number
  overheatedCount: number
  eval5dDate: string | null
  eval5dMarketMedian: string | null
  eval5dMarketCount: number | null
  eval5dSteadyMean: string | null
  eval5dSteadyWinRate: string | null
  eval5dSteadyValid: number | null
  eval5dOverheatedMean: string | null
  eval5dOverheatedValid: number | null
  eval10dDate: string | null
  eval10dMarketMedian: string | null
  eval10dMarketCount: number | null
  eval10dSteadyMean: string | null
  eval10dSteadyWinRate: string | null
  eval10dSteadyValid: number | null
  eval10dOverheatedMean: string | null
  eval10dOverheatedValid: number | null
  steadyItems: MomentumReviewItem[]
  overheatedItems: MomentumReviewItem[]
}

export type PositionSignalSource = 'REAL' | 'SIM' | 'WATCH'
export type SignalLevel = 'HIGH' | 'MEDIUM' | 'WATCH' | 'REVIEW' | 'UNAVAILABLE' | 'OK'

export interface PositionTrigger {
  code: string
  label: string
  level: SignalLevel
  detail: string
}

export interface HoldingSignal {
  instrumentId: string
  name: string
  source: PositionSignalSource
  owned: boolean
  quantity: string
  frozenSellQty: string
  availableSellQty: string
  averageCost: string | null
  close: string | null
  tradeDate: string | null
  profitPct: string | null
  ret1d: string | null
  ret5d: string | null
  ret20d: string | null
  drawdown20Pct: string | null
  rsi14: string | null
  abnormalJump: boolean
  recentJumpDate: string | null
  level: SignalLevel
  summary: string
  triggers: PositionTrigger[]
}

export interface PositionSignalsResponse {
  source: PositionSignalSource
  tradeDate: string | null
  basisNote: string
  marketUnavailable: boolean
  marketMessage: string
  thresholds: { takeProfitPct: string; stopLossPct: string; drawdown20Pct: string }
  counts: { high: number; medium: number; watch: number; review: number; unavailable: number; ok: number }
  items: HoldingSignal[]
}

export interface MomentumQuery {
  board?: string
  excludeSt?: boolean
  minAmountWan?: number
  sortBy?: string
  limit?: number
}

export function fetchMomentumSignals(query: MomentumQuery = {}) {
  const params = new URLSearchParams()
  if (query.board) params.set('board', query.board)
  if (query.excludeSt !== undefined) params.set('excludeSt', String(query.excludeSt))
  if (query.minAmountWan !== undefined) params.set('minAmountWan', String(query.minAmountWan))
  if (query.sortBy) params.set('sortBy', query.sortBy)
  if (query.limit !== undefined) params.set('limit', String(query.limit))
  const qs = params.toString()
  return request<MomentumSignalsResponse>('/instruments/momentum-signals' + (qs ? '?' + qs : ''))
}

export function fetchMomentumReviews(limit = 10) {
  return request<MomentumSnapshotReview[]>('/instruments/momentum-signals/reviews?limit=' + encodeURIComponent(String(limit)))
}

export function fetchPositionSignals(source: PositionSignalSource = 'REAL') {
  return request<PositionSignalsResponse>('/users/me/position-signals?source=' + encodeURIComponent(source))
}
