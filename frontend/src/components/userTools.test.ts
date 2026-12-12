import {test,expect} from 'vitest'
import {book,signals} from './userTools'
test('费用与分批卖出成本守恒',()=>{
 const start={date:'2026-01-01',id:'SH600030',qty:100,price:1000,fee:500}
 const first=book([start,{...start,qty:-30,price:1100}])
 expect(first[start.id]).toEqual({qty:70,cost:70350,profit:2350})
 expect(()=>book([start,{...start,qty:-101}])).toThrow()
 expect(()=>book([{...start,qty:0}])).toThrow()
})
test('无成交量不能推断放量',()=>{
 const a={ma5:'10',ma20:'10',volumeShares:'100',tradeStatus:1}
 expect(signals([a,a,a,a,a,{...a,ma5:'11',volumeShares:null}])).toEqual(['MA5 上穿 MA20','成交量不足以判断'])
 expect(signals([a,a,a,a,a,{...a,volumeShares:'201'}])).toContain('成交量达到前五日均量的两倍')
})
