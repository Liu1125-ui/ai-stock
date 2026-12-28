import {request} from './auth'

export type TransactionType='BUY'|'SELL'|'DIVIDEND'|'FEE'|'DEPOSIT'|'WITHDRAW'|'CORRECTION'

export interface LedgerPosition{instrumentId:string;quantity:number;averageCost:string}
export interface PortfolioLedgerState{
  active:boolean
  startDate:string|null
  revision:number
  cashFen:number
  openingPositions:LedgerPosition[]
  positions:LedgerPosition[]
  transactionCount:number
  openedAt:string|null
}
export interface LedgerTransaction{
  seq:number
  txId:string
  type:TransactionType
  instrumentId:string|null
  tradeDate:string
  quantity:number|null
  priceFen:number|null
  feeFen:number
  amountFen:number
  note:string
  createdAt:string
}
export interface TransactionList{items:LedgerTransaction[]}
export interface LedgerTransactionInput{
  txId:string
  type:TransactionType
  instrumentId?:string
  tradeDate:string
  quantity?:number
  price?:string
  fee?:string
  amount?:string
  note?:string
}
export interface LedgerTransactionResult{transaction:LedgerTransaction;ledger:PortfolioLedgerState}

export type MissingReason='NO_DATA'|'SUSPENDED'|'INVALID'|'UNAVAILABLE'
export interface ValuationPosition{instrumentId:string;quantity:number;priceFen:number|null;marketValueFen:number|null}
export interface MissingQuote{instrumentId:string;reason:MissingReason}
export interface PortfolioValuation{
  valuationDate:string
  state:'COMPLETE'|'INCOMPLETE'
  cashFen:number
  marketValueFen:number|null
  equityFen:number|null
  positions:ValuationPosition[]
  missing:MissingQuote[]
  computedAt:string
}
export interface ValuationList{points:PortfolioValuation[]}
export interface ValuationResult{valuation:PortfolioValuation;reused:boolean}

export interface CurvePoint{date:string;cashFen:number;marketValueFen:number;equityFen:number;twrIndex:number;returnPercent:number}
export interface Curve{
  state:'AVAILABLE'|'INSUFFICIENT'
  reason:string|null
  points:CurvePoint[]
  startDate:string|null
  endDate:string|null
  twrPercent:number|null
  maxDrawdownPercent:number|null
  netExternalFlowFen:number|null
  staleDates:string[]
  incompleteDates:string[]
}
export interface CorrelationPair{a:string;b:string;value:number|null}
export interface Correlation{state:string;reason:string|null;average:number|null;pairs:CorrelationPair[]}
export interface Concentration{
  state:string
  reason:string|null
  topInstrumentId:string|null
  topWeightPercent:number|null
  thresholdPercent:number|null
  concentrationTriggered:boolean|null
}
export interface IndustryGroup{industry:string;count:number;marketValueFen:number;weightPercent:number}
export interface IndustryRisk{
  state:string
  reason:string|null
  standard:string|null
  snapshotDate:string|null
  groups:IndustryGroup[]
  unclassifiedCount:number
  unclassifiedValueFen:number
  coveragePercent:number|null
}
export interface Risk{
  asOfDate:string|null
  volatilityState:string
  volatilityReason:string|null
  volatilityPercent:number|null
  windowDays:number
  correlation:Correlation
  concentration:Concentration
  industryRisk:IndustryRisk
  maxDrawdownPercent:number|null
  notes:string[]
  missing:string[]
}
export interface Attribution{
  state:string
  reason:string|null
  fromDate:string|null
  toDate:string|null
  equityStartFen:number|null
  equityEndFen:number|null
  netCashFlowFen:number|null
  netGainFen:number|null
  priceImpactFen:number|null
  tradeImpactFen:number|null
  dividendImpactFen:number|null
  feeImpactFen:number|null
  correctionImpactFen:number|null
  externalFlowFen:number|null
  actualChangeFen:number|null
  differenceFen:number|null
  reconciled:boolean|null
}
export interface BenchmarkPoint{date:string;portfolioIndex:number;indexClose:string}
export interface Benchmark{
  state:string
  reason:string|null
  indexId:string
  indexName:string
  indexType:string
  fromDate:string|null
  toDate:string|null
  commonDates:number|null
  portfolioReturnPercent:number|null
  benchmarkReturnPercent:number|null
  excessPercent:number|null
  points:BenchmarkPoint[]
}
export interface PortfolioAnalysis{
  active:boolean
  curve:Curve|null
  risk:Risk|null
  attribution:Attribution|null
  benchmark:Benchmark|null
}

const base='/users/me'
export const portfolioLedger=()=>request<PortfolioLedgerState>(base+'/portfolio-ledger')
export const portfolioTransactions=()=>request<TransactionList>(base+'/portfolio-ledger/transactions')
export const openPortfolioLedger=(startDate:string)=>request<PortfolioLedgerState>(base+'/portfolio-ledger/open','POST',{startDate})
export const appendPortfolioTransaction=(input:LedgerTransactionInput)=>
  request<LedgerTransactionResult>(base+'/portfolio-ledger/transactions','POST',input)
export const portfolioValuations=()=>request<ValuationList>(base+'/portfolio-valuations')
export const savePortfolioValuation=(date?:string)=>
  request<ValuationResult>(base+'/portfolio-valuations','POST',date?{date}:{})
export const portfolioAnalytics=()=>request<PortfolioAnalysis>(base+'/portfolio-analytics')
