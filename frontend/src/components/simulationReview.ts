import {book,type Trade} from './userTools'
import type {DailyResponse,Summary} from '../api/market'
export function cashAfter(initial:number,rows:Trade[]){
 let balance=initial,overdrawn=false
 if(!Number.isSafeInteger(initial)||initial<=0)throw Error('初始资金须为正数，金额最多两位小数。')
 for(const row of rows){
  balance-=row.price*row.qty+row.fee
  if(!Number.isSafeInteger(balance))throw Error('模拟金额过大。')
  if(balance<0)overdrawn=true
 }
 return {balance,overdrawn}
}
export function nextOpen(data:DailyResponse,signal:string){
 if(data.state!=='AVAILABLE'||data.priceBasis!=='RAW'||!data.bars.some(b=>b.date===signal&&b.tradeStatus===1))return null
 const bar=data.bars.find(b=>b.date>signal&&b.tradeStatus===1)
 if(!bar||data.missingTradingDates.some(d=>d>signal&&d<=bar.date))return null
 const openCents=quotePriceToCents(bar.open),lowCents=quotePriceToCents(bar.low),highCents=quotePriceToCents(bar.high)
 if(openCents==null||lowCents==null||highCents==null||!(highCents>lowCents&&openCents>0&&openCents>=lowCents&&openCents<=highCents))return null
 return {date:bar.date,open:(openCents/100).toFixed(2)}
}
/** 用户输入的元金额（最多两位小数）转分；不使用浮点数相乘。 */
export function parseYuanToCents(value:string){
 const text=value.trim()
 if(!/^\d{1,12}(\.\d{1,2})?$/.test(text))return null
 const [whole,frac='']=text.split('.')
 const cents=Number(whole)*100+Number((frac+'00').slice(0,2))
 return Number.isSafeInteger(cents)?cents:null
}
/** 行情收盘价字符串（最多六位小数）按四舍五入转分；不合法返回 null。 */
export function quotePriceToCents(value:string){
 const text=value.trim()
 if(!/^\d{1,12}(\.\d{1,6})?$/.test(text))return null
 const [whole,frac='']=text.split('.')
 const micros=BigInt(whole)*1000000n+BigInt((frac+'000000').slice(0,6))
 const fen=(micros+5000n)/10000n
 if(fen>9007199254740991n)return null
 return Number(fen)
}
export interface HoldingOverview{
 id:string
 qty:number
 cost:number
 realized:number
 closeFen:number|null
 quoteDate:string|null
 quoteFreshness:Summary['freshness']|null
 marketValueFen:number|null
 floatingFen:number|null
 allocationPercent:number|null
}
export interface ClosedOverview{id:string;realized:number}
export interface SimulationOverview{
 initialCashFen:number|null
 frozenCashFen:number
 cashFen:number|null
 marketValueFen:number|null
 totalAssetsFen:number|null
 realizedFen:number
 floatingFen:number|null
 totalPnlFen:number|null
 totalReturnPercent:number|null
 totalFeesFen:number
 totalBuyFen:number
 totalSellFen:number
 netInvestedFen:number
 holdings:HoldingOverview[]
 closed:ClosedOverview[]
 valuationComplete:boolean
 hasHoldings:boolean
}
function safe(value:number){if(!Number.isSafeInteger(value))throw Error('模拟金额过大。');return value}
function safeProduct(a:number,b:number){const value=BigInt(a)*BigInt(b);if(value>9007199254740991n||value<-9007199254740991n)throw Error('模拟金额过大。');return Number(value)}
/** 模拟账户基础总览：成本/已实现沿用 book，浮动盈亏只在有可用收盘价时计算。 */
export function simulationOverview(rows:Trade[],initialCashFen:number|null,quotes:Record<string,Summary>,frozenCashFen=0):SimulationOverview{
 const active=rows.filter(r=>!r.voided)
 const positions=book(active)
 let totalFeesFen=0,totalBuyFen=0,totalSellFen=0
 for(const row of active){
  totalFeesFen=safe(totalFeesFen+row.fee)
  if(row.qty>0)totalBuyFen=safe(totalBuyFen+safeProduct(row.qty,row.price)+row.fee)
  else totalSellFen=safe(totalSellFen+safeProduct(-row.qty,row.price)-row.fee)
 }
 let realizedFen=0
 for(const p of Object.values(positions))realizedFen=safe(realizedFen+p.profit)
 const base=Object.entries(positions).filter(([,p])=>p.qty>0).map(([id,p])=>{
  const quote=quotes[id]
  const closeFen=quote?.state==='AVAILABLE'&&quote.close?quotePriceToCents(quote.close):null
  const marketValueFen=closeFen==null?null:safeProduct(closeFen,p.qty)
  return {id,qty:p.qty,cost:p.cost,realized:p.profit,closeFen,quoteDate:quote?.lastTradeDate??null,quoteFreshness:quote?.freshness??null,marketValueFen,floatingFen:marketValueFen==null?null:safe(marketValueFen-p.cost),allocationPercent:null as number|null}
 })
 const valuationComplete=base.every(h=>h.marketValueFen!=null)
 const marketValueFen=valuationComplete?safe(base.reduce((n,h)=>n+(h.marketValueFen??0),0)):null
 const floatingFen=valuationComplete?safe(base.reduce((n,h)=>n+(h.floatingFen??0),0)):null
 const holdings: HoldingOverview[]=base.map(h=>({
  ...h,
  allocationPercent:marketValueFen!=null&&marketValueFen>0&&h.marketValueFen!=null?(h.marketValueFen/marketValueFen)*100:null,
 }))
 const closed=Object.entries(positions).filter(([,p])=>p.qty===0).map(([id,p])=>({id,realized:p.profit}))
 const frozen=frozenCashFen??0
 if(!Number.isSafeInteger(frozen)||frozen<0)throw Error('冻结金额不合法。')
 const cashAfterTrades=initialCashFen==null?null:cashAfter(initialCashFen,active).balance
 const cashFen=cashAfterTrades==null?null:safe(cashAfterTrades-frozen)
 const totalAssetsFen=cashFen!=null&&marketValueFen!=null?safe(cashFen+frozen+marketValueFen):null
 const totalPnlFen=floatingFen==null?null:safe(realizedFen+floatingFen)
 const totalReturnPercent=initialCashFen!=null&&initialCashFen>0&&totalAssetsFen!=null?((totalAssetsFen-initialCashFen)/initialCashFen)*100:null
 return {initialCashFen,frozenCashFen:frozen,cashFen,marketValueFen,totalAssetsFen,realizedFen,floatingFen,totalPnlFen,totalReturnPercent,totalFeesFen,totalBuyFen,totalSellFen,netInvestedFen:safe(totalBuyFen-totalSellFen),holdings,closed,valuationComplete,hasHoldings:holdings.length>0}
}
function csvCell(value:string|number){const text=String(value);return /[",\r\n]/.test(text)?'"'+text.replace(/"/g,'""')+'"':text}
/** 只导出有效流水，备注正确转义；导出结果可重新导入空账本。 */
export function simulationCsv(rows:Trade[]){
 return ['日期,股票,股数(负数为卖出),成交价(元),费用(元),备注',...rows.filter(r=>!r.voided).map(r=>[r.date,r.id,r.qty,(r.price/100).toFixed(2),(r.fee/100).toFixed(2),r.note??''].map(csvCell).join(','))].join('\r\n')
}
/** 新增流水的前端预检：整手、T+1 与可卖数量；服务端仍为最终校验。 */
export function tradeRuleError(history:Trade[],candidate:Trade,frozenSell=0):string|null{
 if(candidate.qty>0){
  const star=/^SH688\d{3}$/i.test(candidate.id.trim())
  if(star?candidate.qty<200:candidate.qty%100!==0){
   return star?'科创板买入须 200 股起步，超出部分按 1 股递增。':'买入数量须为 100 股整数倍。'
  }
 }
 if(candidate.qty<0){
  let held=0,boughtToday=0
  for(const row of history){
   if(row.voided||row.id!==candidate.id||row.date>candidate.date)continue
   held+=row.qty
   if(row.date===candidate.date&&row.qty>0)boughtToday+=row.qty
  }
  const t1Sellable=Math.max(0,held-boughtToday)
  const sellQty=-candidate.qty
  if(sellQty>t1Sellable)return `T+1 或可卖数量不足：${candidate.id} 在 ${candidate.date} 可卖 ${t1Sellable} 股（当日买入的股份不能当日卖出），本次卖出 ${sellQty} 股。`
  const frozen=Math.max(0,frozenSell)
  const sellable=Math.max(0,t1Sellable-frozen)
  if(sellQty>sellable)return `卖出超过未冻结可卖数量：${candidate.id} 已冻结 ${frozen} 股（未完成卖出委托），本次可卖 ${sellable} 股，本次卖出 ${sellQty} 股。`
 }
 return null
}
