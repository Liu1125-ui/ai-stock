import {test,expect,vi} from 'vitest'
import {saveMonitors,scan,monitors} from './monitor'
vi.mock('../api/market',()=>({daily:async(id:string)=>{
 const bars=Array.from({length:21},(_,i)=>({date:`2026-01-${String(i+1).padStart(2,'0')}`,close:String(10+i*0.1),high:String(10.5+i*0.1),low:'9',volumeShares:'100',ma5:i===20?'11':'10',ma20:'10',tradeStatus:1}))
 return {instrumentId:id,state:'AVAILABLE',versionId:'v',missingTradingDates:[],bars}
}}))
test('同一交易日只提示一次，账号隔离，退出后不再写回',async()=>{
 const fn=vi.fn()
 window.addEventListener('stock:signal',fn)
 saveMonitors('a',[{id:'SH600030',date:'',result:'',seen:''}])
 await scan('a',()=>false)
 expect(monitors('a')[0]?.date).toBe('')
 await scan('a',()=>true)
 await scan('a',()=>true)
 expect(fn).toHaveBeenCalledTimes(1)
 expect(monitors('a')[0]?.result).toContain('MA5 上穿 MA20')
 expect(monitors('b')).toEqual([])
 window.removeEventListener('stock:signal',fn)
})
