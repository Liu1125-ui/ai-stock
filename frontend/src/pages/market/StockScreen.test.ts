import {it,expect,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {daily} from '../../api/market'
import StockScreen from './StockScreen.vue'
vi.mock('../../api/market',()=>({daily:vi.fn()}))
it('only reads after a click and discards results when search changes',async()=>{
 const item={instrumentId:'SH600030',category:'STOCK',summary:{versionId:'v',state:'AVAILABLE'}}
 let resolve!:(x:any)=>void
 vi.mocked(daily).mockReturnValueOnce(new Promise(r=>resolve=r))
 const view=mount(StockScreen,{props:{items:[item] as any}})
 expect(daily).not.toHaveBeenCalled()
 await view.get('button').trigger('click')
 expect(daily).toHaveBeenCalledTimes(1)
 await view.setProps({items:[]})
 resolve({instrumentId:item.instrumentId,versionId:'v',bars:[]})
 await flushPromises()
 expect(view.emitted('filter')?.flat().filter(Boolean)).toEqual([])
})
it('shows reference trade date, participation, missing count and reasons using the latest page date',async()=>{
 const bars=(date:string,lastStatus=1,ma5='11')=>[
  {date:'2026-12-15',open:'10',high:'10.5',low:'9.5',close:'10',volumeShares:'100',amountYuan:'1000',tradeStatus:1,ma5:'9',ma10:'9',ma20:'10',dif:'0',dea:'0',macd:'0',rsi14:'55'},
  {date,open:'10',high:'10.5',low:'9.5',close:'10',volumeShares:'100',amountYuan:'1000',tradeStatus:lastStatus,ma5,ma10:'9',ma20:'10',dif:'0',dea:'0',macd:'0',rsi14:'55'}
 ]
 const items=[
  {instrumentId:'SH600030',category:'STOCK',summary:{versionId:'v1',state:'AVAILABLE'}},
  {instrumentId:'SZ000002',category:'STOCK',summary:{versionId:'v2',state:'AVAILABLE'}},
  {instrumentId:'SH600004',category:'STOCK',summary:{versionId:'v3',state:'AVAILABLE'}},
  {instrumentId:'SH600005',category:'STOCK',summary:{versionId:null,state:'NO_DATA'}}
 ]
 const response=(id:string,version:string,date:string,status:number)=>({instrumentId:id,versionId:version,state:'AVAILABLE',priceBasis:'RAW',missingTradingDates:[],bars:bars(date,status)})
 vi.mocked(daily).mockImplementation(async(id:string)=>{
  if(id==='SH600030')return response(id,'v1','2026-12-16',1) as any
  if(id==='SZ000002')return response(id,'v2','2026-12-15',1) as any
  return response(id,'v3','2026-12-16',0) as any
 })
 const view=mount(StockScreen,{props:{items:items as any}})
 await view.findAll('button')[0]!.trigger('click')
 await flushPromises()
 expect(view.emitted('filter')?.at(-1)).toEqual([['SH600030']])
 const text=view.text()
 expect(text).toContain('参考交易日 2026-12-16')
 expect(text).toContain('匹配 1 只')
 expect(text).toContain('参与 1 只')
 expect(text).toContain('缺失 3 只')
 expect(text).toContain('无行情 1')
 expect(text).toContain('停牌 1')
 expect(text).toContain('日期落后 1')
})
