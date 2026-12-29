<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {ApiError} from '../api/auth'
import InfoTip from './InfoTip.vue'
import {parseYuanToCents,quotePriceToCents,type SimulationOverview} from './simulationReview'
import {searchInstruments,summaries,type Instrument,type Summary} from '../api/market'
import {createOrderDraftFromSignal,getEffectiveQuote,type DraftOrderSuggestion,type EffectiveQuoteView} from '../api/strategies'
import {useUnsavedDraft} from '../router/useUnsavedDraft'
import {formatStockName} from './stockNames'
import {
 availableSellQuantity,
 buyRatioQuantity,
 buyStep,
 calculateOrderPreview,
 isStarBoard,
 maxBuyCapacity,
 minBuyQty,
 ORDER_FEE_RATES as FEE_RATES,
 sellRatioQuantity,
 stepLimitPrice,
} from './simulationOrderDraft'
import {
 cancelSimulationOrder,
 convertSimulationOrderToIntraday,
 getSimulationOrders,
 settleSimulationOrders,
 submitSimulationOrder,
 type SimulationAccount,
 type SimulationOrder,
 type SimulationOrderStatus,
} from '../api/simulation'

export interface OrderPrefill{
 instrumentId:string
 name?:string
 side:1|-1
 qty?:string
 limit?:string
 predictionId?:string
 predictionOriginDate?:string
 predictionCreatedAt?:string
 strategyId?:string
 strategySignalId?:string
}

const props=withDefaults(defineProps<{
 owner:string
 account:SimulationAccount|null
 overview?:SimulationOverview|null
 stockNames?:ReadonlyMap<string,string>
 quotes?:Record<string,Summary>
 section?:'all'|'trade'|'active'|'history'|'none'
}>(),{section:'all'})

const emit=defineEmits<{
 (e:'changed'):void
 (e:'submitted'):void
 (e:'orders',orders:SimulationOrder[]):void
}>()

const STATUS_LABEL:Record<SimulationOrderStatus,string>={
 PENDING:'待处理',
 FILLED:'已成交',
 CANCELLED:'已撤销',
 EXPIRED:'已失效',
 NEEDS_REVIEW:'待核对',
}
const RATIOS=[
 {key:'all',label:'全部',num:1,den:1},
 {key:'half',label:'1/2仓',num:1,den:2},
 {key:'third',label:'1/3仓',num:1,den:3},
 {key:'quarter',label:'1/4仓',num:1,den:4},
] as const

const orders=ref<SimulationOrder[]>([]),loaded=ref(false),loading=ref(false),ordersError=ref('')
const now=ref(Date.now());let clockTimer:ReturnType<typeof setInterval>|null=null
const stock=ref(''),side=ref<1|-1>(1),qty=ref(''),limit=ref(''),msg=ref('')
const linkedPredictionId=ref(''),linkedOriginDate=ref(''),predictionReason=ref('')
const linkedStrategyId=ref(''),linkedStrategySignalId=ref('')
const strategyDraftMeta=ref<DraftOrderSuggestion|null>(null)
const strategyDraftBlockMsg=ref('')
const strategyDraftLoading=ref(false)
const limitTouched=ref(false)
const effectiveQuote=ref<EffectiveQuoteView|null>(null)
const submitting=ref(false),cancellingId=ref(''),convertingId=ref(''),settling=ref(false)
const confirmConvertOrder=ref<SimulationOrder|null>(null)
const attempt=ref<{id:string;fingerprint:string}|null>(null)
const stockName=ref(''),suggestions=ref<Instrument[]>([]),suggestOpen=ref(false),activeIndex=ref(-1)
const ratioNote=ref('')
const localQuote=ref<Summary|null>(null),quoteLoading=ref(false),quoteError=ref('')
const qtyInputRef=ref<HTMLInputElement|null>(null)
const formCardRef=ref<HTMLElement|null>(null)

let searchTimer:ReturnType<typeof setTimeout>|undefined,searchSeq=0,quoteSeq=0,draftSeq=0
let mayOpenSuggestions=false
let autoFillPriceOnQuote=false

const normalized=computed(()=>stock.value.trim().toUpperCase())
const instrumentValid=computed(()=>/^(SH|SZ)[0-9]{6}$/.test(normalized.value))
const limitFen=computed(()=>parseYuanToCents(limit.value))
const qtyNumber=computed(()=>/^[1-9]\d*$/.test(qty.value.trim())&&Number.isSafeInteger(Number(qty.value.trim()))?Number(qty.value.trim()):0)
const availableCashFen=computed(()=>props.overview?.cashFen??null)
const frozenCashFen=computed(()=>props.overview?.frozenCashFen??props.account?.frozenCashFen??0)

const holdingEntry=computed(()=>instrumentValid.value?props.overview?.holdings.find(h=>h.id===normalized.value)??null:null)
const heldQty=computed(()=>holdingEntry.value?.qty??0)
const holdingCostFen=computed(()=>holdingEntry.value?.cost??0)
const avgCostFen=computed(()=>heldQty.value>0?Math.round(holdingCostFen.value/heldQty.value):null)
const frozenSellById=computed(()=>{
 const map:Record<string,number>={}
 for(const o of orders.value){
  if(o.side===-1&&(o.status==='PENDING'||o.status==='NEEDS_REVIEW')){
   map[o.instrumentId]=(map[o.instrumentId]??0)+o.qty
  }
 }
 return map
})
const frozenSellQty=computed(()=>instrumentValid.value?(frozenSellById.value[normalized.value]??0):0)
const availableSellQty=computed(()=>availableSellQuantity(heldQty.value,frozenSellQty.value))

const activeQuote=computed<Summary|null>(()=>{
 if(!instrumentValid.value)return null
 if(localQuote.value&&localQuote.value.instrumentId===normalized.value)return localQuote.value
 return props.quotes?.[normalized.value]??null
})
const latestCloseFen=computed(()=>{
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value){
  if(eq.state==='AVAILABLE'&&eq.closeFen!=null&&eq.closeFen>0)return eq.closeFen
  if(eq.state==='SUSPENDED'&&eq.lastTradableCloseFen!=null&&eq.lastTradableCloseFen>0)return eq.lastTradableCloseFen
 }
 const q=activeQuote.value
 return q?.state==='AVAILABLE'&&q.close?quotePriceToCents(q.close):null
})
const latestCloseDate=computed(()=>{
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value){
  if(eq.state==='AVAILABLE'&&eq.tradeDate)return eq.tradeDate
  if(eq.state==='SUSPENDED'&&eq.tradeDate)return eq.tradeDate
 }
 return activeQuote.value?.lastTradeDate??null
})
const latestQuoteProvider=computed(()=>{
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value&&eq.provider)return eq.provider
 return activeQuote.value?.provider??null
})
const latestCloseText=computed(()=>latestCloseFen.value!=null?money(latestCloseFen.value):'')
const priceGapInfo=computed(()=>{
 const meta=strategyDraftMeta.value
 if(!meta||meta.signalPriceFen==null||meta.signalPriceFen<=0||latestCloseFen.value==null||latestCloseFen.value<=0)return null
 const gap=latestCloseFen.value-meta.signalPriceFen
 if(gap===0)return null
 const pct=((gap/meta.signalPriceFen)*100).toFixed(2)
 return {
  signalFen:meta.signalPriceFen,
  signalDate:meta.signalTradeDate,
  latestFen:latestCloseFen.value,
  latestDate:latestCloseDate.value,
  gapFen:gap,
  gapPct:(gap>0?'+':'')+pct,
 }
})
const strategyQuoteBlocked=computed(()=>{
 if(!linkedStrategySignalId.value)return false
 if(strategyDraftBlockMsg.value)return true
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value&&(eq.state==='SUSPENDED'||eq.state==='UNAVAILABLE'||eq.state==='NO_DATA'))return true
 return !!quoteError.value&&latestCloseFen.value==null
})
const quoteFreshnessText=computed(()=>{
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value){
  if(eq.state==='SUSPENDED')return '停牌'
  if(eq.state==='NO_DATA')return '无有效报价'
  if(eq.state==='UNAVAILABLE')return '报价服务暂不可用'
  if(eq.state==='AVAILABLE')return eq.staleDate?'近期日线有缺失':`有效 RAW（${eq.provider||'—'}）`
 }
 const q=activeQuote.value
 if(!q)return quoteError.value?'行情读取失败':'未获取报价'
 if(q.state!=='AVAILABLE'||!q.close)return '无可用收盘价'
 if(q.freshness==='FRESH')return '日线正常'
 if(q.freshness==='STALE')return '近期日线有缺失'
 return '更新状态待确认'
})
const quoteWarning=computed(()=>{
 if(!instrumentValid.value||quoteLoading.value)return ''
 const eq=effectiveQuote.value
 if(eq&&eq.instrumentId===normalized.value){
  if(eq.state==='SUSPENDED')return `当前最新交易日（${eq.tradeDate||'未知日期'}）停牌，无法确认正常成交条件；历史参考收盘价仅供查阅。`
  if(eq.state==='NO_DATA')return '暂未找到该股票已发布的有效未复权（RAW）报价，暂无法确认交易条件。'
  if(eq.state==='UNAVAILABLE')return linkedStrategySignalId.value?'有效报价接口暂不可用，策略草稿已暂停提交，请点击「刷新报价」重试。':'有效报价接口暂不可用，请稍后刷新或人工核对限价。'
  if(eq.state==='AVAILABLE'){
   if(eq.staleDate)return `当前参考日线截至 ${eq.tradeDate||'未知日期'}，近期日线有缺失，请注意避免误用历史价格。`
   return ''
  }
 }
 if(strategyDraftMeta.value?.quoteWarning)return strategyDraftMeta.value.quoteWarning
 if(quoteError.value)return linkedStrategySignalId.value?'最新行情读取失败，策略草稿已暂停提交，请点击「刷新报价」重试。':'最新行情读取失败，请手动核对委托价格后再提交。'
 const q=activeQuote.value
 if(!q)return ''
 if(q.state!=='AVAILABLE'||!q.close)return '当前缺少可用收盘价（可能停牌或未发布），请谨慎核对限价。'
 if(q.freshness==='STALE')return `当前参考日线截至 ${q.lastTradeDate||'未知日期'}，近期日线有缺失，请注意避免误用历史价格。`
 if(q.freshness!=='FRESH')return `当前参考日线截至 ${q.lastTradeDate||'未知日期'}，更新状态待确认，请核对价格日期。`
 return ''
})

const resolvedName=computed(()=>{
 if(stockName.value)return stockName.value
 const fromMap=props.stockNames?.get(normalized.value)
 if(fromMap)return fromMap
 const q=activeQuote.value
 if(q?.displayNameVerified&&q.displayName&&q.displayName!==q.instrumentId)return q.displayName
 return ''
})

const sellableHoldings=computed(()=>{
 return (props.overview?.holdings??[]).map(h=>{
  const frozen=frozenSellById.value[h.id]??0
  return {...h,name:props.stockNames?.get(h.id)||'',frozen,available:availableSellQuantity(h.qty,frozen)}
 })
})

const starBoard=computed(()=>isStarBoard(normalized.value))
const buyMin=computed(()=>minBuyQty(normalized.value))
const buyLotStep=computed(()=>buyStep(normalized.value))
const buyCapacity=computed(()=>instrumentValid.value&&side.value===1&&limitFen.value!=null&&limitFen.value>0&&availableCashFen.value!=null?maxBuyCapacity(availableCashFen.value,limitFen.value,FEE_RATES,normalized.value):null)

const ratioMaxText=computed(()=>{
 if(side.value===1){
  if(availableCashFen.value==null)return '未设置初始资金，无法计算可买上限。'
  if(limitFen.value==null||limitFen.value<=0)return '填写限价后计算可买上限与快捷比例。'
  const cap=buyCapacity.value
  if(!cap||cap.qty<=0)return `可用资金 ${money(availableCashFen.value)} 元不足以买入 ${buyMin.value} 股（限价金额 + 费用上限须不超过可用资金）。`
  const ruleLabel=starBoard.value?`科创板 ${buyMin.value} 股起步、${buyLotStep.value} 股递增`:`整手 ${buyMin.value} 股`
  return `最多可买 ${cap.qty} 股（限价金额 ${money(cap.amountFen)} 元 + 买入费用上限 ${money(cap.feeFen)} 元 ≤ 可用资金 ${money(availableCashFen.value)} 元，${ruleLabel}）。`
 }
 if(availableSellQty.value<=0)return frozenSellQty.value>0?`可卖数量为 0：持仓 ${heldQty.value} 股已被未完成卖出委托冻结 ${frozenSellQty.value} 股。`:'当前没有可卖数量。'
 return `最多可卖 ${availableSellQty.value} 股（按可卖数量已扣未完成卖出委托冻结 ${frozenSellQty.value} 股；卖出允许零股）。`
})

const preview=computed(()=>{
 if(!instrumentValid.value||qtyNumber.value<=0||limitFen.value==null||limitFen.value<=0)return null
 return calculateOrderPreview({
  side:side.value,
  qty:qtyNumber.value,
  priceFen:limitFen.value,
  heldQty:heldQty.value,
  holdingCostFen:holdingCostFen.value,
  availableCashFen:availableCashFen.value,
  rates:FEE_RATES,
 })
})

const estimate=computed(()=>{
 const p=preview.value
 if(!p)return ''
 return side.value===1
  ?`预计冻结 ${money(p.settlementFen)} 元（限价金额 ${money(p.amountFen)} 元 + 费用上限 ${money(p.feeFen)} 元：佣金 ${money(p.commissionFen)} + 过户费 ${money(p.transferFen)}）；按实际开盘价成交时按实际费用结算并释放差额`
  :`预计成交费用 ${money(p.feeFen)} 元（佣金 ${money(p.commissionFen)} + 印花税 ${money(p.stampFen)} + 过户费 ${money(p.transferFen)}），成交后从卖出所得中扣除`
})

const activeOrders=computed(()=>orders.value.filter(o=>o.status==='PENDING'||o.status==='NEEDS_REVIEW'))
const pendingSells=computed(()=>side.value===-1?activeOrders.value.filter(o=>o.side===-1&&o.instrumentId===normalized.value):[])
const sellBlocked=computed(()=>side.value===-1&&(!loaded.value||!!ordersError.value||availableSellQty.value===0||qtyNumber.value>availableSellQty.value))
const historyOrders=computed(()=>orders.value.filter(o=>o.status!=='PENDING'&&o.status!=='NEEDS_REVIEW'))
const visibleOrders=computed(()=>{
 if(props.section==='active')return activeOrders.value
 if(props.section==='history')return historyOrders.value
 return orders.value
})
const showTrade=computed(()=>props.section==='all'||props.section==='trade')
const showOrdersList=computed(()=>props.section==='all'||props.section==='active'||props.section==='history')

function money(fen:number|null|undefined){
 if(fen==null||!Number.isFinite(fen))return '—'
 const sign=fen<0?'-':'',abs=Math.abs(fen)
 return sign+(Math.trunc(abs/100)).toFixed(0)+'.'+String(abs%100).padStart(2,'0')
}
function moneyComma(fen:number|null|undefined){
 if(fen==null||!Number.isFinite(fen))return '—'
 const sign=fen<0?'-':'',abs=Math.abs(fen)
 return sign+(Math.trunc(abs/100)).toLocaleString('zh-CN')+'.'+String(abs%100).padStart(2,'0')
}
function signedMoneyComma(fen:number|null|undefined){
 if(fen==null||!Number.isFinite(fen))return '—'
 return (fen>0?'+':'')+moneyComma(fen)
}
function pnlTone(value:number|null|undefined){
 if(value==null||value===0)return 'tone-flat'
 return value>0?'tone-rise':'tone-fall'
}
function formatTimestamp(value:string|null){
 if(!value)return '—'
 const d=new Date(value)
 return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{hour12:false})
}
function orderStockLabel(code:string){
 return formatStockName(code,props.stockNames)
}

function setSide(next:1|-1){
 if(side.value===next)return
 side.value=next
 ratioNote.value=''
 msg.value=''
}
function ratioDisabled(r:{num:number;den:number}){
 if(side.value===1){
  const cap=buyCapacity.value
  return !cap||cap.qty<buyMin.value||buyRatioQuantity(cap.qty,r.num,r.den,buyLotStep.value)<buyMin.value
 }
 return availableSellQty.value<=0||sellRatioQuantity(availableSellQty.value,r.num,r.den)<=0
}
function applyRatio(r:{key:string;label:string;num:number;den:number}){
 ratioNote.value=''
 if(side.value===1){
  const cap=buyCapacity.value
  if(!cap||cap.qty<=0){ratioNote.value=`当前没有可买入的 ${buyMin.value} 股起步数量，未填入。`;return}
  const value=buyRatioQuantity(cap.qty,r.num,r.den,buyLotStep.value)
  if(value<buyMin.value){ratioNote.value=`按 ${r.label} 计算的数量不足 ${buyMin.value} 股，未填入；可改选更大比例。`;return}
  qty.value=String(value)
  const ruleLabel=starBoard.value?`科创板 ${buyMin.value} 股起步、${buyLotStep.value} 股递增`:`整手 ${buyMin.value} 股`
  ratioNote.value='已按 '+r.label+' 填入 '+value+' 股（'+ruleLabel+'，按可用资金、冻结与费用上限计算）；只填数量，未提交委托。'
  return
 }
 const value=sellRatioQuantity(availableSellQty.value,r.num,r.den)
 if(value<=0){ratioNote.value='当前可卖数量为 0，未填入。';return}
 qty.value=String(value)
 ratioNote.value='已按 '+r.label+' 填入 '+value+' 股（按已扣冻结的可卖数量'+(r.num===r.den?'':'向下取整，卖出允许零股')+'）；只填数量，未提交委托。'
}

function adjustLimit(deltaFen:number){
 const base=limit.value.trim()||latestCloseText.value
 const next=stepLimitPrice(base,deltaFen)
 if(next){limitTouched.value=true;limit.value=next}
}
function useLatestClose(){
 if(latestCloseText.value){
  limitTouched.value=true
  limit.value=latestCloseText.value
  msg.value=''
 }
}

async function loadQuoteForStock(code:string,allowPrefill:boolean){
 if(!/^(SH|SZ)[0-9]{6}$/.test(code)){localQuote.value=null;effectiveQuote.value=null;quoteError.value='';return}
 const turn=++quoteSeq
 quoteLoading.value=true;quoteError.value=''
 // A01/A02: try unified effective RAW quote first; gracefully fall back to summaries() if unavailable.
 let eqHit:EffectiveQuoteView|null=null
  try{
   const candidate=await getEffectiveQuote(code)
   if(turn!==quoteSeq)return
   if(candidate&&candidate.instrumentId===code){
    effectiveQuote.value=candidate
    if(candidate.state==='AVAILABLE'&&candidate.closeFen!=null&&candidate.closeFen>0){
     eqHit=candidate
     if(allowPrefill&&!limitTouched.value){
      limit.value=money(candidate.closeFen)
     }
    }
   }
  }catch{
   if(turn!==quoteSeq)return
  }
 const cached=props.quotes?.[code]
 if(cached&&cached.state==='AVAILABLE'&&cached.close){
  localQuote.value=cached
  quoteError.value=''
  if(allowPrefill&&!limitTouched.value&&!eqHit&&!limit.value.trim()){
   const fen=quotePriceToCents(cached.close)
   if(fen!=null&&fen>0)limit.value=money(fen)
  }
  if(cached.displayNameVerified&&cached.displayName&&!stockName.value)stockName.value=cached.displayName
  quoteLoading.value=false
  return
 }
 try{
  const list=await summaries([code])
  if(turn!==quoteSeq)return
  const found=list.find(q=>q.instrumentId===code)??null
  localQuote.value=found
  if(found?.displayNameVerified&&found.displayName&&!stockName.value)stockName.value=found.displayName
  if(allowPrefill&&!limitTouched.value&&!eqHit&&!limit.value.trim()&&found?.state==='AVAILABLE'&&found.close){
   const fen=quotePriceToCents(found.close)
   if(fen!=null&&fen>0)limit.value=money(fen)
  }
 }catch{
  if(turn===quoteSeq&&!eqHit){localQuote.value=null;quoteError.value='行情读取失败'}
 }finally{
  if(turn===quoteSeq)quoteLoading.value=false
 }
}
async function refreshCurrentQuote(){
 if(!instrumentValid.value||quoteLoading.value)return
 await loadQuoteForStock(normalized.value,!limitTouched.value)
}

function invalidateSearch(){
 const seq=++searchSeq
 if(searchTimer!==undefined){clearTimeout(searchTimer);searchTimer=undefined}
 return seq
}
function clearSuggestions(){
 suggestions.value=[];suggestOpen.value=false;activeIndex.value=-1
}
function onStockInput(){
 stockName.value=''
 localQuote.value=null
 quoteError.value=''
 const seq=invalidateSearch()
 clearSuggestions()
 mayOpenSuggestions=true
 const value=stock.value.trim()
 if(value.length<2||/^(SH|SZ)\d{6}$/i.test(value))return
 searchTimer=setTimeout(()=>{
  searchTimer=undefined
  if(seq===searchSeq)void runSearch(value,seq)
 },220)
}
async function runSearch(value:string,seq:number){
 try{
  const page=await searchInstruments(value,1,8)
  if(seq!==searchSeq)return
  const items=(page.items||[]).filter(item=>/^(SH|SZ)[0-9]{6}$/.test(item.instrumentId)&&(!item.category||item.category==='STOCK')).slice(0,6)
  suggestions.value=items;suggestOpen.value=mayOpenSuggestions&&items.length>0;activeIndex.value=-1
 }catch{if(seq===searchSeq)clearSuggestions()}
}
function onStockFocus(){
 mayOpenSuggestions=true
 if(suggestions.value.length&&!/^(SH|SZ)\d{6}$/i.test(stock.value.trim()))suggestOpen.value=true
}
function closeSuggestions(){mayOpenSuggestions=false;suggestOpen.value=false;activeIndex.value=-1}
function pickStock(item:Instrument){
 invalidateSearch()
 const same=item.instrumentId===normalized.value
 stock.value=item.instrumentId;stockName.value=item.displayName
 limit.value='';limitTouched.value=false
 strategyDraftMeta.value=null;strategyDraftBlockMsg.value='';effectiveQuote.value=null
 linkedStrategyId.value='';linkedStrategySignalId.value=''
 clearSuggestions();ratioNote.value='';msg.value=''
 autoFillPriceOnQuote=true
 if(same)void loadQuoteForStock(item.instrumentId,true)
}
function pickHolding(h:{id:string;name:string;closeFen:number|null}){
 invalidateSearch()
 stock.value=h.id
 stockName.value=h.name||props.stockNames?.get(h.id)||''
 limit.value=h.closeFen!=null?money(h.closeFen):''
 limitTouched.value=false
 qty.value=''
 ratioNote.value=''
 msg.value=''
 strategyDraftMeta.value=null;strategyDraftBlockMsg.value='';effectiveQuote.value=null
 linkedStrategyId.value=''
 linkedStrategySignalId.value=''
 clearSuggestions()
 autoFillPriceOnQuote=h.closeFen==null
 void loadQuoteForStock(h.id,h.closeFen==null)
 void nextTick(()=>qtyInputRef.value?.focus())
}
function stockKey(event:KeyboardEvent){
 if(event.key==='Escape'){closeSuggestions();return}
 if(!suggestions.value.length)return
 if(event.key==='ArrowDown'){event.preventDefault();activeIndex.value=(activeIndex.value+1)%suggestions.value.length;suggestOpen.value=true}
 else if(event.key==='ArrowUp'){event.preventDefault();activeIndex.value=(activeIndex.value-1+suggestions.value.length)%suggestions.value.length;suggestOpen.value=true}
 else if(event.key==='Enter'&&suggestOpen.value&&activeIndex.value>=0){event.preventDefault();pickStock(suggestions.value[activeIndex.value]!)}
}

watch(normalized,code=>{
 if(/^(SH|SZ)[0-9]{6}$/.test(code)){
  const allow=autoFillPriceOnQuote||(!limit.value.trim()&&!limitTouched.value)
  autoFillPriceOnQuote=false
  void loadQuoteForStock(code,allow)
 }else{
  quoteSeq++;localQuote.value=null;quoteError.value='';quoteLoading.value=false
 }
})

const dirty=computed(()=>!!(qty.value.trim()||(limit.value.trim()&&(limitTouched.value||!pendingSells.value.length||availableSellQty.value>0))))
useUnsavedDraft(dirty,'模拟委托草稿')
function clearDraft(){
 stock.value='';stockName.value='';qty.value='';limit.value='';msg.value='';ratioNote.value=''
 limitTouched.value=false
 draftSeq++;strategyDraftLoading.value=false
 linkedPredictionId.value='';linkedOriginDate.value='';predictionReason.value=''
 linkedStrategyId.value='';linkedStrategySignalId.value=''
 strategyDraftMeta.value=null;strategyDraftBlockMsg.value='';effectiveQuote.value=null
 localQuote.value=null;quoteError.value=''
 invalidateSearch();clearSuggestions();attempt.value=null
}
watch([stock,side,limit],()=>{ratioNote.value=''})

async function loadOrders(){
 if(loading.value)return
 loading.value=true
 try{
  const list=await getSimulationOrders()
  orders.value=list;loaded.value=true;ordersError.value=''
  emit('orders',list)
 }catch(e){ordersError.value=(e as Error).message+' 委托列表读取失败，请重新读取。'}
 finally{loading.value=false}
}
onMounted(()=>{void loadOrders();clockTimer=setInterval(()=>{now.value=Date.now()},1000)})
onUnmounted(()=>{if(clockTimer)clearInterval(clockTimer);invalidateSearch();quoteSeq++;draftSeq++})
watch(()=>props.owner,()=>{
 orders.value=[];loaded.value=false;ordersError.value='';msg.value='';attempt.value=null;ratioNote.value=''
 stockName.value='';localQuote.value=null;quoteError.value='';invalidateSearch();clearSuggestions()
 emit('orders',[]);void loadOrders()
})

function validationError(){
 const instrument=normalized.value
 if(!/^(SH|SZ)[0-9]{6}$/.test(instrument))return '请输入沪深股票代码，例如 SH600030，或从名称联想中选择。'
 if(!/^[1-9]\d*$/.test(qty.value.trim()))return '股数须为正整数。'
 const count=Number(qty.value.trim())
 if(!Number.isSafeInteger(count))return '股数过大。'
 if(side.value===1){
  const min=minBuyQty(instrument),step=buyStep(instrument)
  if(count<min||(count-min)%step!==0){
   return isStarBoard(instrument)
    ?`科创板买入须 ${min} 股起步，超出部分按 ${step} 股递增。`
    :'买入数量须为 100 股整数倍；卖出可为任意正整数（含零股）。'
  }
 }else if(count>availableSellQty.value){
  return `可卖数量不足：当前可卖 ${availableSellQty.value} 股（持仓 ${heldQty.value} 股，已冻结 ${frozenSellQty.value} 股）。`
 }else if(starBoard.value&&availableSellQty.value<200&&count!==availableSellQty.value){
  return `科创板可卖余额不足 200 股（当前 ${availableSellQty.value} 股），须一次性全部卖出。`
 }
 const price=parseYuanToCents(limit.value)
 if(price==null||price<=0)return '限价须为正数，最多两位小数。'
 if(price>100000000)return '限价超出支持范围。'
 return null
}

async function submitOrder(){
 if(submitting.value)return
 if(side.value===-1&&(!loaded.value||ordersError.value)){msg.value='请先刷新委托，确认可卖数量。';return}
 msg.value=''
 const error=validationError()
 if(error){msg.value=error;return}
 const instrument=normalized.value
 const count=Number(qty.value.trim())
 const price=parseYuanToCents(limit.value)!
 const fingerprint=[instrument,side.value,count,price,linkedPredictionId.value,linkedStrategyId.value,linkedStrategySignalId.value,strategyDraftMeta.value?.budgetSide??''].join('|')
 if(!attempt.value||attempt.value.fingerprint!==fingerprint)attempt.value={id:crypto.randomUUID(),fingerprint}
 submitting.value=true
 const hadStrategy=!!linkedStrategyId.value
 try{
  const created=await submitSimulationOrder({
   orderId:attempt.value.id,instrumentId:instrument,side:side.value,qty:count,limitPriceFen:price,
   ...(linkedPredictionId.value?{predictionId:linkedPredictionId.value,predictionReason:predictionReason.value.trim()||undefined}:{}),
   ...(linkedStrategyId.value?{strategyId:linkedStrategyId.value,strategySignalId:linkedStrategySignalId.value||undefined,...(strategyDraftMeta.value?.budgetSide?{budgetSide:strategyDraftMeta.value.budgetSide}:{})}:{}),
  })
  attempt.value=null
  quoteSeq++;draftSeq++;autoFillPriceOnQuote=false;quoteLoading.value=false;strategyDraftLoading.value=false
  effectiveQuote.value=null
  qty.value='';limit.value='';ratioNote.value=''
  emit('submitted')
  linkedPredictionId.value='';linkedOriginDate.value='';predictionReason.value=''
  linkedStrategyId.value='';linkedStrategySignalId.value=''
  strategyDraftMeta.value=null;strategyDraftBlockMsg.value='';limitTouched.value=false
  msg.value='模拟委托已提交（'+STATUS_LABEL[created.status]+'）'+(created.predictionId?'，已关联预测 '+created.predictionId.slice(0,8)+'…':'')+(hadStrategy?'，已关联投资策略（成交后自动计入执行进度与复盘，撤单自动释放预占）':'')+'：'+created.reason
  await loadOrders()
  emit('changed')
 }catch(e){
  if(e instanceof ApiError){
   if([400,409,422,503].includes(e.status)){
    attempt.value=null
    msg.value=e.message
    if(e.status===409){
     if(hadStrategy&&e.code&&/^(STRATEGY_|SIGNAL_|CALENDAR_UNKNOWN|QUOTE_)/.test(e.code))strategyDraftBlockMsg.value=e.message
     await loadOrders()
    }
   }else msg.value=e.message+' 委托提交结果未知，可直接重试（将复用原委托号，避免重复委托）。'
  }else msg.value=(e as Error).message+' 委托提交结果未知，可重试（将复用原委托号）。'
 }finally{submitting.value=false}
}

function intradayOrder(order:SimulationOrder){return order.intradayOrder===true||(order.targetDate!=null&&order.targetDate===order.submittedDate)}
function shanghaiToday(ms=now.value){
 return new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date(ms))
}
function inContinuousSession(ms=now.value){
 const parts=new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',hour12:false}).formatToParts(new Date(ms))
 const hour=Number(parts.find(p=>p.type==='hour')?.value??-1)
 const minute=Number(parts.find(p=>p.type==='minute')?.value??-1)
 const mins=hour*60+minute
 return (mins>=570&&mins<690)||(mins>=780&&mins<897)
}
function convertIneligibleReason(order:SimulationOrder):string|null{
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return null
 if(intradayOrder(order))return null
 const today=shanghaiToday()
 if(order.targetDate&&order.targetDate<today)return '目标交易日已过去，按原规则结算核对'
 if(order.targetDate===today&&!inContinuousSession())return '非连续竞价时段，暂不可转为盘中委托'
 if(order.targetDate===today&&order.reasonCode&&!['WAITING_TARGET','WAITING_DATA','MARKET_UNAVAILABLE'].includes(order.reasonCode)){
  return '原目标日行情异常或不可用，按原规则核对'
 }
 if(!inContinuousSession())return '连续竞价时段（09:30–11:30、13:00–14:57）可转为盘中委托'
 return null
}
function canConvert(order:SimulationOrder){
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return false
 if(intradayOrder(order))return false
 return convertIneligibleReason(order)===null
}
function requestConvert(order:SimulationOrder){
 if(convertingId.value||!canConvert(order))return
 confirmConvertOrder.value=order
 msg.value=''
}
function closeConvertDialog(){
 if(convertingId.value)return
 confirmConvertOrder.value=null
}
async function confirmConvert(){
 const order=confirmConvertOrder.value
 if(!order||convertingId.value)return
 convertingId.value=order.orderId;msg.value=''
 try{
  const updated=await convertSimulationOrderToIntraday(order.orderId)
  confirmConvertOrder.value=null
  await loadOrders()
  emit('changed')
  msg.value=updated.status==='FILLED'
   ?`已转为盘中委托并立即按${updated.side===1?'卖一':'买一'}价 ${money(updated.filledPriceFen)} 元成交（流水 #${updated.filledTradeSeq}）。`
   :`已转为盘中${updated.side===1?'买入':'卖出'}委托，原冻结已沿用：${updated.reason}`
 }catch(e){
  confirmConvertOrder.value=null
  if(e instanceof ApiError&&[400,404,409,503].includes(e.status)){
   msg.value=e.message
   if(e.status===409){await loadOrders();emit('changed')}
  }else msg.value=(e as Error).message+' 转换结果未知，请刷新委托列表核对（重复点击不会重复转换）。'
 }finally{convertingId.value=''}
}
function deadline(order:SimulationOrder){return order.cancelDeadline??null}
function canCancel(order:SimulationOrder){
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return false
 const cutoff=deadline(order)
 return !cutoff||new Date(cutoff).getTime()>now.value
}
function cutoffLabel(order:SimulationOrder){
 if(order.cancelDeadline)return formatTimestamp(order.cancelDeadline)
 return order.targetDate?order.targetDate+(intradayOrder(order)?' 15:00':' 09:30')+'（上海时间）':'待交易日历确认'
}
function cancelState(order:SimulationOrder){
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return ''
 const cutoff=deadline(order)
 if(intradayOrder(order)){
  return cutoff&&new Date(cutoff).getTime()<=now.value?'已收盘，等待释放冻结':'未成交部分可在收盘前撤销'
 }
 if(cutoff&&new Date(cutoff).getTime()<=now.value)return '已过开盘截止，等待结算，不可撤销'
 return '开盘截止前可撤销；过截止后只能等待结算核对'
}
function freezeText(order:SimulationOrder){
 if(order.status==='PENDING'||order.status==='NEEDS_REVIEW'){
  return order.side===1
   ?`冻结 ${money(order.reserveCashFen)} 元（限价金额 + 费用上限 ${money(order.feeUpperFen)} 元）`
   :`冻结 ${order.qty} 股可卖股份`
 }
 return order.side===1?'买入冻结已释放':'卖出冻结已释放'
}
async function cancelOrder(order:SimulationOrder){
 if(cancellingId.value||!canCancel(order))return
 if(!window.confirm('撤销该未成交委托？撤销后将释放冻结资金或冻结股份。'))return
 cancellingId.value=order.orderId;msg.value=''
 try{
  const updated=await cancelSimulationOrder(order.orderId)
  await loadOrders()
  emit('changed')
  msg.value=updated.status==='CANCELLED'
   ?'委托已撤销，冻结已释放（'+STATUS_LABEL[updated.status]+'）。'
   :'无法确认撤单截止时间，已转待核对（'+STATUS_LABEL[updated.status]+'）；冻结保留，待交易日历恢复后核对。'
 }catch(e){
  if(e instanceof ApiError&&[400,404,409,503].includes(e.status)){
   msg.value=e.message
   if(e.status===409){await loadOrders();emit('changed')}
  }else msg.value=(e as Error).message+' 撤销结果未知，请重新读取委托列表核对。'
 }finally{cancellingId.value=''}
}
async function checkDue(){
 if(settling.value)return
 settling.value=true;msg.value=''
 try{
  orders.value=await settleSimulationOrders();loaded.value=true;ordersError.value=''
  msg.value='已检查到期委托并刷新委托列表。'
  emit('changed')
 }catch(e){
  msg.value=e instanceof ApiError?e.message:(e as Error).message+' 检查到期委托失败，请稍后重试。'
 }finally{settling.value=false}
}

async function loadStrategyDraftContext(signalId:string,seq:number){
 strategyDraftLoading.value=true
 strategyDraftBlockMsg.value=''
 try{
  const draft=await createOrderDraftFromSignal(signalId)
  if(seq!==draftSeq||linkedStrategySignalId.value!==signalId)return
  strategyDraftMeta.value=draft
  side.value=draft.side==='SELL'?-1:1
  if(draft.instrumentId)stock.value=draft.instrumentId
  if(draft.suggestedQty>0)qty.value=String(draft.suggestedQty)
  if(draft.latestPriceFen!=null&&draft.latestPriceFen>0){
   effectiveQuote.value={
    instrumentId:draft.instrumentId,
    state:(draft.latestQuoteState as EffectiveQuoteView['state'])||'AVAILABLE',
    tradeDate:draft.latestTradeDate??null,
    closeFen:draft.latestPriceFen,
    prevCloseFen:null,
    provider:draft.latestProvider??null,
    versionId:draft.latestVersionId??null,
    suspended:draft.latestQuoteState==='SUSPENDED',
    staleDate:false,
    lastTradableDate:draft.latestTradeDate??null,
    lastTradableCloseFen:draft.latestPriceFen,
   }
   if(!limitTouched.value)limit.value=money(draft.latestPriceFen)
  }else if(!limitTouched.value&&draft.referencePriceFen!=null&&draft.referencePriceFen>0){
   limit.value=money(draft.referencePriceFen)
  }
 }catch(e){
  if(seq!==draftSeq||linkedStrategySignalId.value!==signalId)return
  strategyDraftMeta.value=null
  strategyDraftBlockMsg.value=(e as Error).message||'该策略信号当前不可用于下单，请返回策略中心刷新核对。'
 }finally{
  if(seq===draftSeq)strategyDraftLoading.value=false
 }
}

function prefill(payload:OrderPrefill){
 const code=payload.instrumentId.trim().toUpperCase()
 if(!/^(SH|SZ)[0-9]{6}$/.test(code))return
 invalidateSearch()
 clearSuggestions()
 side.value=payload.side
 stock.value=code
 stockName.value=payload.name||props.stockNames?.get(code)||''
 qty.value=payload.qty??''
 ratioNote.value=''
 msg.value=''
 limitTouched.value=false
 strategyDraftMeta.value=null
 strategyDraftBlockMsg.value=''
 effectiveQuote.value=null
 linkedStrategyId.value=payload.strategyId?.trim()||''
 linkedStrategySignalId.value=payload.strategySignalId?.trim()||''
 if(payload.predictionId){
  linkedPredictionId.value=payload.predictionId.trim()
  linkedOriginDate.value=payload.predictionOriginDate?.trim()||''
  predictionReason.value=''
 }else{
  linkedPredictionId.value='';linkedOriginDate.value='';predictionReason.value=''
 }
 if(payload.limit){
  limit.value=payload.limit
  autoFillPriceOnQuote=false
 }else{
  const q=props.quotes?.[code]
  const fen=q?.state==='AVAILABLE'&&q.close?quotePriceToCents(q.close):null
  limit.value=fen!=null?money(fen):''
  autoFillPriceOnQuote=fen==null
 }
 if(linkedStrategySignalId.value){
  const seq=++draftSeq
  void loadStrategyDraftContext(linkedStrategySignalId.value,seq)
 }else{
  draftSeq++
  strategyDraftLoading.value=false
  void loadQuoteForStock(code,!limitTouched.value&&!payload.limit)
 }
 void nextTick(()=>{
  formCardRef.value?.scrollIntoView?.({block:'start',behavior:'smooth'})
  qtyInputRef.value?.focus()
 })
}

defineExpose({reload:loadOrders,prefill})
</script>

<template>
<section v-show="section!=='none'" ref="formCardRef" class="order-center" data-test="simulation-order-center">
 <template v-if="showTrade">
  <div class="order-title">
   <h3>{{section==='trade'?'模拟交易下单':'模拟委托与订单中心'}}</h3>
   <InfoTip label="模拟委托规则与风险说明">
    <p>与手工“添加模拟流水”（补记成交）不同：模拟委托只填写方向、数量和限价，服务端在下一交易日（由交易日历确认）按已发布 RAW 开盘价模拟成交——买入开盘价不高于限价、卖出开盘价不低于限价才成交，否则当日失效；停牌失效，行情未发布等待、缺行情/缺价/服务不可用转“待核对”，不使用旧价格。撤销规则：目标交易日 09:30（上海时间）为截止，严格早于截止可撤；等于或晚于截止只能等待结算。沪深连续竞价时段提交的买单查卖一价，可卖昨仓的卖单查买一价，报价足量且满足限价才成交。盘中单收盘未成交释放冻结。本系统不向券商下单。</p>
   </InfoTip>
  </div>
  <p class="hint order-summary">模拟账户 · 盘中买入检查实时卖一，昨仓卖出检查实时买一 · 其他委托按目标交易日开盘规则处理</p>

  <div class="side-toggle" role="group" aria-label="买卖方向" data-test="order-side-group">
   <button type="button" :aria-pressed="side===1" :class="['side-btn','buy',{active:side===1}]" data-test="order-side-buy" @click="setSide(1)">买入</button>
   <button type="button" :aria-pressed="side===-1" :class="['side-btn','sell',{active:side===-1}]" data-test="order-side-sell" @click="setSide(-1)">卖出</button>
  </div>

  <p v-if="account&&account.initialCashFen==null&&side===1" class="hint" data-test="order-cash-hint">当前账号未设置初始资金：买入模拟委托需先设置初始资金；卖出委托只需持有可卖股份。</p>

  <section v-if="side===-1" class="holding-picker" data-test="order-sell-holdings">
   <div class="picker-head"><strong>选择要卖出的持仓</strong><span class="hint">点击自动带入股票、参考价，不自动提交</span></div>
   <p v-if="!sellableHoldings.length" class="hint empty-sell" data-test="order-no-holdings">当前没有可卖模拟持仓，可切换「买入」下单或等待买入委托成交。</p>
   <div v-else class="holding-chips">
    <button
     v-for="h in sellableHoldings"
     :key="h.id"
     type="button"
     :class="['holding-chip',{selected:normalized===h.id}]"
     :data-test="'order-pick-holding-'+h.id"
     @click="pickHolding(h)"
    >
     <strong>{{h.name||h.id}}</strong>
     <small v-if="h.name">{{h.id}}</small>
     <span class="chip-meta">可卖 {{h.available}} / 持仓 {{h.qty}} 股</span>
     <span v-if="h.floatingFen!=null" :class="['chip-pnl',pnlTone(h.floatingFen)]">{{signedMoneyComma(h.floatingFen)}}</span>
    </button>
   </div>
  </section>

  <form class="trade-form" data-test="order-form" @submit.prevent="submitOrder">
   <div class="stock-field">
    <label for="order-stock-input">股票名称或代码</label>
    <input
     id="order-stock-input"
     v-model.trim="stock"
     placeholder="例如 贵州茅台 或 SH600030"
     role="combobox"
     aria-autocomplete="list"
     autocomplete="off"
     :aria-expanded="suggestOpen"
     :aria-controls="suggestOpen?'order-stock-suggestions':undefined"
     :aria-activedescendant="suggestOpen&&activeIndex>=0?'order-stock-option-'+activeIndex:undefined"
     data-test="order-stock"
     @input="onStockInput"
     @focus="onStockFocus"
     @blur="closeSuggestions"
     @keydown="stockKey"
    >
    <ul v-if="suggestOpen" id="order-stock-suggestions" class="stock-suggestions" role="listbox" aria-label="股票联想" data-test="order-stock-suggestions">
     <li v-for="(item,index) in suggestions" :key="item.instrumentId" role="presentation">
      <button :id="'order-stock-option-'+index" type="button" role="option" tabindex="-1" :aria-selected="index===activeIndex" @mousedown.prevent @click="pickStock(item)"><strong>{{item.displayName}}</strong><span> · {{item.instrumentId}}</span></button>
     </li>
    </ul>
    <span v-if="resolvedName&&instrumentValid" class="hint picked-stock" data-test="order-stock-name">已选 {{resolvedName}}（{{normalized}}）</span>
   </div>

   <div class="price-field">
    <label for="order-limit-input">委托限价（元）</label>
    <div class="price-row">
     <button type="button" class="step-btn" :disabled="submitting" aria-label="价格降低 0.01 元" data-test="order-limit-dec" @click="adjustLimit(-1)">−0.01</button>
     <input id="order-limit-input" inputmode="decimal" v-model.trim="limit" data-test="order-limit" placeholder="例如 10.50" @input="limitTouched=true">
     <button type="button" class="step-btn" :disabled="submitting" aria-label="价格提高 0.01 元" data-test="order-limit-inc" @click="adjustLimit(1)">+0.01</button>
     <button v-if="latestCloseText" type="button" class="latest-btn" :disabled="submitting" data-test="order-limit-latest" @click="useLatestClose">最新价 {{latestCloseText}}</button>
     <button v-if="instrumentValid" type="button" class="step-btn" :disabled="submitting||quoteLoading" data-test="order-refresh-quote" @click="refreshCurrentQuote">{{quoteLoading?'刷新中…':'刷新报价'}}</button>
    </div>
   </div>

   <div v-if="strategyDraftBlockMsg" role="alert" class="strategy-block-banner" data-test="order-strategy-blocked">
    <strong>当前策略信号不可提交：</strong>{{strategyDraftBlockMsg}}
    <button type="button" class="mini-clear-btn" @click="clearDraft">切换为普通委托</button>
   </div>
   <div v-else-if="priceGapInfo" class="price-gap-banner" role="status" data-test="order-price-gap">
    <span>信号参考价 <strong>{{money(priceGapInfo.signalFen)}} 元</strong><template v-if="priceGapInfo.signalDate">（{{priceGapInfo.signalDate}}）</template></span>
    <span>→</span>
    <span>最新有效价 <strong>{{money(priceGapInfo.latestFen)}} 元</strong><template v-if="priceGapInfo.latestDate">（{{priceGapInfo.latestDate}}<template v-if="latestQuoteProvider"> · {{latestQuoteProvider}}</template>）</template></span>
    <span :class="['gap-chip',pnlTone(priceGapInfo.gapFen)]">价差 {{priceGapInfo.gapFen>0?'+':''}}{{money(priceGapInfo.gapFen)}} 元（{{priceGapInfo.gapPct}}%）</span>
   </div>
   <p v-if="strategyDraftMeta&&(strategyDraftMeta.expiresAfterDate||strategyDraftMeta.existingOrderId)" class="hint" data-test="order-strategy-meta">
    <template v-if="strategyDraftMeta.expiresAfterDate">信号有效截止日：{{strategyDraftMeta.expiresAfterDate}} 开盘前（上海时间）</template>
    <template v-if="strategyDraftMeta.expiresAfterDate&&strategyDraftMeta.existingOrderId"> · </template>
    <template v-if="strategyDraftMeta.existingOrderId">已关联委托号：{{strategyDraftMeta.existingOrderId.slice(0,8)}}…</template>
   </p>

   <div v-if="linkedPredictionId" class="pred-link-banner" data-test="order-prediction-link">
    <div class="pred-link-row">
     <span>已关联预测 <strong>{{linkedPredictionId.slice(0,8)}}…</strong><template v-if="linkedOriginDate"> · 原点 {{linkedOriginDate}}</template>（成交后自动带入预测复盘；撤单或未成交仍保留在委托记录）</span>
     <button type="button" class="mini-clear-btn" @click="linkedPredictionId='';linkedOriginDate='';predictionReason=''">取消关联</button>
    </div>
    <label for="order-pred-reason">关联理由（可选，最多 200 字）</label>
    <input id="order-pred-reason" v-model="predictionReason" type="text" maxlength="200" placeholder="例如：依据五日预测尝试小仓位模拟验证" data-test="order-prediction-reason">
   </div>

   <div class="qty-field">
    <label for="order-qty-input">委托数量（股）</label>
    <input id="order-qty-input" ref="qtyInputRef" inputmode="numeric" v-model.trim="qty" data-test="order-qty" :placeholder="side===1?(starBoard?'科创板 200 起，1 股递增':'买入 100 的整数倍'):'可卖任意正整数'">
   </div>

   <div v-if="instrumentValid" class="stock-snapshot" data-test="order-stock-snapshot">
    <div><span class="k">股票</span><strong>{{resolvedName?`${resolvedName}（${normalized}）`:normalized}}</strong></div>
    <div><span class="k">最新收盘价 / 日期</span><strong>{{quoteLoading?'读取中…':(latestCloseText?`${latestCloseText} 元`:'暂无可用价')}}</strong><small v-if="latestCloseDate"> {{latestCloseDate}} · {{quoteFreshnessText}}</small></div>
    <div><span class="k">持仓 / 可卖 / 冻结</span><strong>{{heldQty}} / {{availableSellQty}} / {{frozenSellQty}} 股</strong></div>
    <div><span class="k">平均成本</span><strong>{{avgCostFen!=null?moneyComma(avgCostFen)+' 元':'—'}}</strong></div>
    <div><span class="k">浮动盈亏</span><strong :class="pnlTone(holdingEntry?.floatingFen)">{{holdingEntry?.floatingFen!=null?signedMoneyComma(holdingEntry.floatingFen)+' 元':'—'}}</strong></div>
    <div><span class="k">可用资金</span><strong>{{availableCashFen==null?'未设置':moneyComma(availableCashFen)+' 元'}}</strong></div>
   </div>

   <p v-if="quoteWarning" role="status" class="quote-warning" data-test="order-quote-warning">{{quoteWarning}}</p>

   <p v-if="instrumentValid&&side===1" class="hint" data-test="order-available">
    <template v-if="availableCashFen==null">当前账号未设置初始资金：可看持仓与卖出，但无法计算可用资金与快捷比例。</template>
    <template v-else>可用资金 {{money(availableCashFen)}} 元（已扣除未完成买入委托冻结 {{money(frozenCashFen)}} 元）；该股模拟持仓 {{heldQty}} 股。</template>
   </p>
   <p v-else-if="instrumentValid&&side===-1" class="hint" data-test="order-available">可用数量 {{availableSellQty}} 股（模拟持仓 {{heldQty}} 股<template v-if="frozenSellQty>0">，未完成卖出委托冻结 {{frozenSellQty}} 股</template>）。</p>

   <div v-if="instrumentValid" class="ratio-row" role="group" aria-label="快捷比例（只填表不提交）" data-test="order-ratios">
    <span class="ratio-label">快捷仓位</span>
    <button v-for="r in RATIOS" :key="r.key" type="button" :disabled="ratioDisabled(r)" :title="'按'+r.label+'填入数量，不提交委托'" :data-test="'order-ratio-'+r.key" @click="applyRatio(r)">{{r.label}}</button>
    <span class="hint" data-test="order-ratio-max">{{ratioMaxText}}</span>
   </div>
   <p v-if="ratioNote" role="status" class="hint ratio-note" data-test="order-ratio-note">{{ratioNote}}</p>

   <section v-if="pendingSells.length" class="sell-notice" data-test="pending-sells" role="status">
    <strong>{{orderStockLabel(normalized)}} · 已有 {{pendingSells.length}} 笔未完成卖出委托</strong>
    <p>已冻结 {{frozenSellQty}} 股，{{availableSellQty===0?'暂无可卖股份，无需重复提交。':'剩余可卖 '+availableSellQty+' 股。'}}</p>
    <div v-for="o in pendingSells" :key="o.orderId">
     <b>{{STATUS_LABEL[o.status]}} · {{o.qty}} 股 · 限价 {{money(o.limitPriceFen)}} 元</b>
     <p>{{o.targetDate?'目标交易日 '+o.targetDate+' · ':''}}{{o.reason||'等待交易日历确认'}}</p>
     <details><summary>查看委托</summary>
      <p>委托号 {{o.orderId}}</p><p>提交日 {{o.submittedDate}} · 撤单截止 {{cutoffLabel(o)}}</p>
     </details>
     <button v-if="canCancel(o)" type="button" class="link-button" :disabled="!!cancellingId||submitting" @click="cancelOrder(o)">撤销委托</button>
    </div>
   </section>
   <p v-if="side===-1&&ordersError" role="alert">{{ordersError}} <button type="button" :disabled="loading" @click="loadOrders">刷新委托</button></p>
   <p v-else-if="side===-1&&availableSellQty>0&&qtyNumber>availableSellQty" role="alert">委托数量超过可卖数量，请调整至 {{availableSellQty}} 股以内。</p>
   <section v-if="preview&&!sellBlocked" class="preview-card" :class="side===1?'is-buy':'is-sell'" data-test="order-preview-card">
    <h4>{{side===1?'预计买入冻结明细':'预计卖出明细'}}</h4>
    <dl class="preview-grid">
     <div><dt>{{side===1?'买入数量':'卖出数量'}}</dt><dd>{{preview.qty}} 股</dd></div>
     <div><dt>委托价格</dt><dd>{{moneyComma(preview.priceFen)}} 元</dd></div>
     <div><dt>预计成交金额</dt><dd>{{moneyComma(preview.amountFen)}} 元</dd></div>
     <template v-if="side===-1">
      <div><dt>对应持仓成本</dt><dd>{{preview.allocatedCostFen!=null?moneyComma(preview.allocatedCostFen)+' 元':'—'}}</dd></div>
      <div><dt>预计交易费用</dt><dd>{{moneyComma(preview.feeFen)}} 元 <small>（佣金 {{money(preview.commissionFen)}} / 印花 {{money(preview.stampFen)}} / 过户 {{money(preview.transferFen)}}）</small></dd></div>
      <div><dt>预计到账金额</dt><dd>{{moneyComma(preview.settlementFen)}} 元</dd></div>
      <div><dt>预计实现盈亏</dt><dd :class="pnlTone(preview.realizedPnlFen)"><strong>{{preview.realizedPnlFen!=null?signedMoneyComma(preview.realizedPnlFen)+' 元':'—'}}</strong></dd></div>
      <div><dt>预计收益率</dt><dd :class="pnlTone(preview.returnPercent)"><strong>{{preview.returnPercent!=null?(preview.returnPercent>0?'+':'')+preview.returnPercent.toFixed(2)+'%':'—'}}</strong></dd></div>
     </template>
     <template v-else>
      <div><dt>预计费用上限</dt><dd>{{moneyComma(preview.feeFen)}} 元 <small>（佣金 {{money(preview.commissionFen)}} / 过户 {{money(preview.transferFen)}}）</small></dd></div>
      <div><dt>预计冻结总额</dt><dd><strong>{{moneyComma(preview.settlementFen)}} 元</strong></dd></div>
      <div><dt>冻结后可用资金</dt><dd :class="preview.cashAfterFen!=null&&preview.cashAfterFen<0?'tone-fall':''">{{preview.cashAfterFen!=null?moneyComma(preview.cashAfterFen)+' 元':'—'}}</dd></div>
     </template>
    </dl>
    <p class="preview-note" data-test="order-estimate">{{estimate}}。以上按委托价格估算，实际结果以模拟成交为准。</p>
   </section>

   <div class="submit-bar">
    <button type="submit" :class="['submit-btn',side===1?'buy':'sell']" :disabled="submitting||strategyDraftLoading||strategyQuoteBlocked||sellBlocked" data-test="order-submit">{{submitting?'正在提交…':(side===1?'确认买入':'确认卖出')}}</button>
    <button v-if="dirty" type="button" class="link-button" :disabled="submitting" data-test="order-clear-draft" @click="clearDraft">清空草稿</button>
   </div>
  </form>

  <p v-if="dirty" role="status" class="hint draft-hint" data-test="order-draft-hint"><template v-if="pendingSells.length&&availableSellQty===0">原卖出委托仍在处理中。当前输入不会重复提交，清空草稿不会撤销原委托。</template><template v-else>委托草稿尚未提交（不会自动提交）；离开或刷新前会提醒。</template></p>
  <p class="hint fee-summary">佣金 0.025%（最低5元）· 卖出印花 0.05% · 过户 0.001% <span class="fee-detail-wrap"><InfoTip label="模拟费用与冻结规则">
   <p>委托费用按固定模拟费率在服务端计算：佣金万分之 2.5（最低 5 元）、卖出印花税万分之 5、过户费万分之 0.1；买入提交时冻结限价金额与费用上限，卖出冻结可卖股数。冻结资金仍属于账户资产，已计入上方总资产且不重复计入。</p>
  </InfoTip><span>详情</span></span></p>
  <p v-if="msg" role="alert" class="order-msg" data-test="order-message">{{msg}}</p>
 </template>

 <template v-if="showOrdersList">
  <div class="order-list-head">
   <h3>{{section==='active'?'当前未完成委托':section==='history'?'历史委托记录':'委托记录'}}（{{visibleOrders.length}}）</h3>
   <div class="order-actions">
    <button v-if="section==='all'||section==='active'" type="button" :disabled="settling||loading" @click="checkDue" data-test="order-settle">{{settling?'正在检查到期委托…':'检查到期委托'}}</button>
    <button type="button" :disabled="loading" @click="loadOrders" data-test="order-reload">刷新委托列表</button>
   </div>
  </div>
  <p v-if="msg&&!showTrade" role="alert" class="order-msg" data-test="order-message">{{msg}}</p>
  <p v-if="ordersError" role="alert" class="warning" data-test="order-error">{{ordersError}} <button type="button" :disabled="loading" @click="loadOrders" data-test="order-retry">重试读取委托</button></p>
  <p v-else-if="loaded&&!visibleOrders.length" class="hint" data-test="order-empty">{{section==='active'?'当前没有待处理或待核对的模拟委托。':section==='history'?'还没有已成交、已撤销或已失效的历史委托。':'还没有模拟委托。买入委托需先设置初始资金；提交后可在本列表查看待处理、已成交、已撤销、已失效与待核对状态及原因。'}}</p>
  <ol v-if="visibleOrders.length" class="order-list" data-test="order-list">
   <li v-for="o in visibleOrders" :key="o.orderId" :class="['order-item',o.status]" data-test="order-item">
    <div class="order-head">
     <span class="badge" data-test="order-status">{{STATUS_LABEL[o.status]}}</span>
     <strong :class="o.side===1?'tone-rise':'tone-fall'">{{o.side===1?'买入':'卖出'}}</strong>
     <strong> {{orderStockLabel(o.instrumentId)}}</strong> · {{o.qty}} 股 · 限价 {{money(o.limitPriceFen)}} 元
    </div>
    <div class="order-meta" data-test="order-meta">提交日 {{o.submittedDate}} · 目标交易日 {{o.targetDate??'待交易日历确认'}} · {{freezeText(o)}}</div>
    <div v-if="o.convertedToIntradayAt" class="order-converted-tag" data-test="order-converted-tag">已于 {{formatTimestamp(o.convertedToIntradayAt)}} 由次日开盘委托转为盘中{{o.side===1?'买入':'卖出'}}（沿用原委托号与冻结）</div>
    <div v-if="o.predictionId" class="order-pred-tag" data-test="order-prediction-tag">
     <span>关联预测 {{o.predictionId.slice(0,8)}}…<template v-if="o.predictionOriginDate">（原点 {{o.predictionOriginDate}}）</template></span>
     <a v-if="o.status==='FILLED'" :href="'/simulation?tab=review&predictionId='+o.predictionId">查看复盘 →</a>
    </div>
    <div v-if="o.status==='PENDING'||o.status==='NEEDS_REVIEW'" class="order-deadline" data-test="order-deadline">撤单截止 {{cutoffLabel(o)}} · {{cancelState(o)}} · 下次核对：{{intradayOrder(o)?(o.side===1?'盘中继续检查卖一报价':'盘中继续检查买一报价'):o.targetDate?'目标日 09:30 后检查到期委托':'交易日历确认后刷新/检查'}}</div>
    <p class="order-reason" data-test="order-reason">{{o.reason}}</p>
    <p v-if="o.status==='FILLED'" class="order-filled" data-test="order-filled">成交流水 #{{o.filledTradeSeq}} · 成交价 {{money(o.filledPriceFen)}} 元 · 费用 {{money(o.filledFeeFen)}} 元 · 成交时间 {{formatTimestamp(o.filledAt)}}</p>
    <div class="order-foot">
     <span class="order-id">委托号 {{o.orderId}}</span>
     <div class="order-foot-actions">
      <button v-if="canConvert(o)" type="button" class="convert-btn" :disabled="convertingId===o.orderId||cancellingId===o.orderId" @click="requestConvert(o)" data-test="order-convert-intraday">{{convertingId===o.orderId?'正在转换…':'转为盘中委托'}}</button>
      <span v-else-if="(o.status==='PENDING'||o.status==='NEEDS_REVIEW')&&!intradayOrder(o)&&convertIneligibleReason(o)" class="convert-reason" data-test="order-convert-reason">{{convertIneligibleReason(o)}}</span>
      <button v-if="canCancel(o)" type="button" :disabled="cancellingId===o.orderId||convertingId===o.orderId" @click="cancelOrder(o)" data-test="order-cancel">{{cancellingId===o.orderId?'正在撤销…':'撤销'}}</button>
      <span v-else-if="o.status==='PENDING'||o.status==='NEEDS_REVIEW'" class="cutoff-note" data-test="order-cutoff-note">已过截止，等待结算</span>
     </div>
    </div>
   </li>
  </ol>
  <div v-if="confirmConvertOrder" class="convert-backdrop" role="dialog" aria-modal="true" aria-labelledby="convert-dialog-title" data-test="convert-dialog">
   <div class="convert-modal">
    <h4 id="convert-dialog-title">确认转为盘中{{confirmConvertOrder.side===1?'买入':'卖出'}}委托</h4>
    <p class="hint">转换保留原委托号与冻结预占，仅切换撮合方式，不会生成新委托。</p>
    <dl class="convert-details">
     <div><dt>原委托号</dt><dd class="mono">{{confirmConvertOrder.orderId}}</dd></div>
     <div><dt>股票</dt><dd>{{orderStockLabel(confirmConvertOrder.instrumentId)}}</dd></div>
     <div><dt>方向与数量</dt><dd>{{confirmConvertOrder.side===1?'买入':'卖出'}} {{confirmConvertOrder.qty}} 股</dd></div>
     <div><dt>委托限价</dt><dd>{{money(confirmConvertOrder.limitPriceFen)}} 元</dd></div>
     <div><dt>当前冻结</dt><dd>{{freezeText(confirmConvertOrder)}}</dd></div>
     <div><dt>转换后规则</dt><dd>{{confirmConvertOrder.side===1?'按转换后的新鲜卖一价核对（卖一 ≤ 限价且足量整笔成交）':'按转换后的新鲜买一价核对（买一 ≥ 限价且足量整笔成交）'}}；当日收盘未成交自动失效并释放冻结。</dd></div>
    </dl>
    <div class="convert-actions">
     <button type="button" :disabled="!!convertingId" data-test="convert-cancel" @click="closeConvertDialog">取消</button>
     <button type="button" class="primary" :disabled="!!convertingId" data-test="convert-confirm" @click="confirmConvert">{{convertingId?'正在转换…':'确认转换'}}</button>
    </div>
   </div>
  </div>
 </template>
</section>
</template>

<style scoped>
.order-center{margin:12px 0;display:flex;flex-direction:column;gap:10px}
.order-center h3{font-size:1.05em;margin:0}
.order-title{display:flex;align-items:center;gap:4px;flex-wrap:wrap}
.order-summary,.fee-summary{display:flex;align-items:center;gap:4px 6px;flex-wrap:wrap;margin:0}
.fee-detail-wrap{display:inline-flex;align-items:center;gap:4px;white-space:nowrap}
.side-toggle{display:grid;grid-template-columns:1fr 1fr;gap:10px;max-width:460px}
.side-btn{min-height:44px;border-radius:10px;border:1.5px solid var(--border,#cbd5e1);background:var(--surface);color:var(--ink);font:inherit;font-size:15px;font-weight:700;cursor:pointer}
.side-btn.buy.active{border-color:var(--rise-color,#d93025);background:var(--rise-bg,color-mix(in srgb,#d93025 10%,var(--surface)));color:var(--rise-color,#d93025)}
.side-btn.sell.active{border-color:var(--fall-color,#188038);background:var(--fall-bg,color-mix(in srgb,#188038 10%,var(--surface)));color:var(--fall-color,#188038)}
.holding-picker{padding:10px 12px;border:1px solid var(--border,#e2e8f0);border-radius:10px;background:var(--canvas);display:flex;flex-direction:column;gap:8px}
.picker-head{display:flex;justify-content:space-between;flex-wrap:wrap;gap:6px 12px;font-size:13px}
.empty-sell{margin:0}
.holding-chips{display:flex;flex-wrap:wrap;gap:8px}
.holding-chip{display:flex;flex-direction:column;align-items:flex-start;gap:2px;padding:8px 11px;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer;font:inherit;font-size:12.5px;min-width:148px}
.holding-chip.selected{border-color:var(--fall-color,#188038);background:var(--fall-bg,color-mix(in srgb,#188038 8%,var(--surface)))}
.holding-chip small,.chip-meta{color:var(--muted);font-size:11.5px;font-variant-numeric:tabular-nums}
.chip-pnl{font-size:12px;font-weight:600;font-variant-numeric:tabular-nums}
.trade-form{display:grid;gap:12px;padding:14px;border:1px solid var(--border,#e2e8f0);border-radius:12px;background:light-dark(#fff,#172231)}
.stock-field,.price-field,.qty-field{position:relative;display:flex;flex-direction:column;gap:5px;max-width:520px}
.trade-form label{font-size:13.5px;font-weight:600;color:var(--ink)}
.trade-form input{min-height:42px;padding:6px 10px;border-radius:8px;border:1px solid var(--border,#94a3b8);background:var(--surface);color:var(--ink);font:inherit;font-variant-numeric:tabular-nums;width:100%;max-width:280px}
.stock-field input{max-width:360px}
.price-row{display:flex;flex-wrap:wrap;align-items:center;gap:6px}
.price-row input{width:150px;max-width:150px}
.step-btn,.latest-btn{min-height:42px;padding:0 11px;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit;font-size:13px;cursor:pointer;white-space:nowrap}
.latest-btn{color:var(--accent);font-weight:600}
.stock-snapshot{display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:8px 14px;padding:10px 12px;border-radius:10px;background:var(--canvas);border:1px solid var(--border,#e2e8f0);font-variant-numeric:tabular-nums}
.stock-snapshot .k{display:block;font-size:11.5px;color:var(--muted)}
.stock-snapshot strong{font-size:13.5px;color:var(--ink)}
.stock-snapshot small{display:block;font-size:11px;color:var(--muted)}
.quote-warning{margin:0;padding:8px 10px;border-radius:8px;border-left:3px solid #d97706;background:light-dark(#fff8eb,#2a2414);color:light-dark(#8a4b00,#fcd34d);font-size:12.5px}
.strategy-block-banner{display:flex;flex-wrap:wrap;align-items:center;gap:6px 10px;padding:10px 12px;border-radius:10px;border:1px solid light-dark(#dc2626,#7f1d1d);background:light-dark(#fef2f2,#2c1618);color:light-dark(#991b1b,#fca5a5);font-size:13px;line-height:1.5}
.price-gap-banner{display:flex;flex-wrap:wrap;align-items:center;gap:4px 8px;padding:8px 12px;border-radius:10px;border:1px solid var(--border,#cbd5e1);background:var(--canvas);font-size:12.5px;font-variant-numeric:tabular-nums}
.gap-chip{padding:1px 7px;border-radius:999px;font-weight:600;background:var(--surface)}
.pred-link-banner{display:grid;gap:6px;padding:10px 12px;border-radius:10px;border:1px solid color-mix(in srgb,var(--accent,#315ed0) 35%,var(--border,#cbd5e1));background:color-mix(in srgb,var(--accent,#315ed0) 8%,var(--surface,#fff));font-size:12.5px;line-height:1.5}
.pred-link-row{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 10px}
.mini-clear-btn{min-height:28px;padding:2px 9px;border:1px solid var(--border,#cbd5e1);border-radius:6px;background:var(--surface,#fff);color:var(--ink,#17253d);font:inherit;font-size:12px;cursor:pointer}
.order-pred-tag{display:flex;flex-wrap:wrap;align-items:center;gap:4px 10px;margin:2px 0;font-size:12px;color:var(--accent,#315ed0)}
.ratio-row{display:flex;flex-wrap:wrap;gap:6px 8px;align-items:center;font-size:13px}
.ratio-label{font-weight:600}
.ratio-row button{min-height:38px;padding:4px 12px;border-radius:8px;border:1px solid var(--border,#94a3b8);background:var(--surface);color:var(--ink);cursor:pointer;font:inherit}
.ratio-row button:disabled{opacity:.45;cursor:not-allowed}
.ratio-note,.draft-hint{margin:0}
.draft-hint{color:light-dark(#b45309,#fbbf24)}
.preview-card{padding:12px 14px;border-radius:10px;border:1px solid var(--border,#cbd5e1);background:var(--canvas);font-variant-numeric:tabular-nums}
.preview-card.is-sell{border-inline-start:3px solid var(--fall-color,#188038)}
.preview-card.is-buy{border-inline-start:3px solid var(--rise-color,#d93025)}
.preview-card h4{margin:0 0 8px;font-size:13.5px;color:var(--ink)}
.preview-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(175px,1fr));gap:6px 14px;margin:0}
.preview-grid dt{font-size:11.5px;color:var(--muted)}
.preview-grid dd{margin:2px 0 0;font-size:13.5px;color:var(--ink)}
.preview-grid small{font-size:11px;color:var(--muted)}
.preview-note{margin:8px 0 0;font-size:12px;color:var(--muted);line-height:1.55}
.sell-notice{padding:14px;border:1px solid var(--accent);border-radius:10px;background:color-mix(in srgb,var(--accent) 6%,var(--surface));overflow-wrap:anywhere}
.sell-notice p{margin:5px 0}
.sell-notice summary{cursor:pointer;color:var(--accent);padding:6px 0}
.sell-notice>div+div{margin-top:10px;border-top:1px solid var(--accent);padding-top:10px}
.submit-bar{display:flex;flex-wrap:wrap;align-items:center;gap:10px}
.submit-btn{min-height:44px;min-width:168px;padding:8px 22px;border:0;border-radius:9px;color:#fff;font:inherit;font-size:15px;font-weight:700;cursor:pointer}
.submit-btn.buy{background:light-dark(var(--rise-color,#d93025),#b42318)}
.submit-btn.sell{background:light-dark(var(--fall-color,#188038),#156d45)}
.submit-btn:disabled{opacity:.55;cursor:not-allowed}
.link-button{min-height:38px;padding:4px 12px;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:transparent;color:var(--muted);font:inherit;cursor:pointer}
.tone-rise{color:var(--rise-color,#d93025)!important}
.tone-fall{color:var(--fall-color,#188038)!important}
.tone-flat{color:var(--muted)!important}
.order-list-head{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px;margin-top:4px}
.order-actions,.order-foot{display:flex;flex-wrap:wrap;gap:8px;align-items:center;justify-content:space-between}
.order-actions button,.order-foot button{min-height:36px;padding:4px 12px;border-radius:7px;border:1px solid var(--border,#94a3b8);background:var(--surface);color:var(--ink);font:inherit;font-size:13px;cursor:pointer}
.hint{color:light-dark(#64748b,#94a3b8);font-size:12.5px;line-height:1.55;margin:0}
.warning{color:light-dark(#b45309,#fbbf24);margin:0}
.order-msg{margin:0;line-height:1.6;color:light-dark(#1e3a5f,#bfdbfe);font-size:13px}
.order-list{list-style:none;padding:0;margin:0;display:grid;gap:8px}
.order-item{padding:10px 12px;border:1px solid var(--border,#e2e8f0);border-radius:9px;background:light-dark(#fff,#172231);line-height:1.65}
.order-head{font-variant-numeric:tabular-nums}
.order-meta,.order-deadline{font-size:12.5px;color:light-dark(#64748b,#94a3b8)}
.cutoff-note{font-size:12.5px;color:light-dark(#b45309,#fbbf24)}
.order-reason{margin:3px 0;font-size:13px}
.order-filled{margin:3px 0;font-size:12.5px;color:light-dark(#166534,#86efac)}
.order-id{font-size:11.5px;color:light-dark(#64748b,#94a3b8);word-break:break-all}
.order-foot-actions{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.order-converted-tag{font-size:12px;color:light-dark(#1d4ed8,#93c5fd);margin:2px 0}
.convert-btn{border-color:var(--accent,#2563eb)!important;color:var(--accent,#2563eb)!important;font-weight:600}
.convert-reason{font-size:12px;color:light-dark(#64748b,#94a3b8)}
.convert-backdrop{position:fixed;inset:0;z-index:1200;display:flex;align-items:center;justify-content:center;padding:16px;background:rgba(15,23,42,.48)}
.convert-modal{width:min(520px,100%);background:light-dark(#fff,#172231);color:var(--ink);border:1px solid var(--border,#cbd5e1);border-radius:12px;padding:18px 20px;box-shadow:0 20px 48px rgba(15,23,42,.28);display:flex;flex-direction:column;gap:12px}
.convert-modal h4{margin:0;font-size:1.05em}
.convert-details{margin:0;display:grid;gap:8px;font-size:13px}
.convert-details>div{display:grid;grid-template-columns:88px minmax(0,1fr);gap:8px;align-items:start}
.convert-details dt{color:var(--muted)}
.convert-details dd{margin:0;overflow-wrap:anywhere}
.convert-details .mono{font-family:ui-monospace,monospace;font-size:12px}
.convert-actions{display:flex;justify-content:flex-end;gap:10px;margin-top:4px}
.convert-actions button{min-height:40px;padding:6px 16px;border-radius:8px;border:1px solid var(--border,#cbd5e1);background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.convert-actions button.primary{background:var(--action-bg,var(--accent,#2563eb));border-color:transparent;color:#fff;font-weight:600}
.badge{display:inline-block;padding:1px 8px;border-radius:999px;font-size:12px;margin-right:4px;background:light-dark(#eef2f7,#223041);color:light-dark(#1e293b,#e2e8f0)}
.order-item.FILLED .badge{background:light-dark(#e6f6ec,#1c3a2a);color:light-dark(#166534,#86efac)}
.order-item.CANCELLED .badge{background:light-dark(#f1f5f9,#2a3340);color:light-dark(#475569,#cbd5e1)}
.order-item.EXPIRED .badge{background:light-dark(#fff4e5,#3a2c18);color:light-dark(#92400e,#fcd34d)}
.order-item.NEEDS_REVIEW .badge{background:light-dark(#fdecec,#3d1f22);color:light-dark(#991b1b,#fca5a5)}
.stock-suggestions{position:absolute;inset-inline:0;top:calc(100% + 2px);z-index:10;margin:0;padding:4px;list-style:none;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:light-dark(#fff,#172231);box-shadow:0 6px 16px rgba(35,60,110,.14);max-height:min(16rem,45vh);overflow:auto;max-width:360px}
.stock-suggestions button{display:block;width:100%;min-height:42px;border:0;border-radius:5px;background:transparent;color:inherit;font:inherit;text-align:left;padding:8px;cursor:pointer}
.stock-suggestions button:hover,.stock-suggestions button[aria-selected="true"]{background:light-dark(#edf3fe,#22334b)}
.stock-suggestions span{font-size:12px;color:var(--muted)}
.picked-stock{margin:0}
@media(max-width:600px){
 .side-toggle{max-width:none}
 .holding-chip{flex:1 1 calc(50% - 4px);min-width:128px}
 .trade-form input,.stock-field input{max-width:none}
 .price-row input{flex:1;min-width:100px;max-width:none}
 .ratio-row button{flex:1 1 auto}
 .submit-btn{width:100%}
}
</style>
