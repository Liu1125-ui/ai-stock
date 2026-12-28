import {book,type Trade} from './userTools'
import {quotePriceToCents} from './simulationReview'
import type {SimulationMarketHistory} from '../api/simulation'

export interface SellStats{
 sellEvents:number
 wins:number
 losses:number
 flat:number
 winRatePercent:number|null
 profitLossRatio:number|null
 averageHoldingDays:number|null
 maxWinFen:number|null
 maxLossFen:number|null
}

export interface ClosedCycleRecord{
 id:string
 buyDate:string
 sellDate:string
 holdingDays:number
 totalQty:number
 buyCostFen:number
 sellAmountFen:number
 totalFeeFen:number
 realizedPnlFen:number
 returnPercent:number|null
}

export interface EquityPoint{date:string;cashFen:number;marketValueFen:number;equityFen:number;gapBefore?:boolean}

export interface EquityAnalytics{
 points:EquityPoint[]
 startDate:string
 endDate:string
 maxDrawdownPercent:number
 periodReturnPercent:number
 totalReturnPercent:number
 skippedDates:number
}

export interface BenchmarkComparison{
 source:'CSI_300'|'SAME_STOCK_BUY_AND_HOLD'|'UNAVAILABLE'
 startDate:string
 endDate:string
 simulationReturnPercent:number|null
 benchmarkReturnPercent:number|null
 excessPercent:number|null
 reason:string
}

export interface SimulationAnalytics{
 tradeStats:SellStats
 equity:EquityAnalytics|null
 benchmark:BenchmarkComparison
}

/** 卖出事件统计：已实现盈亏复用 book；平均持仓天数按先进先出批次、自然日加权。 */
export function sellStats(rows:Trade[]):SellStats{
 const active=rows.filter(r=>!r.voided)
 const realized:number[]=[]
 for(let i=0;i<active.length;i++){
  const row=active[i]!
  if(row.qty>=0)continue
  const before=book(active.slice(0,i))[row.id]?.profit??0
  const after=book(active.slice(0,i+1))[row.id]?.profit??0
  realized.push(after-before)
 }
 const lots:Record<string,{qty:number;date:string}[]>={}
 let soldShares=0,weightedDays=0
 for(const row of active){
  if(row.qty>0){(lots[row.id]??=[]).push({qty:row.qty,date:row.date});continue}
  let remaining=-row.qty
  const queue=lots[row.id]??[]
  const sellAt=Date.parse(row.date+'T00:00:00Z')
  while(remaining>0&&queue.length){
   const lot=queue[0]!
   const take=Math.min(remaining,lot.qty)
   const days=Math.round((sellAt-Date.parse(lot.date+'T00:00:00Z'))/86400000)
   weightedDays+=take*days;soldShares+=take;remaining-=take;lot.qty-=take
   if(lot.qty===0)queue.shift()
  }
 }
 const wins=realized.filter(v=>v>0),losses=realized.filter(v=>v<0),flat=realized.filter(v=>v===0)
 const winRatePercent=realized.length?wins.length/realized.length*100:null
 const avgWin=wins.length?wins.reduce((a,b)=>a+b,0)/wins.length:null
 const avgLoss=losses.length?Math.abs(losses.reduce((a,b)=>a+b,0)/losses.length):null
 const profitLossRatio=avgWin!=null&&avgLoss!=null&&avgLoss>0?avgWin/avgLoss:null
 const averageHoldingDays=soldShares>0?weightedDays/soldShares:null
 const maxWinFen=wins.length?Math.max(...wins):null
 const maxLossFen=losses.length?Math.min(...losses):null
 return {sellEvents:realized.length,wins:wins.length,losses:losses.length,flat:flat.length,winRatePercent,profitLossRatio,averageHoldingDays,maxWinFen,maxLossFen}
}

/** 计算每笔有效卖出流水的已实现盈亏（分），键为 seq。 */
export function sellPnlBySeq(rows:Trade[]):Map<number,number>{
 const active=rows.filter(r=>!r.voided)
 const result=new Map<number,number>()
 for(let i=0;i<active.length;i++){
  const row=active[i]!
  if(row.qty>=0||row.seq==null)continue
  const before=book(active.slice(0,i))[row.id]?.profit??0
  const after=book(active.slice(0,i+1))[row.id]?.profit??0
  result.set(row.seq,after-before)
 }
 return result
}

/** 清仓周期明细：按每只股票从建仓到股数归零统计买入时间、卖出时间、持仓天数、总成本、卖出额、费用与盈亏。 */
export function closedPositionRecords(rows:Trade[]):ClosedCycleRecord[]{
 const active=rows.filter(r=>!r.voided)
 const open:Record<string,{qty:number;buyDate:string;totalQty:number;buyCostFen:number;sellAmountFen:number;sellFeeFen:number;buyFeeFen:number}>={}
 const closed:ClosedCycleRecord[]=[]
 for(const row of active){
  if(row.qty>0){
   const cycle=open[row.id]??={qty:0,buyDate:row.date,totalQty:0,buyCostFen:0,sellAmountFen:0,sellFeeFen:0,buyFeeFen:0}
   cycle.qty+=row.qty
   cycle.totalQty+=row.qty
   cycle.buyCostFen+=row.qty*row.price+row.fee
   cycle.buyFeeFen+=row.fee
  }else if(row.qty<0){
   const cycle=open[row.id]
   if(!cycle)continue
   const sellQty=-row.qty
   cycle.qty-=sellQty
   cycle.sellAmountFen+=sellQty*row.price
   cycle.sellFeeFen+=row.fee
   if(cycle.qty<=0){
    const totalFeeFen=cycle.buyFeeFen+cycle.sellFeeFen
    const realizedPnlFen=cycle.sellAmountFen-cycle.sellFeeFen-cycle.buyCostFen
    const returnPercent=cycle.buyCostFen>0?(realizedPnlFen/cycle.buyCostFen)*100:null
    const holdingDays=Math.max(0,Math.round((Date.parse(row.date+'T00:00:00Z')-Date.parse(cycle.buyDate+'T00:00:00Z'))/86400000))
    delete open[row.id]
    closed.push({
     id:row.id,
     buyDate:cycle.buyDate,
     sellDate:row.date,
     holdingDays,
     totalQty:cycle.totalQty,
     buyCostFen:cycle.buyCostFen,
     sellAmountFen:cycle.sellAmountFen,
     totalFeeFen,
     realizedPnlFen,
     returnPercent,
    })
   }
  }
 }
 return closed.reverse()
}

function holdingsAt(active:Trade[],date:string){
 const qty:Record<string,number>={}
 for(const row of active)if(row.date<=date)qty[row.id]=(qty[row.id]??0)+row.qty
 return Object.keys(qty).filter(id=>qty[id]!>0)
}

/** 权益曲线：只在实际有可用 RAW 收盘价的日期估值；缺失日期跳过、不补前值。 */
export function equityAnalytics(rows:Trade[],initialCashFen:number|null,history:SimulationMarketHistory|null):EquityAnalytics|null{
 if(initialCashFen==null||!Number.isSafeInteger(initialCashFen)||initialCashFen<=0||!history||!history.from)return null
 const active=rows.filter(r=>!r.voided).slice().sort((a,b)=>a.date.localeCompare(b.date)||((a.seq??0)-(b.seq??0)))
 if(!active.length)return null
 const from=history.from,to=history.to??history.from
 const dates=new Set<string>()
 const closeById:Record<string,Map<string,number>>={}
 for(const [id,series] of Object.entries(history.stocks)){
  const map=new Map<string,number>()
  for(const point of series.points){
   if(point.date<from||point.date>to)continue
   dates.add(point.date)
   if(point.tradeStatus===1){const close=quotePriceToCents(point.close);if(close!=null)map.set(point.date,close)}
  }
  closeById[id]=map
 }
 for(const row of active)if(row.date>=from&&row.date<=to)dates.add(row.date)
 for(const point of history.benchmark.points)if(point.date>=from&&point.date<=to)dates.add(point.date)
 const sorted=[...dates].sort()
 if(!sorted.length)return null
 const points:EquityPoint[]=[]
 let skippedDates=0,tradeIndex=0,cash=initialCashFen,hadSkipSincePoint=false
 const qty:Record<string,number>={}
 for(const day of sorted){
  while(tradeIndex<active.length&&active[tradeIndex]!.date<=day){
   const t=active[tradeIndex]!
   cash-=t.qty*t.price+t.fee
   qty[t.id]=(qty[t.id]??0)+t.qty
   tradeIndex++
  }
  const held=Object.entries(qty).filter(([,shares])=>shares>0)
  if(!held.length){points.push({date:day,cashFen:cash,marketValueFen:0,equityFen:cash,...(hadSkipSincePoint?{gapBefore:true}:{})});hadSkipSincePoint=false;continue}
  let marketValue=0,complete=true
  for(const [id,shares] of held){
   const close=closeById[id]?.get(day)
   if(close==null){complete=false;break}
   const value=Number(BigInt(close)*BigInt(shares))
   if(!Number.isSafeInteger(value)){complete=false;break}
   marketValue+=value
  }
  const equity=cash+marketValue
  if(!complete||!Number.isSafeInteger(marketValue)||!Number.isSafeInteger(equity)){skippedDates++;hadSkipSincePoint=true;continue}
  points.push({date:day,cashFen:cash,marketValueFen:marketValue,equityFen:equity,...(hadSkipSincePoint?{gapBefore:true}:{})})
  hadSkipSincePoint=false
 }
 if(!points.length)return null
 let peak=points[0]!.equityFen,maxDrawdown=0
 for(const point of points){
  if(point.equityFen>peak)peak=point.equityFen
  else if(peak>0)maxDrawdown=Math.max(maxDrawdown,(peak-point.equityFen)/peak*100)
 }
 const first=points[0]!,last=points[points.length-1]!
 const periodReturnPercent=first.equityFen>0?(last.equityFen/first.equityFen-1)*100:0
 const totalReturnPercent=(last.equityFen-initialCashFen)/initialCashFen*100
 return {points,startDate:first.date,endDate:last.date,maxDrawdownPercent:maxDrawdown,periodReturnPercent,totalReturnPercent,skippedDates}
}

/** 基准：沪深300完整覆盖起止日优先；否则用起始持仓的同股票等权买入持有；都不行则不可用。 */
export function benchmarkComparison(rows:Trade[],equity:EquityAnalytics,history:SimulationMarketHistory|null):BenchmarkComparison{
 const base={startDate:equity.startDate,endDate:equity.endDate,simulationReturnPercent:equity.periodReturnPercent}
 const unavailable=(reason:string):BenchmarkComparison=>({...base,source:'UNAVAILABLE',benchmarkReturnPercent:null,excessPercent:null,reason})
 if(!history)return unavailable('行情历史未加载')
 if(equity.points.length<2)return unavailable('权益曲线不足两个估值日')
 const start=equity.startDate,end=equity.endDate
 if(history.benchmark.state==='AVAILABLE'){
  const s=history.benchmark.points.find(p=>p.date===start),e=history.benchmark.points.find(p=>p.date===end)
  if(s&&e){
   const startValue=Number(s.close),endValue=Number(e.close)
   if(Number.isFinite(startValue)&&Number.isFinite(endValue)&&startValue>0){
    const bench=(endValue/startValue-1)*100
    return {...base,source:'CSI_300',benchmarkReturnPercent:bench,excessPercent:equity.periodReturnPercent-bench,reason:''}
   }
  }
 }
 const active=rows.filter(r=>!r.voided)
 const ids=holdingsAt(active,start)
 if(ids.length){
  let total=0,complete=true
  for(const id of ids){
   const series=history.stocks[id]
   if(!series||series.state!=='AVAILABLE'){complete=false;break}
   const s=series.points.find(p=>p.date===start&&p.tradeStatus===1)
   const e=series.points.find(p=>p.date===end&&p.tradeStatus===1)
   if(!s||!e){complete=false;break}
   const cs=quotePriceToCents(s.close),ce=quotePriceToCents(e.close)
   if(cs==null||ce==null||cs<=0){complete=false;break}
   total+=(ce/cs-1)*100
  }
  if(complete){
   const bench=total/ids.length
   return {...base,source:'SAME_STOCK_BUY_AND_HOLD',benchmarkReturnPercent:bench,excessPercent:equity.periodReturnPercent-bench,reason:'沪深300覆盖不足，降级为起始持仓同股票等权买入持有'}
  }
 }
 return unavailable('沪深300与同股票历史覆盖不足，基准不可用')
}

export function buildSimulationAnalytics(rows:Trade[],initialCashFen:number|null,history:SimulationMarketHistory|null):SimulationAnalytics{
 const tradeStats=sellStats(rows)
 const equity=equityAnalytics(rows,initialCashFen,history)
 if(!equity){
  return {tradeStats,equity:null,benchmark:{source:'UNAVAILABLE',startDate:'',endDate:'',simulationReturnPercent:null,benchmarkReturnPercent:null,excessPercent:null,reason:initialCashFen==null?'未设置初始资金':(!history?'行情历史未加载':'行情覆盖不足，无法计算权益曲线')}}
 }
 return {tradeStats,equity,benchmark:benchmarkComparison(rows,equity,history)}
}
