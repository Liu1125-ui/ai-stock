import {request,ApiError} from './auth'

export const QUALITY_MARKETS=['SH','SZ','HK'] as const
export type QualityMarket=typeof QUALITY_MARKETS[number]
export const QUALITY_REASONS=['NO_AVAILABLE_VERSION','NO_BAR','SUSPENDED','INVALID_BAR'] as const
export type QualityReasonCode=typeof QUALITY_REASONS[number]
export const QUALITY_SECURITY_TYPES=['STOCK','ETF','INDEX','HK_STOCK','DEMO','OTHER','UNKNOWN'] as const
export type QualitySecurityType=typeof QUALITY_SECURITY_TYPES[number]
export const QUALITY_DEFINITION='admin-market-quality-v1'
export const QUALITY_DETAIL_LIMIT=500
export interface QualityQuery{market:QualityMarket;date:string}
export interface QualityReason{code:QualityReasonCode;count:number;samples:string[]}
export interface QualityMissing{instrumentId:string;reason:QualityReasonCode}
export interface QualityTypeCoverage{securityType:QualitySecurityType;expectedCount:number;coveredCount:number;missingCount:number;coveragePercent:number|null}
export interface FailedTaskQuery{type:'MARKET_REFRESH';state:'FAILED';createdFrom:string;createdTo:string;path:'/admin/tasks';query:string;link:string}
export interface QualityReport {
  lastOpenDate?:string|null
  queriedAt:string
  definitionVersion:typeof QUALITY_DEFINITION
  market:QualityMarket
  date:string
  expectedCount:number
  coveredCount:number
  missingCount:number
  coveragePercent:number|null
  reasons:QualityReason[]
  missing:QualityMissing[]
  bySecurityType:QualityTypeCoverage[]
  detailLimit:number
  detailTruncated:boolean
  failedTasks:FailedTaskQuery
}

function check(ok:unknown):asserts ok {if(!ok)throw new ApiError('INVALID_RESPONSE','数据质量响应不完整，请重新查询',502)}
function badQuery(){return new ApiError('VALIDATION_FAILED','查询条件不正确，请核对后重试',400)}
function object(v:unknown):Record<string,unknown>{check(v!==null&&typeof v==='object'&&!Array.isArray(v));return v as Record<string,unknown>}
function integer(v:unknown):number{check(typeof v==='number'&&Number.isSafeInteger(v)&&v>=0);return v as number}
function canonicalDate(v:unknown):v is string {
  if(typeof v!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(v))return false
  const parsed=new Date(v+'T00:00:00Z')
  return Number.isFinite(parsed.getTime())&&parsed.toISOString().slice(0,10)===v
}
function instant(v:unknown):string{check(typeof v==='string'&&/^\d{4}-\d{2}-\d{2}T/.test(v)&&Number.isFinite(Date.parse(v)));return v as string}
function instrument(v:unknown,market:QualityMarket):string {
  check(typeof v==='string'&&v.length>=4&&v.length<=64&&/^[A-Za-z0-9._-]+$/.test(v)&&v.startsWith(market))
  return v as string
}
function reasonCode(v:unknown):QualityReasonCode{check(typeof v==='string'&&(QUALITY_REASONS as readonly string[]).includes(v));return v as QualityReasonCode}
function queryMarket(v:unknown):QualityMarket{if(typeof v!=='string'||!(QUALITY_MARKETS as readonly string[]).includes(v))throw badQuery();return v as QualityMarket}
function queryDate(v:unknown):string{if(!canonicalDate(v))throw badQuery();return v}

/**
 * 38 数据质量：GET /admin/market-data/quality（request 基路径 /api/v1）。
 * 对响应做严格校验：不伪造 100%、covered+missing=expected、sum(reasons.count)=missing、样本必须落在返回明细中、
 * 明细升序且上限 500、失败任务跳转 query/link 必须精确等于当日 MARKET_REFRESH/FAILED 筛选。
 */
export async function getQuality(query:QualityQuery):Promise<QualityReport> {
  const market=queryMarket(query?.market),date=queryDate(query?.date)
  const raw=object(await request<unknown>('/admin/market-data/quality?'+new URLSearchParams({market,date}).toString()))
  check(raw.definitionVersion===QUALITY_DEFINITION)
  const queriedAt=instant(raw.queriedAt)
  check(raw.market===market&&raw.date===date)
  const expectedCount=integer(raw.expectedCount),coveredCount=integer(raw.coveredCount),missingCount=integer(raw.missingCount)
  check(coveredCount+missingCount===expectedCount)
  const detailLimit=integer(raw.detailLimit)
  check(detailLimit===QUALITY_DETAIL_LIMIT)
  check(typeof raw.detailTruncated==='boolean')
  check(Array.isArray(raw.missing)&&raw.missing.length<=detailLimit)
  const missing:QualityMissing[]=[]
  const seen=new Set<string>();let previous=''
  for(const entry of raw.missing as unknown[]){
    const item=object(entry),instrumentId=instrument(item.instrumentId,market),reason=reasonCode(item.reason)
    check(!seen.has(instrumentId));seen.add(instrumentId);check(instrumentId>previous);previous=instrumentId
    missing.push({instrumentId,reason})
  }
  check(missing.length===Math.min(missingCount,detailLimit))
  check(raw.detailTruncated===(missingCount>detailLimit))
  // 空市场 coveragePercent 必须为 null；非空市场必须与 covered/expected 一致，非全覆盖时不得显示 100%。
  if(expectedCount===0)check(raw.coveragePercent===null)
  else {
    check(typeof raw.coveragePercent==='number'&&Number.isFinite(raw.coveragePercent))
    const percent=raw.coveragePercent as number
    check(percent>=0&&percent<=100)
    check(Math.abs(percent-coveredCount*100/expectedCount)<=0.005000001)
    check(coveredCount===expectedCount?Math.abs(percent-100)<=1e-9:percent<100)
  }
  check(Array.isArray(raw.reasons)&&raw.reasons.length<=QUALITY_REASONS.length)
  const reasons:QualityReason[]=[]
  const counts=new Map<QualityReasonCode,number>()
  let lastIndex=-1,total=0
  for(const entry of raw.reasons as unknown[]){
    const item=object(entry),code=reasonCode(item.code),count=integer(item.count)
    check(count>0);const index=QUALITY_REASONS.indexOf(code);check(index>lastIndex);lastIndex=index
    check(!counts.has(code));counts.set(code,count);total+=count
    check(Array.isArray(item.samples)&&item.samples.length<=Math.min(count,30))
    const samples:string[]=[];const seenSamples=new Set<string>()
    for(const value of item.samples as unknown[]){
      const sample=instrument(value,market);check(!seenSamples.has(sample));seenSamples.add(sample)
      const row=missing.find(entry=>entry.instrumentId===sample)
      check(row!==undefined&&row.reason===code)
      samples.push(sample)
    }
    reasons.push({code,count,samples})
  }
  check(total===missingCount)
  for(const item of missing)check(counts.has(item.reason))
  for(const reason of reasons){
    const inDetail=missing.filter(item=>item.reason===reason.code).length
    check(reason.count>=inDetail)
    if(!raw.detailTruncated)check(reason.count===inDetail)
  }
  // 按证券类型拆分：类型、顺序、分项对账、覆盖率诚实性均须与总口径一致。
  check(Array.isArray(raw.bySecurityType))
  check(expectedCount===0?raw.bySecurityType.length===0:raw.bySecurityType.length>0)
  const bySecurityType:QualityTypeCoverage[]=[]
  const seenTypes=new Set<QualitySecurityType>()
  let typeExpected=0,typeCovered=0,typeMissing=0,lastTypeIndex=-1
  for(const entry of raw.bySecurityType as unknown[]){
    const item=object(entry),securityType=item.securityType
    check(typeof securityType==='string'&&(QUALITY_SECURITY_TYPES as readonly string[]).includes(securityType))
    const type=securityType as QualitySecurityType
    const index=QUALITY_SECURITY_TYPES.indexOf(type)
    check(index>lastTypeIndex&&!seenTypes.has(type));lastTypeIndex=index;seenTypes.add(type)
    const typeExpectedCount=integer(item.expectedCount),typeCoveredCount=integer(item.coveredCount),typeMissingCount=integer(item.missingCount)
    check(typeExpectedCount>0&&typeCoveredCount<=typeExpectedCount&&typeMissingCount===typeExpectedCount-typeCoveredCount)
    if(typeExpectedCount===0)check(item.coveragePercent===null)
    else {
      check(typeof item.coveragePercent==='number'&&Number.isFinite(item.coveragePercent))
      const percent=item.coveragePercent as number
      check(percent>=0&&percent<=100)
      check(Math.abs(percent-typeCoveredCount*100/typeExpectedCount)<=0.005000001)
      check(typeCoveredCount===typeExpectedCount?Math.abs(percent-100)<=1e-9:percent<100)
    }
    typeExpected+=typeExpectedCount;typeCovered+=typeCoveredCount;typeMissing+=typeMissingCount
    bySecurityType.push({securityType:type,expectedCount:typeExpectedCount,coveredCount:typeCoveredCount,missingCount:typeMissingCount,coveragePercent:item.coveragePercent as number|null})
  }
  check(typeExpected===expectedCount&&typeCovered===coveredCount&&typeMissing===missingCount)
  const failed=object(raw.failedTasks)
  const expectedQuery=`type=MARKET_REFRESH&state=FAILED&createdFrom=${date}&createdTo=${date}`
  check(failed.type==='MARKET_REFRESH'&&failed.state==='FAILED'&&failed.createdFrom===date&&failed.createdTo===date&&failed.path==='/admin/tasks'&&failed.query===expectedQuery&&failed.link==='/admin/tasks?'+expectedQuery)
  return {
    lastOpenDate:raw.lastOpenDate==null?null:queryDate(raw.lastOpenDate),queriedAt,definitionVersion:QUALITY_DEFINITION,market,date,expectedCount,coveredCount,missingCount,
    coveragePercent:raw.coveragePercent as number|null,
    reasons,missing,bySecurityType,detailLimit,detailTruncated:raw.detailTruncated as boolean,
    failedTasks:{type:'MARKET_REFRESH',state:'FAILED',createdFrom:date,createdTo:date,path:'/admin/tasks',query:expectedQuery,link:'/admin/tasks?'+expectedQuery}
  }
}
