import {request} from './auth'
import type {Trade} from '../components/userTools'

export interface SimulationAccount{
 initialCashFen:number|null
 revision:number
 tradeCount:number
 initialCashEditable:boolean
 maxInitialCashFen:number
 frozenCashFen:number
 openOrderCount:number
}

export type SimulationOrderStatus='PENDING'|'FILLED'|'CANCELLED'|'EXPIRED'|'NEEDS_REVIEW'

export type PredictionLinkKind='BASIS'|'UNCERTAIN'|'POST_HOC'

export interface SimulationOrder{
 orderId:string
 instrumentId:string
 side:number
 qty:number
 limitPriceFen:number
 feeUpperFen:number
 reserveCashFen:number
 status:SimulationOrderStatus
 reasonCode:string|null
 reason:string
 submittedDate:string
 targetDate:string|null
 cancelDeadline?:string|null
 filledTradeSeq:number|null
 filledPriceFen:number|null
 filledFeeFen:number|null
 filledAt:string|null
 createdAt:string
 updatedAt:string
 predictionId?:string|null
 predictionOriginDate?:string|null
 predictionModelVersionId?:string|null
 predictionReason?:string|null
 predictionCreatedAt?:string|null
 predictionLinkKind?:PredictionLinkKind|null
 strategyId?:string|null
 strategyVersion?:number|null
 strategySignalId?:string|null
 budgetSide?:'LEFT'|'RIGHT'|null
 intradayOrder?:boolean
 convertedFromMode?:string|null
 convertedToIntradayAt?:string|null
}

export interface SimulationArchiveSummary{
 archiveId:string
 archivedAt:string
 initialCashFen:number|null
 tradeCount:number
 effectiveTradeCount:number
}

export interface SimulationArchiveDetail{
 archiveId:string
 archivedAt:string
 initialCashFen:number|null
 trades:Trade[]
}

export interface SimulationImportError{line:number;message:string}

export interface SimulationImportPreview{
 valid:boolean
 errors:SimulationImportError[]
 rowCount:number
 expectedRows:number
 expectedAccountRevision:number
 initialCashFen:number|null
 rows:Trade[]
}

export interface SimulationImportReceipt{
 requestId:string
 state:string
 message:string
 expectedAccountRevision:number
 accountRevision:number
 initialCashFen:number|null
 expectedRows:number
 rowsAfter:number
 createdCount:number
 createdAt:string
}

export interface MarketBarPoint{date:string;close:string;tradeStatus:number}
export interface MarketClosePoint{date:string;close:string}
export interface MarketStockSeries{state:string;points:MarketBarPoint[]}
export interface MarketBenchmarkSeries{indexId:string;state:string;source:string;points:MarketClosePoint[]}
export interface SimulationMarketHistory{
 from:string|null
 to:string|null
 stocks:Record<string,MarketStockSeries>
 benchmark:MarketBenchmarkSeries
 warnings:string[]
}

const accountPath='/users/me/simulation-account'
const tradesPath='/users/me/simulation-trades'
const ordersPath='/users/me/simulation-orders'

export const getSimulationAccount=()=>request<SimulationAccount>(accountPath)
export const updateSimulationAccount=(input:{initialCashFen:number|null;expectedRevision:number})=>request<SimulationAccount>(accountPath,'PUT',input)
export const getSimulationTrades=()=>request<Trade[]>(tradesPath)
export const addSimulationTrades=(input:{requestId:string;expected:number;rows:Trade[]})=>request<Trade[]>(tradesPath,'POST',input)
export const voidSimulationTrade=(requestId:string,seq:number)=>request<Trade[]>(tradesPath+'/void','POST',{requestId,seq})
export const resetSimulationLedger=(input:{requestId:string;expectedRows:number;expectedAccountRevision:number})=>request<SimulationArchiveSummary>('/users/me/simulation-ledger/reset','POST',input)
export const getSimulationArchives=()=>request<SimulationArchiveSummary[]>('/users/me/simulation-archives')
export const getSimulationArchive=(archiveId:string)=>request<SimulationArchiveDetail>('/users/me/simulation-archives/'+encodeURIComponent(archiveId))
export const preflightSimulationImport=(csv:string)=>request<SimulationImportPreview>('/users/me/simulation-trades/imports/preflight','POST',{csv})
export const importSimulationTrades=(input:{requestId:string;expectedRows:number;expectedAccountRevision:number;csv:string})=>request<SimulationImportReceipt>('/users/me/simulation-trades/imports','POST',input)
export const getSimulationImportOperation=(requestId:string)=>request<SimulationImportReceipt>('/users/me/simulation-trades/imports/operations/'+encodeURIComponent(requestId))
export const getSimulationMarketHistory=()=>request<SimulationMarketHistory>('/users/me/simulation-market-history')
export const getSimulationOrders=()=>request<SimulationOrder[]>(ordersPath)
export const submitSimulationOrder=(input:{orderId:string;instrumentId:string;side:number;qty:number;limitPriceFen:number;predictionId?:string;predictionReason?:string;strategyId?:string;strategySignalId?:string;budgetSide?:'LEFT'|'RIGHT'})=>request<SimulationOrder>(ordersPath,'POST',input)
export const cancelSimulationOrder=(orderId:string)=>request<SimulationOrder>(ordersPath+'/cancel','POST',{orderId})
export const convertSimulationOrderToIntraday=(orderId:string)=>request<SimulationOrder>(ordersPath+'/convert-intraday','POST',{orderId})
export const settleSimulationOrders=()=>request<SimulationOrder[]>(ordersPath+'/settle','POST',{})
export const linkSimulationTradePrediction=(input:{seq:number;predictionId:string;reason?:string})=>request<Trade[]>(tradesPath+'/prediction-link','POST',input)
export const unlinkSimulationTradePrediction=(seq:number)=>request<Trade[]>(tradesPath+'/prediction-unlink','POST',{seq})
