import {it,expect,vi,afterEach} from 'vitest'
import * as api from './marketQuality'
import type {QualityReport} from './marketQuality'
import {report,emptyReport,fullReport,truncatedReport} from '../pages/admin/data-quality/marketQualityFixtures'

afterEach(()=>vi.unstubAllGlobals())
function response(data:unknown,status=200){return new Response(JSON.stringify({code:status===200?'OK':'ERROR',message:'x',data}),{status,headers:{'Content-Type':'application/json'}})}
function fetchOnce(data:unknown){const fetch=vi.fn().mockResolvedValue(response(data));vi.stubGlobal('fetch',fetch);return fetch}
const SH={market:'SH' as const,date:'2026-10-22'}

it('sends one bounded GET with exact query and accepts full, empty and truncated reports',async()=>{
  const fetch=fetchOnce(report())
  const value=await api.getQuality(SH)
  expect(fetch).toHaveBeenCalledOnce()
  expect(fetch.mock.calls[0]?.[0]).toBe('/api/v1/admin/market-data/quality?market=SH&date=2026-10-22')
  expect(fetch.mock.calls[0]?.[1]).toMatchObject({method:'GET',credentials:'include',cache:'no-store'})
  expect(value).toMatchObject({market:'SH',date:'2026-10-22',expectedCount:6,coveredCount:2,missingCount:4,coveragePercent:33.33,detailTruncated:false})
  expect(value.reasons.map(x=>x.code)).toEqual(['NO_AVAILABLE_VERSION','NO_BAR','SUSPENDED'])
  expect(value.missing.map(x=>x.instrumentId)).toEqual(['SH600036','SH600276','SH601318','SHI000300'])
  expect(value.bySecurityType.map(x=>x.securityType)).toEqual(['STOCK','INDEX'])
  expect(value.bySecurityType[0]).toMatchObject({expectedCount:5,coveredCount:2,missingCount:3,coveragePercent:40})
  expect(value.failedTasks.link).toBe('/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-22&createdTo=2026-10-22')
  vi.unstubAllGlobals()
  fetchOnce(emptyReport('SZ','2026-10-21'))
  const empty=await api.getQuality({market:'SZ',date:'2026-10-21'})
  expect(empty.coveragePercent).toBeNull()
  expect(empty.expectedCount).toBe(0)
  vi.unstubAllGlobals()
  fetchOnce(fullReport('HK','2026-10-20'))
  const full=await api.getQuality({market:'HK',date:'2026-10-20'})
  expect(full.coveragePercent).toBe(100)
  expect(full.missing).toEqual([])
  vi.unstubAllGlobals()
  fetchOnce(truncatedReport())
  const truncated=await api.getQuality(SH)
  expect(truncated.detailTruncated).toBe(true)
  expect(truncated.missing).toHaveLength(500)
  expect(truncated.missingCount).toBe(501)
  expect(truncated.reasons[0]).toEqual({code:'NO_AVAILABLE_VERSION',count:1,samples:[]})
  expect(truncated.reasons[1]?.samples).toHaveLength(10)
})

it('rejects reports that break reconciliation, coverage honesty or fail-task linkage',async()=>{
  const cases:[string,()=>QualityReport][]=[]
  const add=(name:string,mutate:(r:QualityReport)=>void,make:()=>QualityReport=report)=>{cases.push([name,()=>{const r=make();mutate(r);return r}])}
  add('wrong definition',r=>{r.definitionVersion='bad' as never})
  add('wrong market echo',r=>{r.market='SZ'})
  add('wrong date echo',r=>{r.date='2026-10-21'})
  add('bad queriedAt',r=>{r.queriedAt='not-a-time'})
  add('expected mismatch',r=>{r.expectedCount=7})
  add('covered+missing mismatch',r=>{r.missingCount=3})
  add('string count',r=>{r.expectedCount='6' as never})
  add('fake 100 percent',r=>{r.coveragePercent=100})
  add('coverage inconsistent',r=>{r.coveragePercent=33.3})
  add('coverage null when expected non-zero',r=>{r.coveragePercent=null})
  add('coverage non-null on empty market',r=>{r.coveragePercent=0},()=>emptyReport())
  add('coverage 100 while covered<expected',r=>{r.expectedCount=6;r.coveredCount=6;r.coveragePercent=99.99})
  add('detailLimit changed',r=>{r.detailLimit=499})
  add('truncated mismatch',r=>{r.detailTruncated=true})
  add('missingCount above detail but not truncated',r=>{r.missingCount=501;r.expectedCount=503;r.coveredCount=2})
  add('missing unsorted',r=>{r.missing=[r.missing[1]!,r.missing[0]!,r.missing[2]!,r.missing[3]!]})
  add('missing duplicate',r=>{r.missing=[r.missing[0]!,r.missing[0]!,r.missing[2]!,r.missing[3]!]})
  add('missing wrong market prefix',r=>{r.missing[0]={instrumentId:'SZ000001',reason:'NO_AVAILABLE_VERSION'}})
  add('missing unknown reason',r=>{r.missing[0]={instrumentId:'SH600036',reason:'OTHER' as never}})
  add('missing too short',r=>{r.missing=r.missing.slice(0,3)})
  add('reason sum mismatch',r=>{r.reasons[0]!.count=2})
  add('reason zero count',r=>{r.reasons[0]!.count=1;r.reasons=[...r.reasons,{code:'INVALID_BAR',count:0,samples:[]}]})
  add('reason order wrong',r=>{r.reasons=[r.reasons[1]!,r.reasons[0]!,r.reasons[2]!]})
  add('reason sample outside detail',r=>{r.reasons[0]!.samples=['SH600000']})
  add('reason sample wrong reason',r=>{r.reasons[1]!.samples=['SH600036']})
  add('reason sample duplicate',r=>{r.reasons[1]!.samples=['SH601318','SH601318']})
  add('reason count inconsistent with detail',r=>{r.reasons=[{code:'NO_AVAILABLE_VERSION',count:2,samples:[]},{code:'NO_BAR',count:1,samples:['SH601318']},{code:'SUSPENDED',count:1,samples:['SH600276']}]})
  add('missing reason not declared',r=>{r.reasons=r.reasons.slice(0,2);r.reasons[1]!.count=2})
  add('type unknown',r=>{r.bySecurityType=[{securityType:'BOND' as never,expectedCount:6,coveredCount:2,missingCount:4,coveragePercent:33.33}]})
  add('type order wrong',r=>{r.bySecurityType=[r.bySecurityType[1]!,r.bySecurityType[0]!]})
  add('type sum mismatch',r=>{r.bySecurityType[0]!.expectedCount=4})
  add('type coverage inconsistent',r=>{r.bySecurityType[0]!.coveragePercent=41})
  add('type missing mismatch',r=>{r.bySecurityType[0]!.missingCount=2})
  add('empty market with types',r=>{r.bySecurityType=[{securityType:'STOCK',expectedCount:1,coveredCount:0,missingCount:1,coveragePercent:0}]},()=>emptyReport())
  add('failed tasks link mismatch',r=>{r.failedTasks.link='/admin/tasks?type=MARKET_REFRESH&state=FAILED&createdFrom=2026-10-21&createdTo=2026-10-21'})
  add('failed tasks query mismatch',r=>{r.failedTasks.query='type=MARKET_REFRESH&state=FAILED'})
  add('failed tasks state mismatch',r=>{r.failedTasks.state='CANCELLED' as never})
  add('failed tasks date mismatch',r=>{r.failedTasks.createdTo='2026-10-21'})
  add('failed tasks path mismatch',r=>{r.failedTasks.path='/admin/data' as never})
  for(const [name,make] of cases){
    vi.unstubAllGlobals();fetchOnce(make())
    await expect(api.getQuality(SH),name).rejects.toMatchObject({code:'INVALID_RESPONSE'})
  }
})

it('rejects invalid caller queries without sending a request',async()=>{
  const fetch=vi.fn();vi.stubGlobal('fetch',fetch)
  for(const bad of [{market:'US',date:'2026-10-22'},{market:'sh',date:'2026-10-22'},{market:'SH',date:'2026-2-3'},{market:'SH',date:'2026-02-30'},{market:'SH',date:''}] as unknown as api.QualityQuery[]){
    await expect(api.getQuality(bad)).rejects.toMatchObject({code:'VALIDATION_FAILED'})
  }
  expect(fetch).not.toHaveBeenCalled()
})

it('propagates server query/permission errors and dispatches session expiry for admin paths',async()=>{
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'MARKET_ADMIN_QUERY_INVALID',message:'查询条件不正确，请核对后重试'}),{status:400})))
  await expect(api.getQuality(SH)).rejects.toMatchObject({code:'MARKET_ADMIN_QUERY_INVALID',status:400})
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'ACCESS_DENIED',message:'仅管理员'}),{status:403})))
  await expect(api.getQuality(SH)).rejects.toMatchObject({code:'ACCESS_DENIED',status:403})
  const listener=vi.fn();window.addEventListener('aistock:auth-required',listener)
  try{
    vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'AUTH_REQUIRED',data:null}),{status:401})))
    await expect(api.getQuality(SH)).rejects.toMatchObject({status:401})
    expect(listener).toHaveBeenCalledOnce()
  }finally{window.removeEventListener('aistock:auth-required',listener)}
})

it('rejects non-object or non-json payloads instead of fabricating coverage',async()=>{
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response(null)))
  await expect(api.getQuality(SH)).rejects.toMatchObject({code:'INVALID_RESPONSE'})
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(response([])))
  await expect(api.getQuality(SH)).rejects.toMatchObject({code:'INVALID_RESPONSE'})
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response('not-json',{status:200})))
  await expect(api.getQuality(SH)).rejects.toMatchObject({code:'INVALID_RESPONSE'})
})
