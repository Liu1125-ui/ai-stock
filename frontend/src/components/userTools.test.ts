import {test,expect} from 'vitest'
import {book,signals,signalCodes,describeSignal,signalText,SIGNAL_WINDOW} from './userTools'
test('费用与分批卖出成本守恒',()=>{
 const start={date:'2026-01-01',id:'SH600030',qty:100,price:1000,fee:500}
 const first=book([start,{...start,qty:-30,price:1100}])
 expect(first[start.id]).toEqual({qty:70,cost:70350,profit:2350})
 expect(()=>book([start,{...start,qty:-101}])).toThrow()
 expect(()=>book([{...start,qty:0}])).toThrow()
})
type Bar={close:string;high:string;low:string;volumeShares:string|null;ma5:string|null;ma20:string|null;tradeStatus:number}
const base=():Bar=>({close:'10',high:'10.5',low:'9.5',volumeShares:'100',ma5:'10',ma20:'10',tradeStatus:1})
const window=(change:(bars:Bar[])=>void,length=SIGNAL_WINDOW)=>{
 const bars=Array.from({length},base)
 change(bars)
 return bars
}
test('无成交量、停牌或窗口不足不推断信号',()=>{
 expect(signals(window(()=>{},20))).toEqual(['日线不足 21 个正常交易日，暂不判断'])
 expect(signals(window(bars=>{bars[3].tradeStatus=0}))).toEqual(['日线不足 21 个正常交易日，暂不判断'])
 expect(signals(window(bars=>{bars[20].volumeShares=null}))).toEqual(['日线或指标不足，暂不判断'])
 expect(signals(window(bars=>{bars[19].ma20=null}))).toEqual(['日线或指标不足，暂不判断'])
 expect(signals(window(()=>{}))).toEqual(['未命中技术条件'])
})
test('均线交叉与成交量两倍边界（窗口不含当日）',()=>{
 const up=window(bars=>{bars[20].ma5='11'})
 expect(signals(up)).toEqual(['MA5 上穿 MA20'])
 const down=window(bars=>{bars[19].ma5='11';bars[20].ma5='9'})
 expect(signals(down)).toEqual(['MA5 下穿 MA20'])
 expect(signalCodes(window(bars=>{bars[20].volumeShares='200'}))).toContain('VOLUME')
 expect(signalCodes(window(bars=>{bars[20].volumeShares='199'}))).not.toContain('VOLUME')
 expect(signalCodes(window(bars=>{bars[15].volumeShares='300';bars[20].volumeShares='200'}))).not.toContain('VOLUME')
})
test('连涨连跌与区间突破不含当日',()=>{
 const up=window(bars=>{[10,10.1,10.2,10.3,10.4].forEach((v,i)=>bars[16+i].close=String(v))})
 expect(signalCodes(up)).toEqual(['RISE3'])
 const down=window(bars=>{[10,9.9,9.8,9.7,9.6].forEach((v,i)=>bars[16+i].close=String(v))})
 expect(signalCodes(down)).toEqual(['FALL3'])
 const unequal=window(bars=>{[10,10.2,10.1,10.3,10.4].forEach((v,i)=>bars[16+i].close=String(v))})
 expect(signalCodes(unequal)).not.toContain('RISE3')
 expect(signalCodes(window(bars=>{[10,10,10,10,10.4].forEach((v,i)=>bars[16+i].close=String(v))}))).not.toContain('RISE3')
 expect(signalCodes(window(bars=>{bars.forEach(bar=>{bar.high='11'});bars[20].close='10.9';bars[20].high='11'}))).not.toContain('BRKUP')
 expect(signalCodes(window(bars=>{bars.forEach(bar=>{bar.high='11'});bars[20].close='11';bars[20].high='11.2'}))).not.toContain('BRKUP')
 const brkup=window(bars=>{bars[20].close='10.6';bars[20].high='10.8'})
 expect(signalCodes(brkup)).toEqual(['BRKUP'])
 const brkdown=window(bars=>{bars[20].close='9.4';bars[20].low='9.2'})
 expect(signalCodes(brkdown)).toEqual(['BRKDOWN'])
 expect(signalCodes(window(bars=>{bars[20].close='9.5';bars[20].low='9.2'}))).not.toContain('BRKDOWN')
})
test('组合信号按固定顺序输出并生成中文描述',()=>{
 const bars=window(bars=>{
  bars.forEach(bar=>{bar.high='12';bar.low='8'})
  ;[10,10.2,10.4,10.6,13].forEach((v,i)=>{bars[16+i].close=String(v);bars[16+i].high=String(v+0.5)})
  bars[20].ma5='11';bars[19].ma5='10';bars[20].volumeShares='200'
 })
 expect(signalCodes(bars)).toEqual(['UP','VOLUME','RISE3','BRKUP'])
 expect(signals(bars)).toEqual(['MA5 上穿 MA20',signalText.VOLUME,signalText.RISE3,signalText.BRKUP])
 expect(describeSignal('UP_VOLUME_RISE3_BRKUP')).toBe('MA5 上穿 MA20、成交量达到前五日均量的两倍、连续 3 个交易日收盘上涨、收盘突破前 20 日最高价')
 expect(describeSignal('NONE')).toBe('未命中技术条件')
 expect(describeSignal(null)).toBe('未命中技术条件')
 expect(describeSignal('FOO')).toBe('其他技术条件')
})
test('较长历史只取最近 21 根，窗口外停牌与极端值不计入',()=>{
 const extended=Array.from({length:59},()=>base())
 extended[0]={...base(),tradeStatus:0,volumeShares:'999999'}
 extended[10]={...base(),close:'99',high:'99.5',volumeShares:'999999'}
 extended[58]={...base(),ma5:'11'}
 expect(signalCodes(extended)).toEqual(['UP'])
 expect(signals(extended)).toEqual(['MA5 上穿 MA20'])
 extended[58]={...base(),ma5:'11',tradeStatus:0}
 expect(signalCodes(extended)).toBeNull()
 expect(signals(extended)).toEqual(['日线不足 21 个正常交易日，暂不判断'])
})
