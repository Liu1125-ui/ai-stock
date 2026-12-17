import {expect,it} from 'vitest'
import {dailyReview} from './dailyReview'
import type {DailyPoint} from '../../api/market'
const bars=Array.from({length:61},(_,i)=>({date:String(i),tradeStatus:1,high:'12',low:'8',close:'11',volumeShares:i===60?'200':'100'} as DailyPoint))
it('uses preceding volume and completed windows only',()=>{
 const r=dailyReview([...bars,{...bars[0]!,tradeStatus:0}])!
 expect(r.last.date).toBe('60')
 expect(r.volume).toBe(2)
 expect(r.ranges[1]?.position).toBe(75)
 expect(r.long).toBe(0)
 expect(dailyReview(bars.slice(-20))!.ranges[1]).toBeNull()
})
it('never turns missing volume or flat prices into a signal',()=>{
 expect(dailyReview([])).toBeNull()
 const r=dailyReview(bars.map(b=>({...b,volumeShares:null,high:'11',low:'11'})))!
 expect(r.volume).toBeNull()
 expect(r.ranges[0]?.position).toBeNull()
 expect(dailyReview(bars.map(b=>({...b,volumeShares:'0'})))!.volume).toBeNull()
})
