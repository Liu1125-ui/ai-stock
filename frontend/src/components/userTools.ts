import type {DailyPoint} from '../api/market'
export type Trade={id:string;date:string;qty:number;price:number;fee:number}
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
export function signals(bars:Pick<DailyPoint,'ma5'|'ma20'|'volumeShares'|'tradeStatus'>[]){
 const a=bars.at(-2),b=bars.at(-1)
 if(!a||!b||[a,b].some(x=>x.tradeStatus!==1))return ['缺少连续交易日']
 const out:string[]=[]
 if([a.ma5,a.ma20,b.ma5,b.ma20].some(v=>!v||!Number.isFinite(Number(v))))out.push('均线不足以判断')
 else if(Number(a.ma5)<=Number(a.ma20)&&Number(b.ma5)>Number(b.ma20))out.push('MA5 上穿 MA20')
 else if(Number(a.ma5)>=Number(a.ma20)&&Number(b.ma5)<Number(b.ma20))out.push('MA5 下穿 MA20')
 else out.push('均线未交叉')
 const recent=bars.slice(-6)
 if(recent.length<6||recent.some(x=>x.tradeStatus!==1||!x.volumeShares||!(Number(x.volumeShares)>0)))out.push('成交量不足以判断')
 else out.push(Number(b.volumeShares)*5>=2*recent.slice(0,5).reduce((n,x)=>n+Number(x.volumeShares),0)?'成交量达到前五日均量的两倍':'未达到两倍均量')
 return out
}
