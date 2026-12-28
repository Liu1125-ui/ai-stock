import {request,ApiError} from './auth'

export interface AiUsageWindow {from:string;to:string}
export interface AiUsageMeta {window:AiUsageWindow&{timeZone:string};queriedAt:string;definitionVersion:string}
export interface AiUsageCount {key:string;count:string}
export interface AiUsageTokenUsage {knownEvents:string;unknownEvents:string;promptTokens:string|null;completionTokens:string|null;totalTokens:string|null;partial:boolean}
export interface AiUsageConcurrency {limit:string;busyRejects:string;busyErrorCode:string;scope:string;basis:string}
export interface AiUsageUnknown {tokenUsage:string;unknownTokenUsageEvents:string;cacheHitRate:string;externalRequests:string;concurrency:string;privacy:string;empty:string}
export interface AiUsageSummary {meta:AiUsageMeta;events:string;success:string;failed:string;cacheHits:string;externalRequests:string;cacheHitRate:string|null;unknownTokenUsageEvents:string;tokenUsage:AiUsageTokenUsage;kinds:AiUsageCount[];errorCodes:AiUsageCount[];concurrency:AiUsageConcurrency;unknown:AiUsageUnknown}

/** Fixed order shared with the prediction service; the API returns every supported kind even when a count is zero. */
export const AI_USAGE_KINDS=['STOCK_ANALYSIS','PREDICTION_EXPLANATION','COMPARISON_EXPLANATION','STOCK_QUESTION','PORTFOLIO_QUESTION','QUICK_COMPARISON','STRATEGY_EXPLANATION'] as const
const TOP_LEVEL=['meta','events','success','failed','cacheHits','externalRequests','cacheHitRate','unknownTokenUsageEvents','tokenUsage','kinds','errorCodes','concurrency','unknown']
const META_KEYS=['window','queriedAt','definitionVersion']
const WINDOW_KEYS=['from','to','timeZone']
const TOKEN_KEYS=['knownEvents','unknownEvents','promptTokens','completionTokens','totalTokens','partial']
const CONCURRENCY_KEYS=['limit','busyRejects','busyErrorCode','scope','basis']
const UNKNOWN_KEYS=['tokenUsage','unknownTokenUsageEvents','cacheHitRate','externalRequests','concurrency','privacy','empty']
const PAIR_KEYS=['key','count']

function fail():never {throw new ApiError('INVALID_RESPONSE','AI 用量响应不完整或格式不正确，请稍后刷新',502)}
function object(value:unknown):Record<string,unknown>{if(!value||typeof value!=='object'||Array.isArray(value))fail();return value as Record<string,unknown>}
function exactKeys(row:Record<string,unknown>,keys:string[]){const actual=Object.keys(row);if(actual.length!==keys.length||keys.some(k=>!Object.prototype.hasOwnProperty.call(row,k)))fail()}
function count(value:unknown):asserts value is string {if(typeof value!=='string'||!/^(0|[1-9][0-9]{0,18})$/.test(value)||BigInt(value)>9223372036854775807n)fail()}
function text(value:unknown,max=256){if(typeof value!=='string'||value.length===0||value.length>max)fail()}
function time(value:unknown){if(typeof value!=='string'||value.length>64||!Number.isFinite(Date.parse(value))||!/(Z|[+-][0-9]{2}:[0-9]{2})$/.test(value))fail()}
function date(value:unknown){if(typeof value!=='string'||!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value)||!Number.isFinite(Date.parse(value+'T00:00:00Z'))||new Date(value+'T00:00:00Z').toISOString().slice(0,10)!==value)fail()}
function sum(rows:AiUsageCount[]){return rows.reduce((n,x)=>n+BigInt(x.count),0n)}
function expectedRate(cacheHits:string,events:string){const n=BigInt(cacheHits),d=BigInt(events);const scaled=(n*10000n*2n+d)/(d*2n);return (scaled/100n).toString()+'.'+(scaled%100n).toString().padStart(2,'0')}
function validateMeta(value:unknown,window:AiUsageWindow){const m=object(value);exactKeys(m,META_KEYS);const w=object(m.window);exactKeys(w,WINDOW_KEYS);date(w.from);date(w.to);if(w.from!==window.from||w.to!==window.to||w.timeZone!=='Asia/Shanghai')fail();if(m.definitionVersion!=='admin-statistics-v1')fail();time(m.queriedAt);return {window:{from:w.from as string,to:w.to as string,timeZone:'Asia/Shanghai' as const},queriedAt:m.queriedAt as string,definitionVersion:'admin-statistics-v1' as const}}
function counts(value:unknown,keys:string[],ordered?:readonly string[]){const rows=Array.isArray(value)?value.map(object):fail();const seen=new Set<string>();const out:Record<string,unknown>[]=[];for(const row of rows){exactKeys(row,PAIR_KEYS);text(row.key);count(row.count);if(seen.has(row.key as string))fail();seen.add(row.key as string);out.push(row)}if(ordered&&(out.length!==ordered.length||out.some((row,i)=>row.key!==ordered[i])))fail();return out}
function notes(value:unknown,keys:string[]){const n=object(value);exactKeys(n,keys);for(const k of keys)text(n[k],512);return n}

/** Reads the admin AI usage summary; rejects any response outside the metadata whitelist or with inconsistent totals. */
export async function getAiUsage(window:AiUsageWindow):Promise<AiUsageSummary>{
 const query=new URLSearchParams({from:window.from,to:window.to}).toString()
 const r=object(await request<unknown>('/admin/statistics/ai-usage?'+query))
 exactKeys(r,TOP_LEVEL)
 const meta=validateMeta(r.meta,window)
 count(r.events);count(r.success);count(r.failed);count(r.cacheHits);count(r.externalRequests);count(r.unknownTokenUsageEvents)
 const kindsOrder=Array.isArray(r.kinds)&&r.kinds.length===AI_USAGE_KINDS.length-1
  ? AI_USAGE_KINDS.slice(0,-1) : AI_USAGE_KINDS
 const kinds=counts(r.kinds,PAIR_KEYS,kindsOrder) as unknown as AiUsageCount[]
 const codes=counts(r.errorCodes,PAIR_KEYS) as unknown as AiUsageCount[]
 for(const code of codes){if(!/^[A-Z0-9_]{1,64}$/.test(code.key)||BigInt(code.count)<=0n)fail()}
 const events=BigInt(r.events),success=BigInt(r.success),failed=BigInt(r.failed),cacheHits=BigInt(r.cacheHits),externalRequests=BigInt(r.externalRequests)
 if(success+failed+cacheHits!==events||externalRequests<success||cacheHits+externalRequests>events)fail()
 if(sum(kinds)!==events||sum(codes)!==failed)fail()
 const rate=r.cacheHitRate
 if(events===0n){if(rate!==null)fail()}else{if(typeof rate!=='string'||!/^(0|[1-9][0-9]{0,2})\.[0-9]{2}$/.test(rate)||rate!==expectedRate(r.cacheHits,events.toString()))fail()}
 const token=object(r.tokenUsage);exactKeys(token,TOKEN_KEYS)
 count(token.knownEvents);count(token.unknownEvents)
 for(const k of ['promptTokens','completionTokens','totalTokens'] as const){const v=token[k];if(v!==null)count(v)}
 if(typeof token.partial!=='boolean')fail()
 const known=BigInt(token.knownEvents),unknown=BigInt(token.unknownEvents)
 if(known+unknown!==events||unknown!==BigInt(r.unknownTokenUsageEvents)||token.partial!==(unknown>0n))fail()
 if(known===0n&&(token.promptTokens!==null||token.completionTokens!==null||token.totalTokens!==null))fail()
 if(known>0n&&token.promptTokens===null&&token.completionTokens===null&&token.totalTokens===null)fail()
 const concurrency=object(r.concurrency);exactKeys(concurrency,CONCURRENCY_KEYS)
 count(concurrency.limit);count(concurrency.busyRejects)
 if(!/^[1-9][0-9]{0,3}$/.test(concurrency.limit as string)||concurrency.busyErrorCode!=='AI_BUSY')fail()
 if(BigInt(concurrency.busyRejects)>failed)fail()
 text(concurrency.scope,128);text(concurrency.basis,256)
 const unknownNotes=notes(r.unknown,UNKNOWN_KEYS) as unknown as AiUsageUnknown
 return {meta,events:r.events,success:r.success,failed:r.failed,cacheHits:r.cacheHits,externalRequests:r.externalRequests,cacheHitRate:rate as string|null,unknownTokenUsageEvents:r.unknownTokenUsageEvents,tokenUsage:{knownEvents:token.knownEvents,unknownEvents:token.unknownEvents,promptTokens:token.promptTokens as string|null,completionTokens:token.completionTokens as string|null,totalTokens:token.totalTokens as string|null,partial:token.partial},kinds,errorCodes:codes,concurrency:{limit:concurrency.limit as string,busyRejects:concurrency.busyRejects as string,busyErrorCode:'AI_BUSY',scope:concurrency.scope as string,basis:concurrency.basis as string},unknown:unknownNotes}
}
