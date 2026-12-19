import {request} from './auth'
export type ForecastReadiness='READY'|'CHECK_ON_SUBMIT'|'NO_DATA'|'INSUFFICIENT_HISTORY'|'STALE'|'CALENDAR_UNAVAILABLE'|'UNAVAILABLE'
export interface Summary{instrumentId:string;state:'AVAILABLE'|'NO_DATA'|'UNAVAILABLE';versionId:string|null;provider:string|null;priceBasis:'RAW';lastTradeDate:string|null;close:string|null;freshness:'FRESH'|'STALE'|'UNKNOWN';lastUpdateError:string|null;dailyChangePercent?:string|null;displayName?:string|null;displayNameVerified?:boolean;listingStatus?:string;forecastReadiness?:ForecastReadiness|null}
export interface Instrument{instrumentId:string;ticker:string;displayName:string;displayNameVerified:boolean;listingStatus:string;forecastCapability:'NOT_EVALUATED'|'UNAVAILABLE';forecastReason:string;summary:Summary;market?:string;category?:string;code?:string;priceUnit?:string}
export interface InstrumentPage{items:Instrument[];page:number;size:number;total:number}
export interface DailyPoint{date:string;open:string;high:string;low:string;close:string;volumeShares:string|null;amountYuan:string|null;tradeStatus:number;ma5:string|null;ma10:string|null;ma20:string|null;dif:string|null;dea:string|null;macd:string|null;rsi14:string|null;ma30?:string|null;ma60?:string|null;ma120?:string|null;ma250?:string|null;bollMid?:string|null;bollUpper?:string|null;bollLower?:string|null;kdjK?:string|null;kdjD?:string|null;kdjJ?:string|null}
export interface DailyResponse{instrumentId:string;state:'AVAILABLE'|'EMPTY'|'NO_DATA';versionId:string|null;provider:string|null;priceBasis:'RAW';lastTradeDate:string|null;fetchedAt:string|null;checkedThrough:string|null;requestedRange:{from:string;to:string};actualRange:{from:string;to:string}|null;quality:string;freshness:'FRESH'|'STALE'|'UNKNOWN';lastUpdateError:string|null;formulaVersion:string;missingTradingDates:string[];explanation:string;bars:ReadonlyArray<DailyPoint>;extFormulaVersion?:string|null}
export function searchInstruments(q:string,page=1,size=20,filters: {market?:string;category?:string}={}){
 const params=new URLSearchParams({q,page:String(page),size:String(size)})
 if(filters.market)params.set('market',filters.market)
 if(filters.category)params.set('category',filters.category)
 return request<InstrumentPage>(`/instruments?${params}`)
}
export const instrument=(id:string)=>request<Instrument>(`/instruments/${encodeURIComponent(id)}`)
export const summaries=(ids:string[])=>request<Summary[]>(`/instruments/summaries?ids=${encodeURIComponent(ids.join(','))}`)
export const daily=(id:string,params:{from?:string;to?:string;basis?:'RAW';versionId?:string;indicators?:string}={})=>{const q=new URLSearchParams();for(const [key,value] of Object.entries(params))if(value)q.set(key,value);return request<DailyResponse>(`/instruments/${encodeURIComponent(id)}/daily${q.size?'?'+q:''}`)}

export type MarketIndexId = 'SSE_COMPOSITE' | 'CSI_300' | 'SZSE_COMPONENT' | 'CHINEXT' | 'STAR_50'
export interface MarketIndex {
  indexId: MarketIndexId
  sourceCode: string
  date: string
  close: string
  previousDate: string
  previousClose: string
  changePercent: string
}
export interface MarketOverviewData {
  freshness: 'FRESH' | 'STALE' | 'UNKNOWN' | 'NO_DATA'
  expectedTradeDate: string | null
  snapshot: {version: number; provider: string; fetchedAt: string; indices: MarketIndex[]} | null
}
export const marketOverview = () => request<MarketOverviewData>('/instruments/market-overview')

export interface StockValuation {
  state: 'AVAILABLE' | 'NO_DATA'
  instrumentId: string
  versionId: string
  tradeDate: string | null
  provider: string | null
  peTtm: string | null
  pbMrq: string | null
}
export const stockValuation = (id: string, versionId: string) =>
  request<StockValuation>(`/instruments/${encodeURIComponent(id)}/valuation?versionId=${encodeURIComponent(versionId)}`)

export interface LiveQuote {
  state: 'LIVE' | 'WAITING' | 'CLOSED' | 'STALE' | 'DISCONNECTED' | 'DISABLED'
  price: string | null
  currency: 'HKD'
  quoteTime: string | null
  receivedAt: string | null
}
export const pilotLiveQuote = () => request<LiveQuote>('/instruments/HK00700/realtime')


export type BreadthState='RUNNING'|'DONE'|'FAILED'
export interface ExcludedReasons{noData:number;staleDate:number;suspended:number;invalid:number;noPrevious:number}
export interface BreadthBucket{key:string;label:string;count:number;tone:'up'|'flat'|'down'}
export interface MarketSentiment{
 state:BreadthState;tradeDate:string|null;directoryTotal:number|null;participated:number|null;
 up:number|null;down:number|null;flat:number|null;excluded:number|null;
 excludedReasons:ExcludedReasons|null;finished:string|null;
 totalAmountYuan?:string|null;amountMissing?:number|null;
 limitUpApprox?:number|null;limitDownApprox?:number|null;
 strongUp?:number|null;strongDown?:number|null;
 limitRuleNote?:string|null;distribution?:BreadthBucket[]|null;
}
export type RankingType='GAIN'|'LOSS'|'TURNOVER'|'RETURN5'|'RETURN20'
export interface RankedStock{rank:number;instrumentId:string;name:string;date:string;close:string;changePercent:string;amountYuan:string|null;return5:string|null;return20:string|null}
export interface MarketRanking{
 state:BreadthState;tradeDate:string|null;directoryTotal:number|null;participated:number|null;missing:number|null;
 type:RankingType;page:number;size:number;total:number|null;totalPages:number|null;metricMissing:number|null;
 finished:string|null;items:RankedStock[]
}
export const marketSentiment=()=>request<MarketSentiment>('/instruments/market-sentiment')
export const marketRanking=(type:RankingType,page=1,size=20)=>request<MarketRanking>(`/instruments/market-ranking?type=${type}&page=${page}&size=${size}`)
