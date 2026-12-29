import type {LedgerTransaction,PortfolioLedgerState,TransactionType,MissingReason} from '../../api/portfolioLedger'

/** 整数分 → 元字符串（纯整数运算，不经过浮点）。 */
export function formatFen(fen:number|null|undefined,empty='—'){
  if(fen===null||fen===undefined||!Number.isSafeInteger(fen))return empty
  const negative=fen<0,abs=Math.abs(fen)
  const yuan=Math.floor(abs/100),cents=abs%100
  return `${negative?'-':''}${yuan}.${String(cents).padStart(2,'0')}`
}

export function formatPercent(value:number|null|undefined,digits=2,empty='—'){
  if(value===null||value===undefined||!Number.isFinite(value))return empty
  return value.toFixed(digits)+'%'
}

export function todayShanghai(now=new Date()){
  const parts=new Intl.DateTimeFormat('en-US',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(now)
  const value=(type:string)=>parts.find(part=>part.type===type)?.value||''
  return `${value('year')}-${value('month')}-${value('day')}`
}

/** 与后端 PortfolioSupport.cutoff 一致：上海时间 20:00 前取前一日，之后可取当日。 */
export function valuationCutoffShanghai(now=new Date()){
  const parts=new Intl.DateTimeFormat('en-US',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',hour12:false}).formatToParts(now)
  const get=(type:string)=>Number(parts.find(part=>part.type===type)?.value||'0')
  const y=get('year'),m=get('month'),d=get('day'),h=get('hour')%24
  const utc=new Date(Date.UTC(y,m-1,d))
  if(h<20)utc.setUTCDate(utc.getUTCDate()-1)
  return utc.toISOString().slice(0,10)
}

export interface ReconciliationRow{
  instrumentId:string
  opening:number
  buy:number
  sell:number
  correction:number
  ending:number
  averageCost:string
}

/** 逐股票数量核对：期初 + 买入 − 卖出 + 更正 = 期末。 */
export function reconcileLedger(state:PortfolioLedgerState,rows:LedgerTransaction[]):ReconciliationRow[]{
  const map=new Map<string,ReconciliationRow>()
  const ensure=(instrumentId:string)=>{
    let row=map.get(instrumentId)
    if(!row){row={instrumentId,opening:0,buy:0,sell:0,correction:0,ending:0,averageCost:''};map.set(instrumentId,row)}
    return row
  }
  for(const item of state.openingPositions)ensure(item.instrumentId).opening+=item.quantity
  for(const item of rows){
    if(!item.instrumentId)continue
    if(item.type==='BUY'&&item.quantity!==null)ensure(item.instrumentId).buy+=item.quantity
    else if(item.type==='SELL'&&item.quantity!==null)ensure(item.instrumentId).sell+=item.quantity
    else if(item.type==='CORRECTION'&&item.quantity!==null)ensure(item.instrumentId).correction+=item.quantity
  }
  for(const item of state.positions){
    const row=ensure(item.instrumentId)
    row.ending=item.quantity
    row.averageCost=item.averageCost
  }
  return [...map.values()].sort((a,b)=>a.instrumentId.localeCompare(b.instrumentId))
}

export const TYPE_LABELS:Record<TransactionType,string>={
  BUY:'买入',SELL:'卖出',DIVIDEND:'分红',FEE:'费用',DEPOSIT:'入金',WITHDRAW:'出金',CORRECTION:'更正'
}

export const MISSING_REASON_LABELS:Record<MissingReason,string>={
  NO_DATA:'估值日无日线',SUSPENDED:'停牌/非正常交易',INVALID:'收盘价非法',UNAVAILABLE:'行情服务不可用'
}

export function missingReasonLabel(reason:string){
  return MISSING_REASON_LABELS[reason as MissingReason]||reason
}

export function signedCorrection(value:number){
  if(value===0)return '—'
  return (value>0?'+':'')+String(value)
}
