import {test,expect,vi} from 'vitest'
import {saveMonitors,scan,monitors} from './monitor'
vi.mock('../api/market',()=>({daily:async(id:string)=>({instrumentId:id,state:'AVAILABLE',missingTradingDates:[],bars:[{date:'2026-01-01',ma5:'1',ma20:'2',tradeStatus:1},{date:'2026-01-02',ma5:'3',ma20:'2',tradeStatus:1}]})}))
test('同一交易日只提示一次，账号隔离，退出后不再写回',async()=>{
 const fn=vi.fn()
 window.addEventListener('stock:signal',fn)
 saveMonitors('a',[{id:'SH600030',date:'',result:'',seen:''}])
 await scan('a',()=>false)
 expect(monitors('a')[0]?.date).toBe('')
 await scan('a',()=>true)
 await scan('a',()=>true)
 expect(fn).toHaveBeenCalledTimes(1)
 expect(monitors('b')).toEqual([])
 window.removeEventListener('stock:signal',fn)
})
