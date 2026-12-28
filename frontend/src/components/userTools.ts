import type {DailyPoint} from '../api/market'
export interface TradePrediction{
 predictionId:string
 originDate?:string|null
 modelVersionId?:string|null
 reason?:string
 recordedAt?:string|null
 predictionCreatedAt?:string|null
 linkKind?:'BASIS'|'UNCERTAIN'|'POST_HOC'|null
}
export type Trade={id:string;date:string;qty:number;price:number;fee:number;note?:string;seq?:number;voided?:boolean;prediction?:TradePrediction|null;tradeSource?:'ORDER'|'MANUAL'|null;orderId?:string|null;orderCreatedAt?:string|null;filledAt?:string|null}
export function book(rows:Trade[]){
 const result:Record<string,{qty:number;cost:number;profit:number}>={}
 let date=''
 for(const r of rows){
  if(!/^(SH|SZ)[0-9]{6}$/.test(r.id)||!/^\d{4}-\d{2}-\d{2}$/.test(r.date)||r.date<date
   ||![r.qty,r.price,r.fee].every(Number.isSafeInteger)||!r.qty||r.price<=0||r.fee<0)throw Error('请按日期顺序填写沪深代码、整数股数、成交价和费用。')
  date=r.date
  const p=result[r.id]??={qty:0,cost:0,profit:0}
  if(p.qty+r.qty<0)throw Error('卖出数量超过模拟持仓。')
  const amount=r.qty*r.price
  if(![amount,amount+r.fee,p.qty+r.qty].every(Number.isSafeInteger))throw Error('数量或金额过大')
  if(r.qty>0)p.cost+=amount+r.fee
  else{
   const removed=Number((BigInt(p.cost)*BigInt(-r.qty)+BigInt(Math.floor(p.qty/2)))/BigInt(p.qty))
   p.profit+=-amount-r.fee-removed
   p.cost-=removed
  }
  if(![p.cost,p.profit].every(Number.isSafeInteger))throw Error('累计金额过大')
  p.qty+=r.qty
 }
 return result
}
export type TechBar=Pick<DailyPoint,'ma5'|'ma20'|'volumeShares'|'tradeStatus'|'close'|'high'|'low'>
export const SIGNAL_WINDOW=21
export const signalText:Record<string,string>={
 UP:'MA5 上穿 MA20',
 DOWN:'MA5 下穿 MA20',
 VOLUME:'成交量达到前五日均量的两倍',
 RISE3:'连续 3 个交易日收盘上涨',
 FALL3:'连续 3 个交易日收盘下跌',
 BRKUP:'收盘突破前 20 日最高价',
 BRKDOWN:'收盘跌破前 20 日最低价',
}
export type SignalCode=keyof typeof signalText
export function describeSignal(code?:string|null){
 if(!code||code==='NONE')return '未命中技术条件'
 const parts=code.split('_').filter(Boolean).map(token=>signalText[token]||'其他技术条件')
 return parts.length?parts.join('、'):'未命中技术条件'
}
const positive=(value:unknown):number|null=>{
 const text=typeof value==='number'?String(value):typeof value==='string'?value:null
 return text!==null&&/^[0-9]+(\.[0-9]+)?$/.test(text)&&Number(text)>0?Number(text):null
}
export function signalCodes(bars:readonly TechBar[]):SignalCode[]|null{
 if(bars.length<SIGNAL_WINDOW)return null
 const window=bars.slice(-SIGNAL_WINDOW)
 const rows:{close:number;high:number;low:number;volume:number}[]=[]
 for(const bar of window){
  if(!bar||bar.tradeStatus!==1)return null
  const close=positive(bar.close),high=positive(bar.high),low=positive(bar.low)
  const volume=typeof bar.volumeShares==='string'&&/^[0-9]+$/.test(bar.volumeShares)&&Number(bar.volumeShares)>0?Number(bar.volumeShares):null
  if(close===null||high===null||low===null||volume===null)return null
  rows.push({close,high,low,volume})
 }
 const ma5=(i:number)=>positive(window[i].ma5),ma20=(i:number)=>positive(window[i].ma20)
 const prevFast=ma5(19),prevSlow=ma20(19),lastFast=ma5(20),lastSlow=ma20(20)
 if(prevFast===null||prevSlow===null||lastFast===null||lastSlow===null)return null
 const out:SignalCode[]=[]
 if(prevFast<=prevSlow&&lastFast>lastSlow)out.push('UP')
 else if(prevFast>=prevSlow&&lastFast<lastSlow)out.push('DOWN')
 if(rows[20].volume*5>=rows.slice(15,20).reduce((sum,row)=>sum+row.volume,0)*2)out.push('VOLUME')
 if(rows.slice(18,21).every((row,i)=>row.close>rows[17+i].close))out.push('RISE3')
 else if(rows.slice(18,21).every((row,i)=>row.close<rows[17+i].close))out.push('FALL3')
 if(rows[20].close>Math.max(...rows.slice(0,20).map(row=>row.high)))out.push('BRKUP')
 else if(rows[20].close<Math.min(...rows.slice(0,20).map(row=>row.low)))out.push('BRKDOWN')
 return out
}
export function signals(bars:readonly TechBar[]){
 if(bars.length<SIGNAL_WINDOW||bars.slice(-SIGNAL_WINDOW).some(bar=>bar.tradeStatus!==1))return ['日线不足 21 个正常交易日，暂不判断']
 const codes=signalCodes(bars)
 if(codes===null)return ['日线或指标不足，暂不判断']
 return codes.length?codes.map(code=>signalText[code]):['未命中技术条件']
}
