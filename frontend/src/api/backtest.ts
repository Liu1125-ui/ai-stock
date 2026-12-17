import {request} from './auth'

/** F 批 25–28：策略配置、历史回测、回测分析与多策略对比。金额一律为整数分，费率一律为整数 ppm。 */
export type StrategyKind='BUY_HOLD'|'DUAL_MA'

export interface StrategyFees{commissionPpm:number;minCommissionFen:number;stampPpm:number;transferPpm:number;slippagePpm:number}
export interface StrategyParameters{shortWindow:number|null;longWindow:number|null}

export interface BacktestStrategy{
  strategyId:string
  name:string
  kind:StrategyKind
  instrumentId:string
  startDate:string
  endDate:string
  initialCapitalFen:number
  fees:StrategyFees
  parameters:StrategyParameters
  createdAt:string
}
export interface StrategyList{items:BacktestStrategy[]}
export interface StrategyInput{
  strategyId:string
  name:string
  kind:StrategyKind
  instrumentId:string
  startDate:string
  endDate:string
  initialCapitalFen:number
  fees:StrategyFees
  parameters:StrategyParameters
}

export interface BacktestTrade{
  executedDate:string
  side:'BUY'|'SELL'
  quantity:number
  priceFen:number
  amountFen:number
  commissionFen:number
  stampFen:number
  transferFen:number
  feeFen:number
  cashAfterFen:number
  positionAfter:number
  realizedPnlFen:number|null
  reason:string
}
export interface BacktestSignal{date:string;action:'BUY'|'SELL';reason:string;executedDate:string|null;status:'EXECUTED'|'SKIPPED'}
export interface EquityPoint{date:string;cashFen:number;positionQty:number;closeFen:number;equityFen:number;nav:string;drawdownPercent:string}
export interface Recalculation{checkedTrades:number;passed:boolean}
export interface BacktestMetrics{
  initialCapitalFen:number
  finalEquityFen:number
  finalCashFen:number
  finalPositionQty:number
  finalPositionValueFen:number
  totalReturnPercent:string
  finalNav:string
  maxDrawdownPercent:string
  totalFeesFen:number
  tradeCount:number
  closedTradeCount:number
  winCount:number
  lossCount:number
  flatCount:number
  winRatePercent:string|null
}
export interface BacktestResult{
  runId:string
  strategy:BacktestStrategy
  metrics:BacktestMetrics
  trades:BacktestTrade[]
  equityCurve:EquityPoint[]
  signals:BacktestSignal[]
  recalculation:Recalculation
  warnings:string[]
  dataVersionId:string
  dataHash:string
  executionRuleVersion:string
  createdAt:string
}
export interface BacktestSummary{
  runId:string
  strategyId:string
  name:string
  kind:StrategyKind
  instrumentId:string
  startDate:string
  endDate:string
  initialCapitalFen:number
  finalEquityFen:number
  totalReturnPercent:string
  maxDrawdownPercent:string
  totalFeesFen:number
  tradeCount:number
  winRatePercent:string|null
  createdAt:string
}
export interface BacktestList{items:BacktestSummary[]}

export interface CompareDifference{field:string;label:string;values:Record<string,string>}
export interface CompareRow{
  rank:number|null
  runId:string
  name:string
  kind:StrategyKind
  instrumentId:string
  startDate:string
  endDate:string
  initialCapitalFen:number
  finalEquityFen:number
  totalReturnPercent:string
  maxDrawdownPercent:string
  totalFeesFen:number
  tradeCount:number
  winRatePercent:string|null
}
export interface Comparison{
  comparable:boolean
  differences:CompareDifference[]
  rows:CompareRow[]
  ranking:string[]|null
  notice:string
  ruleVersion:string
}

const base='/users/me'
export const backtestStrategies=()=>request<StrategyList>(base+'/backtest-strategies')
export const createBacktestStrategy=(input:StrategyInput)=>request<BacktestStrategy>(base+'/backtest-strategies','POST',input)
export const runBacktest=(runId:string,strategyId:string)=>request<BacktestResult>(base+'/backtests','POST',{runId,strategyId})
export const backtestRuns=()=>request<BacktestList>(base+'/backtests')
export const backtestRun=(runId:string)=>request<BacktestResult>(base+'/backtests/'+encodeURIComponent(runId))
export const compareBacktests=(runIds:string[])=>request<Comparison>(base+'/backtests/compare','POST',{runIds})
