import {afterEach,it,expect,vi} from 'vitest'
import {listUserAudits,listModelAudits} from './audits'
import {userAudit,modelAudit} from '../pages/admin/audits/auditFixtures'

afterEach(()=>vi.unstubAllGlobals())
function respond(data:unknown,status=200){const fetch=vi.fn().mockResolvedValue(new Response(JSON.stringify({code:status===200?'OK':'FAILED',data,message:status===200?undefined:'失败'}),{status}));vi.stubGlobal('fetch',fetch);return fetch}

it('reads both endpoints with GET, credentials and only the validated trace/limit query',async()=>{
  const fetch=respond([userAudit(1)])
  await listUserAudits(' trace-1 ',5)
  const [url,options]=fetch.mock.calls[0]!
  expect(url).toBe('/api/v1/admin/audits?traceId=trace-1&limit=5')
  expect(options).toMatchObject({method:'GET',credentials:'include',cache:'no-store'})
  const fetchModel=respond([modelAudit(1)])
  await listModelAudits(undefined,20)
  expect(fetchModel.mock.calls[0]![0]).toBe('/api/v1/admin/model-audits?limit=20')
})

it('adds targetId only when filtering user audits by announcement/target',async()=>{
  const fetch=respond([userAudit(1)])
  await listUserAudits(' trace-1 ',5,' 00000000-0000-0000-0000-0000000000aa ')
  expect(fetch.mock.calls[0]![0]).toBe('/api/v1/admin/audits?traceId=trace-1&targetId=00000000-0000-0000-0000-0000000000aa&limit=5')
  const second=respond([userAudit(1)])
  await listUserAudits(undefined,20,'   ')
  expect(second.mock.calls[0]![0]).toBe('/api/v1/admin/audits?limit=20')
})

it('maps model traceId from the derived field and falls back to operationId',async()=>{
  respond([modelAudit(1),{...modelAudit(2),traceId:undefined},{eventId:'event-3',operationId:null,modelId:'model-3',actorId:null,actionCode:'REGISTER',occurredAt:'2026-12-16T00:00:00Z',source:'MODEL'}])
  const rows=await listModelAudits('',20)
  expect(rows[0]!.traceId).toBe('op-1')
  expect(rows[1]!.traceId).toBe('op-2')
  expect(rows[2]!.traceId).toBeNull()
})

it('drops sensitive or non-whitelisted server fields instead of forwarding them',async()=>{
  respond([{...userAudit(1),email:'member@example.com',password:'secret',token:'token-value',requestBody:'raw',reason:'内部理由'}])
  const user=await listUserAudits('',20)
  expect(Object.keys(user[0]!).sort()).toEqual(['action','auditId','occurredAt','operatorId','result','source','targetId','traceId'])
  expect(JSON.stringify(user)).not.toContain('member@example.com')
  respond([{...modelAudit(1),reason:'审核理由原文',resultJson:'{"secret":1}',requestHash:'hash',email:'member@example.com'}])
  const model=await listModelAudits('',20)
  expect(Object.keys(model[0]!).sort()).toEqual(['actionCode','actorId','eventId','modelId','occurredAt','operationId','source','traceId'])
  expect(JSON.stringify(model)).not.toContain('审核理由原文')
  expect(JSON.stringify(model)).not.toContain('secret')
})

it('rejects malformed pages, wrong sources and unsafe content types',async()=>{
  for(const payload of [null,{},'[]',[undefined],[{...userAudit(1),source:'MODEL'}],[{...userAudit(1),auditId:1}],[{...userAudit(1),occurredAt:'not-a-time'}]]){
    respond(payload)
    await expect(listUserAudits('',20)).rejects.toMatchObject({code:'INVALID_RESPONSE',status:502})
  }
  for(const payload of [[{...modelAudit(1),source:'USER'}],[{...modelAudit(1),operationId:5}],[{...modelAudit(1),traceId:5}]]){
    respond(payload)
    await expect(listModelAudits('',20)).rejects.toMatchObject({code:'INVALID_RESPONSE',status:502})
  }
})

it('preserves access denial status for the page to handle',async()=>{
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(JSON.stringify({code:'ACCESS_DENIED',message:'无权限',data:null}),{status:403})))
  await expect(listUserAudits('',20)).rejects.toMatchObject({status:403,code:'ACCESS_DENIED'})
})
