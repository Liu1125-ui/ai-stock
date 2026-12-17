import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {resetCsrf} from './auth'
import {listNotices,markNoticeRead} from './messages'

const response=(data:unknown)=>new Response(JSON.stringify({code:'OK',data}),{status:200,headers:{'Content-Type':'application/json'}})
beforeEach(()=>resetCsrf())
afterEach(()=>vi.unstubAllGlobals())

it('lists prediction notices and marks one read with CSRF',async()=>{
 const fetcher=vi.fn()
  .mockResolvedValueOnce(response({items:[],page:1,size:5,total:0,unreadCount:0}))
  .mockResolvedValueOnce(response({token:'csrf-notice'}))
  .mockResolvedValueOnce(response({id:'n1',kind:'PREDICTION_COMPLETED',predictionId:'pred-1',instrumentId:'SH600030',title:'五日预测已完成',body:'body',createdAt:'2026-12-16T01:00:00Z',readAt:'2026-12-16T02:00:00Z'}))
 vi.stubGlobal('fetch',fetcher)
 await listNotices(2,5,true)
 await markNoticeRead('n1')
 expect(fetcher.mock.calls.map(call=>call[0])).toEqual([
  '/api/v1/messages/notices?page=2&size=5&unreadOnly=true',
  '/api/v1/auth/csrf',
  '/api/v1/messages/notices/n1/read',
 ])
 expect(fetcher.mock.calls[2]![1].method).toBe('PATCH')
 expect(new Headers(fetcher.mock.calls[2]![1].headers).get('X-XSRF-TOKEN')).toBe('csrf-notice')
})
