import {it,expect,vi} from 'vitest'
import {mount} from '@vue/test-utils'
import QuickDaily from './QuickDaily.vue'
vi.mock('../../api/market',()=>({daily:async(instrumentId:string)=>({
 instrumentId,priceBasis:'RAW',state:'AVAILABLE',provider:'fixture',
 bars:[10,50,instrumentId==='HK00700'?11:9].map((close,i)=>({close:String(close),tradeStatus:i===1&&instrumentId==='HK00700'?0:1,date:'2026-12-0'+(i+1)}))
})}))
it('港股与沪股只按共同交易日比较收盘价',async()=>{
 vi.useFakeTimers()
 try{
  vi.setSystemTime(new Date('2026-12-10T10:00:00Z'))
  const w=mount(QuickDaily,{props:{ids:['HK00700','SH600030'],period:'3M',choices:[]},global:{stubs:{ComparisonChart:true}}})
  await w.vm.run()
  expect(w.text()).toContain('2 个共同交易日')
  expect(w.text()).toContain('10.00%')
  expect(w.text()).toContain('-10.00%')
  w.unmount()
 }finally{vi.useRealTimers()}
})
