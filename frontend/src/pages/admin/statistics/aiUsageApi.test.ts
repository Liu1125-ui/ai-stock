import {it,expect,vi,afterEach} from 'vitest'
import * as api from '../../../api/aiUsage'
import {aiUsage,emptyAiUsage,window} from './statisticsFixtures'
afterEach(()=>vi.unstubAllGlobals())
function response(data:unknown){return new Response(JSON.stringify({code:'OK',data}),{status:200,headers:{'Content-Type':'application/json'}})}
async function rejectWith(data:unknown){vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(data)));await expect(api.getAiUsage(window)).rejects.toMatchObject({code:'INVALID_RESPONSE'})}

it('sends only GET for the explicit window and keeps exact count strings',async()=>{
 const big='9007199254740992'
 const data=aiUsage();data.events=big;data.success=big;data.failed='0';data.cacheHits='0';data.externalRequests=big;data.cacheHitRate='0.00';data.unknownTokenUsageEvents='0';data.tokenUsage={knownEvents:big,unknownEvents:'0',promptTokens:'1',completionTokens:'2',totalTokens:'3',partial:false};data.kinds=[{key:'STOCK_ANALYSIS',count:big},{key:'PREDICTION_EXPLANATION',count:'0'},{key:'COMPARISON_EXPLANATION',count:'0'},{key:'STOCK_QUESTION',count:'0'},{key:'PORTFOLIO_QUESTION',count:'0'},{key:'QUICK_COMPARISON',count:'0'}];data.errorCodes=[];data.concurrency={...data.concurrency,busyRejects:'0'}
 const fetch=vi.fn().mockResolvedValue(response(data));vi.stubGlobal('fetch',fetch)
 const result=await api.getAiUsage(window)
 expect(result.events).toBe('9007199254740992')
 expect(result.tokenUsage.totalTokens).toBe('3')
 expect(fetch.mock.calls[0]?.[0]).toBe('/api/v1/admin/statistics/ai-usage?from=2026-10-16&to=2026-10-22')
 expect(fetch.mock.calls[0]?.[1]).toMatchObject({method:'GET',credentials:'include',cache:'no-store'})
})

it('accepts a consistent empty window with null rate and unknown token totals',async()=>{
 vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(emptyAiUsage())))
 const result=await api.getAiUsage(window)
 expect(result.events).toBe('0');expect(result.cacheHitRate).toBeNull();expect(result.tokenUsage.promptTokens).toBeNull();expect(result.errorCodes).toEqual([]);expect(result.kinds.every(k=>k.count==='0')).toBe(true)
})

it('rejects totals that do not reconcile with events, kinds or error codes',async()=>{
 const bad=aiUsage();bad.success='6';await rejectWith(bad)
 const kinds=aiUsage();kinds.kinds[0]!.count='3';await rejectWith(kinds)
 const codes=aiUsage();codes.errorCodes=[{key:'AI_BUSY',count:'1'}];await rejectWith(codes)
 const tokens=aiUsage();tokens.tokenUsage.knownEvents='6';await rejectWith(tokens)
})

it('rejects a cache hit rate that does not match cacheHits / events',async()=>{
 const bad=aiUsage();bad.cacheHitRate='12.51';await rejectWith(bad)
 const empty=emptyAiUsage();empty.cacheHitRate='0.00';await rejectWith(empty)
 const events=aiUsage();events.cacheHitRate='12.50';events.events='9';events.success='6';events.failed='2';events.cacheHits='1';events.kinds[0]!.count='3';events.unknownTokenUsageEvents='3';events.tokenUsage.knownEvents='6';await rejectWith(events)
})

it('rejects extra fields that could carry question, answer or secret data',async()=>{
 await rejectWith({...aiUsage(),question:'SENTINEL-QUESTION-BODY'})
 await rejectWith({...aiUsage(),answer:'SENTINEL-ANSWER-BODY'})
 await rejectWith({...aiUsage(),apiKey:'SENTINEL-API-KEY'})
 const nested=aiUsage() as unknown as Record<string,unknown>;nested.unknown={...(aiUsage().unknown),question:'SENTINEL'}
 await rejectWith(nested)
 const kinds=aiUsage();(kinds.kinds[0] as unknown as Record<string,unknown>).answer='SENTINEL';await rejectWith(kinds)
})

it('rejects mismatched window metadata and malformed counts or notes',async()=>{
 const meta=aiUsage();meta.meta.window.from='2026-01-01';await rejectWith(meta)
 const def=aiUsage();def.meta.definitionVersion='other';await rejectWith(def)
 const count=aiUsage();count.events='-1';await rejectWith(count)
 const notes=aiUsage() as unknown as {unknown:Record<string,unknown>};notes.unknown={...notes.unknown,privacy:''};await rejectWith(notes)
 const limit=aiUsage();limit.concurrency.limit='0';await rejectWith(limit)
 const busy=aiUsage();busy.concurrency.busyRejects='9';await rejectWith(busy)
})
