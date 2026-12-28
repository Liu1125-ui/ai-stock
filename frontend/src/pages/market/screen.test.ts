import {it,expect} from 'vitest'
import {match,featureScore,factorWeights} from './screen'
import type {DailyPoint} from '../../api/market'
const bars=Array.from({length:21},(_,i)=>({high:i===20?'15':'10',close:i===20?'12':'9',tradeStatus:1,
 ma5:i===20?'10':'9',ma20:'9',dif:i===20?'0.2':'0',dea:'0',rsi14:'53',volumeShares:i===20?'200':'100'} as DailyPoint))
it('compares today to earlier highs, volume and indicator values',()=>{
 for(const rule of ['ma','macd','high','volume','rise','rsi'] as const)expect(match(bars,rule)).toBe(true)
 expect(match(bars.slice(1),'high')).toBeNull()
 expect(match(bars.slice(0,-1),'ma')).toBe(false)
})
it('keeps missing inputs distinct from a negative result',()=>{
 expect(match([{...bars[0]!,rsi14:null}],'rsi')).toBeNull()
 expect(match([],'rise')).toBeNull()
 expect(match(bars.map(b=>({...b,volumeShares:'0'})),'volume')).toBeNull()
})
it('uses the same boundaries as the server: prior windows exclude today and zero volume is insufficient',()=>{
 const high=Array.from({length:21},(_,i)=>({...bars[i]!,high:i<20?'15':'100',close:'10'} as DailyPoint))
 expect(match(high,'high')).toBe(false)
 expect(match([...high.slice(0,20),{...high[20]!,close:'15'}],'high')).toBe(false)
 expect(match([...high.slice(0,20),{...high[20]!,close:'15.01'}],'high')).toBe(true)
 const volume=Array.from({length:21},(_,i)=>({...bars[i]!,volumeShares:i===20?'199':'100'} as DailyPoint))
 expect(match(volume,'volume')).toBe(false)
 expect(match([...volume.slice(0,20),{...volume[20]!,volumeShares:'200'}],'volume')).toBe(true)
 const zeroPrior=volume.map((b,i)=>i===15?{...b,volumeShares:'0'}:b)
 expect(match(zeroPrior,'volume')).toBeNull()
 const rsi50={...bars[0]!,rsi14:'50'}
 expect(match([rsi50],'rsi')).toBe(false)
 expect(match([{...bars[0]!,rsi14:'50.01'}],'rsi')).toBe(true)
})
it('scores with feature-score-v1 and matches the server fixed sample',()=>{
 const weights=Object.values(factorWeights).reduce((a,b)=>a+b,0)
 expect(weights).toBe(100)
 expect(featureScore(bars.slice(1))).toBeNull()
 expect(featureScore(bars.map(b=>({...b,rsi14:null})))).toBeNull()
 const full=featureScore(bars)
 expect(full).toEqual({score:100,version:'feature-score-v1',factors:{trend:true,momentum:true,volume:true,rsi:true,breakout:true}})
 expect(featureScore(bars)).toEqual(full)
 // rsi 边界：50 与 75 命中，49.99 与 75.01 不命中。
 expect(featureScore(bars.map(b=>({...b,rsi14:'50'})))?.factors.rsi).toBe(true)
 expect(featureScore(bars.map(b=>({...b,rsi14:'75'})))?.factors.rsi).toBe(true)
 expect(featureScore(bars.map(b=>({...b,rsi14:'49.99'})))?.factors.rsi).toBe(false)
 expect(featureScore(bars.map(b=>({...b,rsi14:'75.01'})))?.factors.rsi).toBe(false)
 // 收盘等于前 20 日最高收盘、量等于阈值时：>= 命中 volume，> 不命中 breakout。
 const equal=Array.from({length:21},(_,i)=>({...bars[i]!,close:'9',ma20:'9',volumeShares:i===20?'200':'100'} as DailyPoint))
 const partial=featureScore(equal)!
 expect(partial.factors).toMatchObject({trend:false,momentum:false,volume:true,rsi:true,breakout:false})
 expect(partial.score).toBe(35)
})
