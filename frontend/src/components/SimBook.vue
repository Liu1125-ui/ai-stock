<script setup lang="ts">
import {ApiError} from '../api/auth'
import {ref,computed,nextTick,onMounted,watch} from 'vue'
import {book,type Trade} from './userTools'
import {cashAfter,nextOpen,parseYuanToCents,simulationOverview,simulationCsv,tradeRuleError} from './simulationReview'
import {calculateFee} from './simulationFee'
import {buildSimulationAnalytics,closedPositionRecords,sellPnlBySeq,sellStats} from './simulationAnalytics'
import {fetchStockNames,formatStockName} from './stockNames'
import {availableSellQuantity} from './simulationOrderDraft'
import {daily,summaries,type Summary} from '../api/market'
import {
 getSimulationAccount,
 getSimulationTrades,
 addSimulationTrades,
 updateSimulationAccount,
 voidSimulationTrade,
 resetSimulationLedger,
 getSimulationArchives,
 getSimulationArchive,
 preflightSimulationImport,
 importSimulationTrades,
 getSimulationImportOperation,
 getSimulationMarketHistory,
 type SimulationAccount,
 type SimulationArchiveSummary,
 type SimulationArchiveDetail,
 type SimulationImportPreview,
 type SimulationMarketHistory,
 type SimulationOrder,
} from '../api/simulation'
import SimulationOrderCenter,{type OrderPrefill} from './SimulationOrderCenter.vue'

type BookTab='overview'|'trade'|'holdings'|'active-orders'|'trades'|'history-orders'|'analytics'
type HoldingSort='default'|'pnl'|'return'|'value'

const emitDraft=defineEmits<{(e:'orderSubmitted'):void}>()
const props=defineProps<{owner:string;initialOpen?:boolean;initialInstrument?:string;initialPrediction?:string;initialStrategyId?:string;initialSignalId?:string;initialSide?:1|-1;initialQty?:string}>()
const key='simulation:'+props.owner
const rows=ref<Trade[]>([]),account=ref<SimulationAccount|null>(null),orders=ref<SimulationOrder[]>([])
const orderCenterRef=ref<InstanceType<typeof SimulationOrderCenter>|null>(null)
const pendingPrefill=ref<OrderPrefill|null>(
 props.initialInstrument&&/^(SH|SZ)[0-9]{6}$/i.test(props.initialInstrument)
  ?{
    instrumentId:props.initialInstrument.toUpperCase(),
    side:props.initialSide??1,
    qty:props.initialQty||undefined,
    predictionId:props.initialPrediction||undefined,
    strategyId:props.initialStrategyId||undefined,
    strategySignalId:props.initialSignalId||undefined,
   }
  :null
)
const activeTab=ref<BookTab>('overview')
const stockNames=ref<Map<string,string>>(new Map())

const holdingSort=ref<HoldingSort>('default')
const tradeFilterStock=ref('')
const tradeFilterSide=ref<'all'|'buy'|'sell'>('all')
const tradeFilterFrom=ref('')
const tradeFilterTo=ref('')
const tradeFilterPnl=ref<'all'|'win'|'loss'>('all')

const frozenSellByStock=computed(()=>{
 const map:Record<string,number>={}
 for(const o of orders.value){
  if((o.status==='PENDING'||o.status==='NEEDS_REVIEW')&&o.side<0){
   map[o.instrumentId]=(map[o.instrumentId]??0)+o.qty
  }
 }
 return map
})
const activeOrderCount=computed(()=>orders.value.filter(o=>o.status==='PENDING'||o.status==='NEEDS_REVIEW').length)
const historyOrderCount=computed(()=>orders.value.length-activeOrderCount.value)

const id=ref(''),date=ref(''),qty=ref(''),price=ref(''),fee=ref('0'),side=ref(1),note=ref(''),msg=ref('')
const referenceOffer=ref<{date:string;open:string}|null>(null)
const feeCommission=ref('2.5'),feeMinimum=ref('5'),feeStamp=ref('5'),feeTransfer=ref('0.1'),feeHint=ref('')
const quotes=ref<Record<string,Summary>>({})
const legacy=ref<Trade[]>([]),loaded=ref(false),saving=ref(false),accountSaving=ref(false),quotesLoading=ref(false),voiding=ref(false),resetting=ref(false),importing=ref(false)
const archives=ref<SimulationArchiveSummary[]>([]),archiveDetail=ref<SimulationArchiveDetail|null>(null),archivesError=ref('')
const importCsv=ref(''),importFileName=ref(''),importPreview=ref<SimulationImportPreview|null>(null)
const history=ref<SimulationMarketHistory|null>(null),analyticsLoading=ref(false),analyticsError=ref('')
const accountInput=ref('')

try{
 const data=JSON.parse(sessionStorage.getItem(key)||'[]')
 if(Array.isArray(data)){book(data);legacy.value=data}
}catch{msg.value='无法读取本次会话的流水'}

const busy=computed(()=>saving.value||accountSaving.value||quotesLoading.value||voiding.value||resetting.value||importing.value)
const writeBusy=computed(()=>saving.value||accountSaving.value||voiding.value||resetting.value||importing.value)
const activeRows=computed(()=>rows.value.filter(r=>!r.voided))
const positions=computed(()=>book(activeRows.value))
const hasHoldings=computed(()=>Object.values(positions.value).some(p=>p.qty>0))
const lastEffectiveSeq=computed(()=>{const active=activeRows.value;return active.length?active[active.length-1]!.seq??null:null})

const summary=computed(()=>{
 if(!loaded.value||!account.value)return null
 try{return simulationOverview(rows.value,account.value.initialCashFen,quotes.value,account.value.frozenCashFen??0)}catch{return null}
})
const positionRatioPercent=computed(()=>{
 const s=summary.value
 if(!s||s.totalAssetsFen==null||s.totalAssetsFen<=0||s.marketValueFen==null)return null
 return (s.marketValueFen/s.totalAssetsFen)*100
})

const enrichedHoldings=computed(()=>{
 const list=(summary.value?.holdings??[]).map(h=>{
  const frozen=frozenSellByStock.value[h.id]??0
  const available=availableSellQuantity(h.qty,frozen)
  const avgCostFen=h.qty>0?Math.round(h.cost/h.qty):null
  const returnPercent=h.floatingFen!=null&&h.cost>0?(h.floatingFen/h.cost)*100:null
  return {
   ...h,
   name:stockNames.value.get(h.id)||'',
   frozen,
   available,
   avgCostFen,
   returnPercent,
  }
 })
 if(holdingSort.value==='pnl'){
  return list.slice().sort((a,b)=>(b.floatingFen??-Infinity)-(a.floatingFen??-Infinity))
 }
 if(holdingSort.value==='return'){
  return list.slice().sort((a,b)=>(b.returnPercent??-Infinity)-(a.returnPercent??-Infinity))
 }
 if(holdingSort.value==='value'){
  return list.slice().sort((a,b)=>(b.marketValueFen??-Infinity)-(a.marketValueFen??-Infinity))
 }
 return list
})

const tradeStats=computed(()=>{
 try{return sellStats(rows.value)}
 catch{return {sellEvents:0,wins:0,losses:0,flat:0,winRatePercent:null,profitLossRatio:null,averageHoldingDays:null,maxWinFen:null,maxLossFen:null}}
})
const closedCycles=computed(()=>{
 try{return closedPositionRecords(rows.value)}catch{return []}
})
const pnlBySeq=computed(()=>{
 try{return sellPnlBySeq(rows.value)}catch{return new Map<number,number>()}
})

const filteredTrades=computed(()=>{
 const kw=tradeFilterStock.value.trim().toUpperCase()
 const from=tradeFilterFrom.value.trim()
 const to=tradeFilterTo.value.trim()
 return rows.value.filter(r=>{
  if(kw){
   const label=formatStockName(r.id,stockNames.value).toUpperCase()
   if(!label.includes(kw)&&!r.id.includes(kw))return false
  }
  if(tradeFilterSide.value==='buy'&&r.qty<=0)return false
  if(tradeFilterSide.value==='sell'&&r.qty>=0)return false
  if(from&&r.date<from)return false
  if(to&&r.date>to)return false
  if(tradeFilterPnl.value!=='all'){
   if(r.qty>=0||r.voided||r.seq==null)return false
   const pnl=pnlBySeq.value.get(r.seq)
   if(pnl==null)return false
   if(tradeFilterPnl.value==='win'&&pnl<=0)return false
   if(tradeFilterPnl.value==='loss'&&pnl>=0)return false
  }
  return true
 })
})

const analytics=computed(()=>{
 if(!history.value||!account.value)return null
 try{return buildSimulationAnalytics(rows.value,account.value.initialCashFen,history.value)}catch{return null}
})
const equitySegments=computed(()=>{
 const points=analytics.value?.equity?.points??[]
 if(!points.length)return {paths:[] as string[],dots:[] as Array<{x:number;y:number;date:string}>}
 const values=points.map(p=>p.equityFen),low=Math.min(...values),span=Math.max(...values)-low||1
 const paths:string[]=[]
 const dots:Array<{x:number;y:number;date:string}>=[]
 let current:string[]=[]
 const denom=Math.max(1,points.length-1)
 points.forEach((p,i)=>{
  const x=points.length===1?200:8+384*i/denom
  const y=92-84*(p.equityFen-low)/span
  if(p.gapBefore&&current.length){
   if(current.length>=2)paths.push(current.join(' '))
   current=[]
  }
  current.push(`${x.toFixed(2)},${y.toFixed(2)}`)
  if(p.gapBefore||points[i+1]?.gapBefore||points.length===1)dots.push({x,y,date:p.date})
 })
 if(current.length>=2)paths.push(current.join(' '))
 return {paths,dots}
})
const analyticsStatusText=computed(()=>{
 const value=analytics.value
 if(!value?.equity)return ''
 const parts=[`权益评价区间：${value.equity.startDate} 至 ${value.equity.endDate}，${value.equity.points.length} 个可用估值日`]
 if(value.equity.skippedDates>0)parts.push(`有 ${value.equity.skippedDates} 个候选日期因持仓缺少可用 RAW 收盘价未计入，未补值`)
 if(value.benchmark.source==='CSI_300')parts.push('基准为沪深300，按同区间收盘价计算')
 else if(value.benchmark.source==='SAME_STOCK_BUY_AND_HOLD')parts.push(value.benchmark.reason)
 else parts.push('基准不可用：'+value.benchmark.reason)
 return parts.join('；')
})
const curve=computed(()=>activeRows.value.map((r,i)=>({seq:r.seq,date:r.date,y:Object.values(book(activeRows.value.slice(0,i+1))).reduce((n,p)=>n+p.profit,0)})))
const cumulativeBySeq=computed(()=>new Map(curve.value.map(c=>[c.seq,c.y])))
const line=computed(()=>{
 const values=curve.value.map(p=>p.y),low=Math.min(0,...values),span=Math.max(0,...values)-low||1
 return values.map((v,i)=>[8+384*i/Math.max(1,values.length-1),92-84*(v-low)/span].join(',')).join(' ')
})
const valuationText=computed(()=>{
 if(!summary.value)return ''
 if(!summary.value.hasHoldings)return summary.value.closed.length?'当前没有模拟持仓；可在「交易复盘」查看已清仓品种的已实现盈亏。':'当前没有模拟持仓。'
 if(!summary.value.valuationComplete)return '估值不完整：有持仓缺少可用收盘价，浮动盈亏和总资产暂不计算。'
 const dates=[...new Set(summary.value.holdings.map(h=>h.quoteDate).filter((d):d is string=>!!d))]
 return dates.length?'行情参考日期：'+dates.join('、'):'已获取收盘价，但行情日期未知；请核对行情数据。'
})

const orderCenterSection=computed(()=>{
 if(activeTab.value==='trade')return 'trade' as const
 if(activeTab.value==='active-orders')return 'active' as const
 if(activeTab.value==='history-orders')return 'history' as const
 return 'none' as const
})

function money(n:number){return (n/100).toFixed(2)}
function moneyComma(n:number){
 const sign=n<0?'-':'',abs=Math.abs(n)
 return sign+(Math.trunc(abs/100)).toLocaleString('zh-CN')+'.'+String(abs%100).padStart(2,'0')
}
function signedMoneyComma(n:number){return (n>0?'+':'')+moneyComma(n)}
function pnlTone(value:number|null|undefined){
 if(value==null||value===0)return 'tone-flat'
 return value>0?'tone-rise':'tone-fall'
}
function yuanInput(fen:number|null){return fen==null?'':money(fen)}
function formatTimestamp(value:string){const d=new Date(value);return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{hour12:false})}
function benchmarkLabel(value:{source:string}){return value.source==='CSI_300'?'沪深300':value.source==='SAME_STOCK_BUY_AND_HOLD'?'同股票买入持有（等权）':'不可用'}
function stockLabel(code:string){return formatStockName(code,stockNames.value)}
function clearTradeFilters(){
 tradeFilterStock.value='';tradeFilterSide.value='all';tradeFilterFrom.value='';tradeFilterTo.value='';tradeFilterPnl.value='all'
}
function quickTrade(holding:{id:string;name:string;closeFen:number|null},orderSide:1|-1){
 activeTab.value='trade'
 orderCenterRef.value?.prefill({
  instrumentId:holding.id,
  name:holding.name||undefined,
  side:orderSide,
  limit:holding.closeFen!=null?money(holding.closeFen):undefined,
 })
}

async function refreshNames(){
 const ids=new Set<string>()
 for(const r of rows.value)ids.add(r.id)
 for(const o of orders.value)ids.add(o.instrumentId)
 for(const q of Object.values(quotes.value)){
  if(q.displayNameVerified&&q.displayName&&q.displayName!==q.instrumentId){
   stockNames.value.set(q.instrumentId,q.displayName)
  }
 }
 const missing=[...ids].filter(code=>!stockNames.value.has(code))
 if(!missing.length)return
 const fetched=await fetchStockNames(missing)
 if(!fetched.size)return
 const next=new Map(stockNames.value)
 for(const [k,v] of fetched)next.set(k,v)
 stockNames.value=next
}

function invalidateAnalytics(){history.value=null;analyticsError.value=''}
async function loadAnalytics(){
 if(analyticsLoading.value)return
 if(!loaded.value||!account.value||!activeRows.value.length||account.value.initialCashFen==null){history.value=null;analyticsError.value='';return}
 analyticsLoading.value=true;analyticsError.value=''
 try{history.value=await getSimulationMarketHistory()}
 catch(e){history.value=null;analyticsError.value=(e as Error).message+' 复盘行情历史读取失败，请稍后重试。'}
 finally{analyticsLoading.value=false}
}
function isFormError(e:unknown){return e instanceof ApiError&&(e.status===400||e.status===422)}
function isDefiniteFailure(e:unknown){return isFormError(e)||(e instanceof ApiError&&e.status===503)}
function refreshMessage(e:unknown){return (e as Error).message+' 请重新读取模拟账本，核对后再操作。'}
async function loadBook(){
 if(saving.value||accountSaving.value)return
 saving.value=true
 try{
  const [accountData,data]=await Promise.all([getSimulationAccount(),getSimulationTrades()])
  book(data)
  rows.value=data;account.value=accountData;accountInput.value=yuanInput(accountData.initialCashFen);loaded.value=true;msg.value=''
  invalidateAnalytics()
  if(hasHoldings.value){
   const ok=await refreshQuotes(true)
   if(!ok)msg.value='已读取模拟账本，但最新行情读取失败，估值不完整。'
  }else quotes.value={}
  void refreshNames()
 }catch{
  account.value=null;rows.value=[];quotes.value={};orders.value=[];loaded.value=false;msg.value='未能读取模拟账户与流水，请重新读取后再记账。'
 }finally{saving.value=false}
}
async function refreshAll(){
 await loadBook()
 await orderCenterRef.value?.reload()
}
function onOrders(list:SimulationOrder[]){
 orders.value=list
 void refreshNames()
}
async function onOrderChanged(){await loadBook()}
async function loadArchives(){
 try{archives.value=await getSimulationArchives();archivesError.value=''}
 catch{archives.value=[];archivesError.value='未能读取归档列表，请重新读取。'}
}
watch(orderCenterRef,el=>{
 if(!el||!pendingPrefill.value)return
 const draft=pendingPrefill.value
 pendingPrefill.value=null
 void nextTick(()=>el.prefill(draft))
},{flush:'post',immediate:true})
onMounted(()=>{
 void loadBook();void loadArchives()
 if(pendingPrefill.value)activeTab.value='trade'
})
async function append(add:Trade[]){
 if(!loaded.value||saving.value||accountSaving.value)return
 const expected=rows.value.length
 saving.value=true
 try{
  const data=await addSimulationTrades({requestId:crypto.randomUUID(),expected,rows:add})
  book(data);rows.value=data
  if(account.value)account.value={...account.value,tradeCount:data.length,initialCashEditable:false}
  invalidateAnalytics()
  qty.value='';note.value=''
  const quotesOk=await refreshQuotes(true)
  void refreshNames()
  msg.value=quotesOk?'模拟流水已保存至本人账号':'模拟流水已保存，但最新行情读取失败，估值不完整。'
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else{loaded.value=false;msg.value=refreshMessage(e)}
 }finally{saving.value=false}
}
const reference=ref(''),pending=ref(false)
let turn=0
watch([date,id],()=>{turn++;reference.value='';referenceOffer.value=null;pending.value=false},{flush:'sync'})
async function preview(){
 const code=id.value.toUpperCase(),signal=date.value
 if(!/^(SH|SZ)[0-9]{6}$/.test(code)||!signal){reference.value='请先填写沪深股票代码和信号日期。';return}
 const token=++turn
 pending.value=true
 reference.value=''
 referenceOffer.value=null
 try{
  const day=new Date(signal+'T00:00:00Z')
  day.setUTCDate(day.getUTCDate()+30)
  const today=new Date(Date.now()+28800000).toISOString().slice(0,10)
  const to=[today,day.toISOString().slice(0,10)].sort()[0]!
  if(signal>=to){reference.value='尚无后续交易日。';return}
  const response=await daily(code,{basis:'RAW',from:signal,to})
  if(token!==turn)return
  const row=response.instrumentId===code?nextOpen(response,signal):null
  reference.value=row?row.date+' 未复权开盘价 '+row.open+' 元，仅供回看。登记时请自行填写实际模拟日期和价格。':'30 天窗口内缺少有效日线、信号日无交易或下一成交日仅有单一价格，无法给出参考。'
  referenceOffer.value=row
 }catch{if(token===turn)reference.value='历史日线读取失败，可重试。'}
 finally{if(token===turn)pending.value=false}
}
function fillReference(){
 const offer=referenceOffer.value
 if(!offer)return
 date.value=offer.date
 price.value=offer.open
 referenceOffer.value=null
 msg.value='已填入下一交易日与开盘价，可修改后提交；不会自动提交或下单。'
}
function applyFee(){
 try{
  if(!/^[1-9]\d*$/.test(qty.value))throw Error('请先填写正整数股数。')
  const p=parseYuanToCents(price.value)
  if(p==null||p<=0)throw Error('请先填写正数成交价，最多两位小数。')
  const result=calculateFee(side.value as 1|-1,Number(qty.value),p,{commissionWan:feeCommission.value,minimumYuan:feeMinimum.value,stampWan:feeStamp.value,transferWan:feeTransfer.value})
  fee.value=money(result.feeFen)
  feeHint.value='佣金 '+money(result.commissionFen)+' 元 + 印花税 '+money(result.stampFen)+' 元 + 过户费 '+money(result.transferFen)+' 元 = '+money(result.feeFen)+' 元；最终费用可修改，以提交值为准。'
 }catch(e){feeHint.value=(e as Error).message}
}
function save(){
 try{
  if(!loaded.value||writeBusy.value)return
  if(quotesLoading.value){msg.value='正在更新收盘价，请稍候再添加流水。';return}
  if(!/^[1-9]\d*$/.test(qty.value)||rows.value.length>=300)throw Error('股数须为正整数，每个账号最多 300 条。')
  const p=parseYuanToCents(price.value),f=parseYuanToCents(fee.value)
  if(p==null||p<=0)throw Error('成交价须为正数，最多两位小数。')
  if(f==null)throw Error('费用须为非负数，最多两位小数。')
  const cleanNote=note.value.trim()
  if([...cleanNote].length>200)throw Error('备注最多 200 字。')
  const newTrade:Trade={date:date.value,id:id.value.toUpperCase(),qty:side.value*Number(qty.value),price:p,fee:f,note:cleanNote}
  const next:Trade[]=[...activeRows.value,newTrade]
  book(next)
  const ruleError=tradeRuleError(activeRows.value,newTrade,frozenSellByStock.value[newTrade.id]??0)
  if(ruleError)throw Error(ruleError)
  if(account.value?.initialCashFen!=null){
   const after=cashAfter(account.value.initialCashFen,next)
   if(after.overdrawn)throw Error('模拟现金不足：按当前流水顺序，新增这笔后余额将为负，请核对初始资金、数量、价格和费用。')
   const frozenCash=account.value.frozenCashFen??0
   if(frozenCash>0&&after.balance<frozenCash)throw Error(`模拟可用现金不足：未完成买入委托已冻结 ${money(frozenCash)} 元，按当前流水顺序新增这笔后可用现金将为负，请核对初始资金、数量、价格和费用，或先撤销未完成委托。`)
  }
  void append([next[next.length-1]!])
 }catch(e){msg.value=(e as Error).message}
}
async function saveAccount(){
 if(!loaded.value||accountSaving.value||saving.value||!account.value||!account.value.initialCashEditable)return
 const parsed=parseYuanToCents(accountInput.value)
 if(parsed==null||parsed<=0){msg.value='初始资金须为正数，最多两位小数。';return}
 if(parsed>account.value.maxInitialCashFen){msg.value='初始资金不能超过 '+money(account.value.maxInitialCashFen)+' 元。';return}
 accountSaving.value=true
 try{
  const updated=await updateSimulationAccount({initialCashFen:parsed,expectedRevision:account.value.revision})
  account.value=updated;accountInput.value=yuanInput(updated.initialCashFen);msg.value='初始资金已保存至本人账号'
  invalidateAnalytics()
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else if(e instanceof ApiError&&e.status===409){const message=e.message;accountSaving.value=false;await loadBook();msg.value=message+'（已重新读取模拟账本）'}
  else{loaded.value=false;msg.value=(e as Error).message+' 请重新读取模拟账本。'}
 }finally{accountSaving.value=false}
}
async function clearAccount(){
 if(!loaded.value||accountSaving.value||saving.value||!account.value||!account.value.initialCashEditable||account.value.initialCashFen==null)return
 if(!window.confirm('清除初始资金后，模拟现金、总资产和收益率将不可用，已有流水不会被删除。确认清除？'))return
 accountSaving.value=true
 try{
  const updated=await updateSimulationAccount({initialCashFen:null,expectedRevision:account.value.revision})
  account.value=updated;accountInput.value='';msg.value='初始资金已清除；流水保留，总资产和收益率暂不可用'
  invalidateAnalytics()
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else if(e instanceof ApiError&&e.status===409){const message=e.message;accountSaving.value=false;await loadBook();msg.value=message+'（已重新读取模拟账本）'}
  else{loaded.value=false;msg.value=(e as Error).message+' 请重新读取模拟账本。'}
 }finally{accountSaving.value=false}
}
async function refreshQuotes(auto=false){
 if(quotesLoading.value)return false
 const ids=Object.entries(positions.value).filter(([,p])=>p.qty>0).map(([k])=>k)
 quotesLoading.value=true
 try{
  if(!ids.length){quotes.value={};if(!auto)msg.value='当前没有模拟持仓，无需查询收盘价。';return true}
  const next:Record<string,Summary>={}
  for(let i=0;i<ids.length;i+=20)for(const q of await summaries(ids.slice(i,i+20)))next[q.instrumentId]=q
  quotes.value=next
  if(!auto)msg.value='已更新收盘价；缺少收盘价时估值标注为不完整'
  return true
 }catch{
  quotes.value={}
  if(!auto)msg.value='部分行情无法读取，估值不完整'
  return false
 }finally{quotesLoading.value=false}
}
async function voidTrade(row:Trade){
 if(!loaded.value||busy.value||!row.seq||row.voided||row.seq!==lastEffectiveSeq.value)return
 if(!window.confirm('作废最后一笔有效模拟流水？作废后该记录仍保留，但不参与现金、持仓、盈亏计算和导出。'))return
 voiding.value=true
 try{
  const data=await voidSimulationTrade(crypto.randomUUID(),row.seq)
  rows.value=data
  invalidateAnalytics()
  const ok=await refreshQuotes(true)
  msg.value=ok?'最后一笔有效流水已作废；记录保留，不参与计算和导出。':'最后一笔有效流水已作废；但最新行情读取失败，估值不完整。'
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else if(e instanceof ApiError&&e.status===409){const message=e.message;voiding.value=false;await loadBook();msg.value=message+'（已重新读取模拟账本）'}
  else{loaded.value=false;msg.value=refreshMessage(e)}
 }finally{voiding.value=false}
}
async function resetLedger(){
 if(!loaded.value||busy.value||!account.value||rows.value.length===0)return
 if(!window.confirm('重置前会归档当前账本（含备注和已作废记录）；重置后清空当前流水与初始资金，归档只读保留。确认重置？'))return
 resetting.value=true
 try{
  await resetSimulationLedger({requestId:crypto.randomUUID(),expectedRows:rows.value.length,expectedAccountRevision:account.value.revision})
  archiveDetail.value=null
  invalidateAnalytics()
  await loadBook()
  await orderCenterRef.value?.reload()
  await loadArchives()
  msg.value='已归档并重置模拟账本；当前为空账本，可重新设置初始资金'
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else if(e instanceof ApiError&&e.status===409){const message=e.message;resetting.value=false;await loadBook();await loadArchives();msg.value=message+'（已重新读取模拟账本）'}
  else{loaded.value=false;msg.value=refreshMessage(e)}
 }finally{resetting.value=false}
}
async function onImportFile(event:Event){
 if(busy.value)return
 const input=event.target as HTMLInputElement
 const file=input.files?.[0]
 if(!file)return
 importFileName.value=file.name;importPreview.value=null;importCsv.value=''
 if(file.size>131072){msg.value='CSV 文件超过 128 KB 大小限制';input.value='';return}
 try{
  importCsv.value=await file.text()
  input.value=''
  await preflightImport()
 }catch{msg.value='未能读取所选 CSV 文件，请重试。';input.value=''}
}
async function preflightImport(){
 if(importing.value||saving.value||accountSaving.value||!importCsv.value)return
 importing.value=true
 try{
  const previewData=await preflightSimulationImport(importCsv.value)
  importPreview.value=previewData
  msg.value=previewData.valid?'CSV 预检通过，请确认导入':'CSV 预检未通过，请按错误修改后重新选择文件'
 }catch(e){
  importPreview.value=null
  msg.value=(e as Error).message
 }finally{importing.value=false}
}
async function confirmImport(){
 if(busy.value||!importPreview.value?.valid||!account.value||rows.value.length>0||!importCsv.value)return
 const requestId=crypto.randomUUID()
 importing.value=true
 try{
  await importSimulationTrades({requestId,expectedRows:0,expectedAccountRevision:account.value.revision,csv:importCsv.value})
  importCsv.value='';importPreview.value=null;importFileName.value=''
  await loadBook()
  await loadArchives()
  msg.value='CSV 回导已保存至本人账号'
 }catch(e){
  if(isDefiniteFailure(e)){msg.value=(e as Error).message}
  else if(e instanceof ApiError&&e.status===409){const message=e.message;importing.value=false;await loadBook();msg.value=message+'（已重新读取模拟账本）'}
  else{
   try{
    const receipt=await getSimulationImportOperation(requestId)
    if(receipt.state==='IMPORTED'){importing.value=false;await loadBook();msg.value='CSV 回导已保存（已根据回执恢复）';return}
   }catch{/* fall through */}
   loaded.value=false;msg.value=refreshMessage(e)
  }
 }finally{importing.value=false}
}
async function openArchive(archiveId:string){
 if(busy.value)return
 try{archiveDetail.value=await getSimulationArchive(archiveId);msg.value='已读取归档明细'}
 catch(e){archiveDetail.value=null;msg.value=e instanceof ApiError?e.message:'归档明细读取失败，请重试。'}
}
function downloadTrades(trades:Trade[],filename:string){
 const a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['\ufeff'+simulationCsv(trades)],{type:'text/csv'}));a.download=filename;a.click();setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
function download(){downloadTrades(rows.value,'模拟流水.csv')}
function downloadArchive(){if(archiveDetail.value)downloadTrades(archiveDetail.value.trades,'模拟流水归档.csv')}
</script>

<template>
<details class="simulation-guide" :open="!rows.length" data-test="simulation-guide"><summary>模拟账本新手引导（先看边界、记法与盈亏口径）</summary>
<div class="guide-body">
<p class="boundary"><strong>边界：</strong>虚拟买卖流水与“我的持仓”中的真实持仓记录分开保存。盘中昨仓卖出按有效买一报价和限价撮合，其余模拟委托按目标交易日开盘规则结算，不会向券商下单，也不会修改实际持仓。记账不调用 AI 或券商接口；模拟盈亏不代表真实收益，不构成投资建议。</p>
<h3>如何记一笔</h3>
<ol>
<li>展开下方“模拟买卖与盈亏复盘”，填写日期、沪深股票代码、买入/卖出、股数、成交价、费用（元，金额最多两位小数）和可选备注（最多 200 字）。</li>
<li>日期不能早于上一条有效流水，也不能晚于今天，且必须是该股已发布 RAW 日线的交易日；买入数量须为 100 股整数倍（科创板 200 股起步、1 股递增），卖出可为任意正整数（含零股）；T+1：当日买入的股份不能当日卖出；卖出不能超过可卖数量；只接受 SH/SZ 代码。</li>
<li>成交价须在当日最低价和最高价之间；停牌、无当日 RAW 日线或行情服务不可用时会拒绝，不产生流水。旧历史记录不追溯改写；旧本机/CSV 导入若含无行情日期的旧流水会被严格校验拒绝。</li>
<li>初始资金按账号保存：只能在空账本时设置或修改（空账本指没有流水且没有未完成模拟委托）；已有流水后锁定（存在未完成模拟委托时同样锁定），不能直接改。初始资金不是真实资金，也不是收益基准；未设置初始资金时仍可继续记账，但不校验模拟现金、不计算总资产和总收益率；买入模拟委托需先设置初始资金。</li>
<li>点击“添加模拟流水”提交；流水按账号保存、跨设备可查，按日期追加，提交后不能直接修改；每个账号最多 300 条。首次记账后，后续通过表单每次追加一行。</li>
<li>旧标签页的本地流水不会自动上传，只有空账本时由本人主动导入。</li>
</ol>
<h3>模拟委托与订单中心</h3>
<ul>
<li>与手工“添加模拟流水”（补记成交）不同：补记成交由本人填写日期、成交价和费用，用于复盘；模拟委托只填写方向、数量和限价，盘中买单提交后立即核对有效卖一，可卖昨仓的卖单核对有效买一。其余委托以提交日之后的第一个交易日为目标日，按目标日已发布 RAW 开盘价判定。成交价和费用由系统确定。</li>
<li>委托规则：只接受 SH/SZ 股票代码；主板/创业板买入须为 100 股整数倍，科创板（SH688）买入须 200 股起步且超出部分按 1 股递增，卖出可为任意正整数（含零股）；限价须为正数、最多两位小数。未完成委托（待处理/待核对）最多 50 笔；每个账号流水 + 未完成委托 + 1 不超过 300 条。</li>
<li>日线委托成交判定：买入开盘价不高于限价、卖出开盘价不低于限价才成交，成交价为目标交易日 RAW 开盘价（四舍五入到分），费用按固定模拟费率计算；未达到限价当日失效；停牌失效；目标日行情尚未发布保持待处理并等待，不会使用旧价格；缺少行情、缺价/异常或行情服务不可用时转“待核对”，恢复后由服务端重试结算；待核对委托可撤销。</li>
<li>冻结口径：买入提交时冻结 限价金额 + 费用上限（费用按佣金万分之 2.5 最低 5 元、卖出印花税万分之 5、过户费万分之 0.1 计算），成交时按实际模拟成交价与费用扣减并释放差额；卖出提交时冻结对应可卖股数。成交在同一事务内写入模拟流水、更新持仓并释放冻结；撤销后立即释放冻结。</li>
<li>重试与防重：每次提交生成一个委托号；网络中断或结果未知时可直接重试，页面会复用原委托号，服务端不会重复冻结或重复成交；同一委托号相同内容返回原委托，不同内容或占用他人委托号会被拒绝；已撤销委托重复撤销按幂等返回。</li>
<li>账户隔离与守卫：委托按账号保存，他人不可见、不可撤销；委托费用在服务端计算，成交流水带“模拟委托成交”备注且不能手工作废。存在未完成委托（待处理/待核对）时，不能修改或清除初始资金、不能作废被成交委托引用的流水、不能手工补记晚于最早冻结截止日的流水、不能归档并重置或导入 CSV；手工补记买入后余额不得低于冻结资金，卖出须扣除已冻结股份。需先撤销未完成委托或等待结算完成。</li>
<li>异常与恢复：行情服务不可用或结算失败时，委托保持待处理/待核对，不会凭空按旧价格成交；页面可手动“检查到期委托”重试，服务端也会定时检查到期委托；撤销与结算并发时只有一个生效，不会出现既撤销又成交。</li>
</ul>
<h3>费用与盈亏口径</h3>
<ul>
<li>手工流水按最终填写的费用记账，可用费用辅助估算。模拟委托成交时，系统按模拟费率计算佣金、卖出印花税及过户费。</li>
<li>买入：买入成本增加 股数 × 成交价 + 费用。</li>
<li>卖出：卖出所得 = 股数 × 成交价 − 费用；按移动平均成本从剩余成本中扣减；已实现盈亏 = 卖出所得 − 被扣减的成本；多次卖出累加为累计已实现盈亏。</li>
<li>浮动盈亏 = 查询到的收盘价 × 剩余股数 − 剩余成本；剩余成本已包含买入费用，不预估未来卖出费用。缺少收盘价时显示“待获取报价”；查询到的收盘价可能滞后，不是实时行情。</li>
<li>模拟现金 = 可用现金 = 初始资金 − 累计买入成本 + 累计卖出所得 − 未完成买入委托冻结；冻结资金 = 未完成买入委托冻结的限价金额与费用上限；总资产 = 模拟现金（可用）+ 冻结资金 + 持仓市值，冻结资金不重复计入；总收益率 = (总资产 − 初始资金) ÷ 初始资金。委托成交或撤销/失效后释放冻结；缺少收盘价时估值不完整，不计算总资产和总收益率。</li>
</ul>
<p class="example"><strong>示例：</strong>买入 100 股、成交价 10.00 元、费用 5.00 元，买入成本为 1005.00 元；随后卖出 100 股、成交价 11.00 元、费用 5.00 元，卖出所得为 1095.00 元，已实现盈亏为 90.00 元。</p>
<h3>真实规则、参考价与费用辅助</h3>
<ul>
<li>可卖数量按成交日之前已持有的股数计算（当日买入不计入当日可卖）；同一日可先卖此前持有的股份，再买入新股份，但当日买入的股份不能当日卖出。</li>
<li>“查看下一成交日开盘价”只读取已发布日线；预览成功后可点击“填入下一交易日与开盘价”，仅填入日期和价格，仍可修改，不会自动提交或下单。</li>
<li>费用辅助可折叠，默认参数（佣金万分之 2.5、最低 5 元、卖出印花税万分之 5、过户费万分之 0.1）只是示例，按券商实际费率修改；计算只用于填入费用，最终以提交的费用为准，不按费率在服务端重算。</li>
</ul>
<h3>作废、归档与 CSV 回导</h3>
<ul>
<li>记错时只能作废当前最后一笔有效流水；作废后记录保留并显示“已作废”，不参与现金、持仓、盈亏计算或导出，不能直接修改历史。</li>
<li>需要重来时使用“归档并重置”：当前全部流水（含已作废行和备注）与初始资金会先归档保留，归档只读可查可导出；重置后变为空账本，初始资金需重新设置。归档不提供删除/恢复。</li>
<li>CSV 导入只允许空账本，先选择文件预检、再确认；支持旧版 5 列和带“备注”的 6 列，最多 300 条、128 KB；失败不落库。导出当前流水只包含有效流水，可重新导入空账本；已作废行只在页面和归档明细中查看。</li>
<li>作废、归档与导入都用请求编号防止重复；请求冲突或结果未知时先重新读取账本，不凭空认为成功。</li>
<li>存在未完成模拟委托（待处理/待核对）时，不能修改或清除初始资金、不能作废被已成交委托引用的流水、不能手工补记晚于冻结截止日的流水、不能归档并重置或导入 CSV；手工补记买入须保证流水后余额不低于冻结资金，卖出须扣除冻结股份。请先撤销未完成委托或等待结算。</li>
</ul>
<h3>复盘统计与基准</h3>
<ul>
<li>胜率按有效卖出事件统计（持平计入分母、不计为盈利）；盈亏比 = 盈利事件平均盈利 ÷ 亏损事件平均亏损绝对值；平均持仓天数按先进先出批次、自然日加权。</li>
<li>权益曲线、最大回撤、同期收益和基准需要设置初始资金，并在点击“加载/刷新复盘分析”时读取行情历史；只在实际有可用 RAW 收盘价的日期估值，缺失日期跳过、不补前值；有缺失日期时结果会标注不完整。</li>
<li>基准优先沪深300（要求覆盖权益评价区间起止日）；覆盖不足时降级为起始持仓同股票等权买入持有；仍不可得则明确显示不可用，不编造收益。</li>
<li>受行情历史覆盖限制（沪深300约 2025-10-31 起，多数个股约 2026-06-08 起），更早或未覆盖日期可能无法给出完整曲线/基准；结果仅用于个人复盘，不构成投资建议。</li>
</ul>
<h3>复盘与导出</h3>
<ul>
<li>页面会在有持仓时自动获取一次收盘价，也可以点击“刷新收盘价”；没有收盘价的持仓提示“待获取报价”，此时估值不完整。</li>
<li>可导出本人模拟流水的有效流水 CSV；导出是用户主动操作，不改变流水。</li>
<li>真实持仓复制、归档恢复/删除等未在本版本提供，具体以届时说明为准。</li>
</ul>
</div>
</details>

<details class="simulation" :open="initialOpen">
 <summary>模拟买卖与盈亏复盘</summary>
 <div class="ledger-actions top-bar">
  <button :disabled="busy" @click="refreshAll">重新读取模拟账本</button>
  <button v-if="loaded&&!rows.length&&legacy.length" :disabled="busy" @click="append(legacy)">导入本标签页旧流水（{{legacy.length}} 条）</button>
  <button v-if="loaded&&rows.length" type="button" :disabled="busy" @click="resetLedger" data-test="simulation-reset">归档并重置当前账本</button>
 </div>
 <p v-if="msg" role="status" class="sim-msg" data-test="simulation-message">{{msg}}</p>

 <nav class="book-tabs" role="tablist" aria-label="模拟账本功能页签" data-test="sim-book-tabs">
  <button type="button" role="tab" :aria-selected="activeTab==='overview'" :class="{active:activeTab==='overview'}" data-test="sim-tab-overview" @click="activeTab='overview'">账户总览</button>
  <button type="button" role="tab" :aria-selected="activeTab==='trade'" :class="{active:activeTab==='trade'}" data-test="sim-tab-trade" @click="activeTab='trade'">模拟交易</button>
  <button type="button" role="tab" :aria-selected="activeTab==='holdings'" :class="{active:activeTab==='holdings'}" data-test="sim-tab-holdings" @click="activeTab='holdings'">我的持仓<span v-if="enrichedHoldings.length" class="tab-badge">{{enrichedHoldings.length}}</span></button>
  <button type="button" role="tab" :aria-selected="activeTab==='active-orders'" :class="{active:activeTab==='active-orders'}" data-test="sim-tab-active-orders" @click="activeTab='active-orders'">当前委托<span v-if="activeOrderCount" class="tab-badge warn">{{activeOrderCount}}</span></button>
  <button type="button" role="tab" :aria-selected="activeTab==='trades'" :class="{active:activeTab==='trades'}" data-test="sim-tab-trades" @click="activeTab='trades'">成交记录<span v-if="rows.length" class="tab-badge">{{rows.length}}</span></button>
  <button type="button" role="tab" :aria-selected="activeTab==='history-orders'" :class="{active:activeTab==='history-orders'}" data-test="sim-tab-history-orders" @click="activeTab='history-orders'">历史委托<span v-if="historyOrderCount" class="tab-badge">{{historyOrderCount}}</span></button>
  <button type="button" role="tab" :aria-selected="activeTab==='analytics'" :class="{active:activeTab==='analytics'}" data-test="sim-tab-analytics" @click="activeTab='analytics'">交易复盘</button>
 </nav>

 <div v-show="activeTab==='overview'" role="tabpanel" aria-label="账户总览" class="tab-pane">
  <section v-if="summary" class="hero-card" data-test="simulation-overview">
   <div class="hero-top">
    <p class="hero-label">模拟总资产（元）</p>
    <p class="hero-value" data-test="metric-total-assets">{{summary.totalAssetsFen==null?'—':moneyComma(summary.totalAssetsFen)+' 元'}}</p>
    <div class="hero-sub">
     <div><span>累计盈亏</span><strong :class="pnlTone(summary.totalPnlFen)" data-test="metric-total-pnl">{{summary.totalPnlFen==null?'—':money(summary.totalPnlFen)+' 元'}}</strong></div>
     <div><span>总收益率</span><strong :class="pnlTone(summary.totalReturnPercent)" data-test="metric-total-return">{{summary.totalReturnPercent==null?'—':summary.totalReturnPercent.toFixed(2)+'%'}}</strong></div>
     <div><span>持仓仓位</span><strong>{{positionRatioPercent==null?'—':positionRatioPercent.toFixed(2)+'%'}}</strong></div>
    </div>
   </div>
   <div class="hero-bottom">
    <div><span>可用资金</span><strong data-test="metric-cash">{{summary.cashFen==null?'—':money(summary.cashFen)+' 元'}}</strong></div>
    <div><span>冻结资金</span><strong data-test="metric-frozen-cash">{{money(summary.frozenCashFen)}} 元</strong></div>
    <div><span>持仓市值</span><strong data-test="metric-market-value">{{summary.marketValueFen==null?'待获取报价':money(summary.marketValueFen)+' 元'}}</strong></div>
   </div>
   <dl class="metrics secondary-metrics">
    <div><dt>初始资金</dt><dd data-test="metric-initial-cash">{{summary.initialCashFen==null?'未设置':money(summary.initialCashFen)+' 元'}}</dd></div>
    <div><dt>已实现盈亏</dt><dd :class="pnlTone(summary.realizedFen)" data-test="metric-realized">{{money(summary.realizedFen)}} 元</dd></div>
    <div><dt>浮动盈亏</dt><dd :class="pnlTone(summary.floatingFen)" data-test="metric-floating">{{summary.floatingFen==null?'—':money(summary.floatingFen)+' 元'}}</dd></div>
    <div><dt>累计费用</dt><dd data-test="metric-fees">{{money(summary.totalFeesFen)}} 元</dd></div>
    <div><dt>累计买入成本</dt><dd data-test="metric-total-buy">{{money(summary.totalBuyFen)}} 元</dd></div>
    <div><dt>累计卖出所得</dt><dd data-test="metric-total-sell">{{money(summary.totalSellFen)}} 元</dd></div>
    <div><dt>净投入</dt><dd data-test="metric-net-invested">{{money(summary.netInvestedFen)}} 元</dd></div>
   </dl>
   <p class="hint" data-test="simulation-valuation-status">{{valuationText}}</p>
   <p v-if="summary.frozenCashFen>0" class="hint" data-test="simulation-frozen-hint">模拟现金为可用现金（已扣除未完成买入委托冻结 {{money(summary.frozenCashFen)}} 元）；冻结资金仍属账户资产，已计入总资产，不重复计入。</p>
   <p v-if="summary.cashFen!=null&&summary.cashFen<0" class="warning" role="alert">模拟现金为负，请核对流水与初始资金。</p>
   <div class="quick-nav-row">
    <button type="button" class="nav-cta buy" @click="activeTab='trade';orderCenterRef?.prefill({instrumentId:'',side:1})">去模拟交易</button>
    <button type="button" class="nav-cta" @click="activeTab='holdings'">查看我的持仓（{{enrichedHoldings.length}}）</button>
    <button type="button" class="nav-cta" @click="activeTab='active-orders'">当前委托（{{activeOrderCount}}）</button>
   </div>
  </section>
  <p v-else-if="loaded&&rows.length&&account" role="alert" class="warning">模拟账本汇总暂不可用，请核对流水后重新读取。</p>

  <section v-if="loaded&&account" class="account-panel" data-test="simulation-account">
   <h3>模拟账户</h3>
   <template v-if="account.initialCashEditable">
    <div class="account-row">
     <label>初始资金（元）<input inputmode="decimal" v-model.trim="accountInput" data-test="simulation-initial-cash" placeholder="例如 100000.00" :disabled="accountSaving"></label>
     <button type="button" :disabled="accountSaving||saving" @click="saveAccount" data-test="save-initial-cash">保存初始资金</button>
     <button v-if="account.initialCashFen!=null" type="button" :disabled="accountSaving||saving" @click="clearAccount" data-test="clear-initial-cash">清除初始资金</button>
    </div>
    <p class="hint">初始资金只在空账本（无流水且无未完成委托）可设置，最多 {{money(account.maxInitialCashFen)}} 元；有流水或存在未完成模拟委托后锁定，需归档并重置或先处理委托后重设。</p>
   </template>
   <template v-else>
    <p><strong>初始资金：</strong>{{account.initialCashFen==null?'未设置':money(account.initialCashFen)+' 元'}}（{{account.tradeCount>0?'已有模拟流水，已锁定，不能修改':'存在未完成模拟委托，已锁定，暂不能修改'}}）</p>
    <p v-if="account.initialCashFen==null" class="hint">未设置初始资金时仍可记录流水，但不校验模拟现金、不计算总资产和总收益率；买入模拟委托需先设置初始资金。</p>
   </template>
  </section>

  <section v-if="loaded&&account&&!rows.length" class="import-panel" data-test="simulation-import">
   <h3>导入模拟流水 CSV</h3>
   <p class="hint">仅空账本可导入；先选择 CSV 文件预检，再确认。支持旧版 5 列与带“备注”的 6 列；最多 300 条、128 KB。失败不落库。</p>
   <label class="file-label">选择 CSV 文件<input type="file" accept=".csv,text/csv" data-test="simulation-import-file" :disabled="busy" @change="onImportFile"></label>
   <p v-if="importFileName" class="hint">已选择：{{importFileName}}</p>
   <div v-if="importPreview" data-test="simulation-import-preview">
    <p>预检结果：解析 {{importPreview.rowCount}} 条，{{importPreview.valid?'可以导入':'不可导入'}}</p>
    <ul v-if="importPreview.errors.length" class="import-errors"><li v-for="(err,i) in importPreview.errors" :key="i">{{err.line?`第 ${err.line} 行：`:''}}{{err.message}}</li></ul>
    <button v-if="importPreview.valid&&rows.length===0" type="button" :disabled="busy" @click="confirmImport" data-test="simulation-import-confirm">确认导入 {{importPreview.rowCount}} 条</button>
   </div>
  </section>

  <section v-if="archivesError||archives.length||archiveDetail" class="archives" data-test="simulation-archives">
   <div class="section-head"><h3>归档账本</h3><button type="button" :disabled="busy" @click="loadArchives">刷新归档</button></div>
   <p v-if="archivesError" class="warning" role="alert">{{archivesError}}</p>
   <p v-else-if="!archives.length" class="hint">暂无归档。</p>
   <ul v-else class="archive-list"><li v-for="a in archives" :key="a.archiveId">{{formatTimestamp(a.archivedAt)}} · 流水 {{a.tradeCount}} 条（有效 {{a.effectiveTradeCount}} 条） · 初始资金 {{a.initialCashFen==null?'未设置':money(a.initialCashFen)+' 元'}} <button type="button" :disabled="busy" @click="openArchive(a.archiveId)">查看归档</button></li></ul>
   <div v-if="archiveDetail" data-test="simulation-archive-detail">
    <h4>归档明细（只读）</h4>
    <p class="hint">归档时间：{{formatTimestamp(archiveDetail.archivedAt)}}；初始资金：{{archiveDetail.initialCashFen==null?'未设置':money(archiveDetail.initialCashFen)+' 元'}}；共 {{archiveDetail.trades.length}} 条（含已作废）。</p>
    <ol class="trades"><li v-for="(r,i) in archiveDetail.trades" :key="r.seq??i" :class="{voided:r.voided}"><span v-if="r.voided">【已作废】</span>{{r.date}} · {{r.id}} · {{r.qty}} 股 × {{money(r.price)}} · 费用 {{money(r.fee)}}<span v-if="r.note"> · 备注：{{r.note}}</span></li></ol>
    <button type="button" @click="downloadArchive" data-test="simulation-archive-export">导出归档有效流水 CSV</button>
   </div>
  </section>
 </div>

 <SimulationOrderCenter
  v-if="loaded&&account"
  ref="orderCenterRef"
  :owner="owner"
  :account="account"
  :overview="summary"
  :stock-names="stockNames"
  :quotes="quotes"
  :section="orderCenterSection"
  @changed="onOrderChanged"
  @submitted="emitDraft('orderSubmitted')"
  @orders="onOrders"
 />

 <div v-show="activeTab==='trade'" role="tabpanel" aria-label="手工补记成交" class="tab-pane">
  <details class="manual-box">
   <summary>手工补记成交（用于补录历史模拟流水，与上方委托分开）</summary>
   <form data-test="simulation-trade-form" @submit.prevent="save">
    <label>日期<input type="date" required v-model="date" data-test="sim-date"></label>
    <label>股票<input required placeholder="SH600030" v-model.trim="id" data-test="sim-stock"></label>
    <select aria-label="方向" v-model="side" data-test="sim-side"><option :value="1">买入</option><option :value="-1">卖出</option></select>
    <label>股数<input required v-model.trim="qty" data-test="sim-qty"></label>
    <label>成交价<input required v-model.trim="price" data-test="sim-price"></label>
    <label>费用<input required v-model.trim="fee" data-test="sim-fee"></label>
    <label>备注（可选）<input v-model.trim="note" maxlength="200" placeholder="最多 200 字" data-test="simulation-note"></label>
    <details class="fee-helper" data-test="simulation-fee-helper"><summary>费用辅助（可选，按券商实际费率修改）</summary>
     <div class="fee-grid">
      <label>佣金率（万分之）<input inputmode="decimal" v-model.trim="feeCommission" data-test="fee-commission"></label>
      <label>最低佣金（元）<input inputmode="decimal" v-model.trim="feeMinimum" data-test="fee-minimum"></label>
      <label>卖出印花税（万分之）<input inputmode="decimal" v-model.trim="feeStamp" data-test="fee-stamp"></label>
      <label>过户费（万分之）<input inputmode="decimal" v-model.trim="feeTransfer" data-test="fee-transfer"></label>
     </div>
     <button type="button" :disabled="busy" @click="applyFee" data-test="simulation-apply-fee">计算并填入费用</button>
     <p class="hint" data-test="simulation-fee-hint">{{feeHint}}</p>
     <p class="hint">默认参数仅为示例，不是券商承诺；最终费用可在“费用”输入框修改，以提交值为准。</p>
    </details>
    <button type="button" :disabled="pending" @click="preview">以所填日期为信号日，查看下一成交日开盘价</button>
    <button v-if="referenceOffer" type="button" :disabled="pending" @click="fillReference" data-test="simulation-fill-reference">填入下一交易日（{{referenceOffer.date}}）与开盘价 {{referenceOffer.open}}</button>
    <p role="status">{{reference}}</p>
    <button :disabled="busy||!loaded">添加模拟流水</button>
   </form>
  </details>
 </div>

 <div v-show="activeTab==='holdings'" role="tabpanel" aria-label="我的持仓" class="tab-pane">
  <section v-if="loaded&&account" class="holdings" data-test="simulation-holdings-section">
   <div class="section-head">
    <h3>模拟持仓总览（{{enrichedHoldings.length}}）</h3>
    <div class="head-controls">
     <label class="sort-label">排序
      <select v-model="holdingSort" aria-label="持仓排序" data-test="holding-sort">
       <option value="default">默认</option>
       <option value="pnl">按浮动盈亏</option>
       <option value="return">按收益率</option>
       <option value="value">按持仓市值</option>
      </select>
     </label>
     <button v-if="hasHoldings" :disabled="quotesLoading||busy" @click="refreshQuotes(false)">刷新收盘价</button>
    </div>
   </div>
   <p v-if="!summary?.hasHoldings" class="hint">当前没有模拟持仓，可前往「模拟交易」下单。</p>
   <div v-else class="table-wrap">
    <table data-test="simulation-holdings">
     <thead>
      <tr>
       <th>股票</th>
       <th>持仓 / 可卖</th>
       <th>平均成本</th>
       <th>剩余成本(元)</th>
       <th>最新收盘价</th>
       <th>市值(元)</th>
       <th>浮动盈亏(元)</th>
       <th>收益率</th>
       <th>已实现(元)</th>
       <th>持仓占比</th>
       <th>操作</th>
      </tr>
     </thead>
     <tbody>
      <tr v-for="h in enrichedHoldings" :key="h.id">
       <td class="stock-cell">
        <strong>{{h.name||h.id}}</strong>
        <small v-if="h.name">{{h.id}}</small>
       </td>
       <td>{{h.qty}} / {{h.available}}<span v-if="h.frozen>0" class="frozen-tag">冻{{h.frozen}}</span></td>
       <td>{{h.avgCostFen==null?'—':money(h.avgCostFen)}}</td>
       <td>{{money(h.cost)}}</td>
       <td>
        <template v-if="h.closeFen!=null">{{money(h.closeFen)}}<small v-if="h.quoteDate" class="quote-date-sub">{{h.quoteDate}}{{h.quoteFreshness==='STALE'?' · 待补':h.quoteFreshness==='FRESH'?'':' · 待核'}}</small></template>
        <span v-else>待获取</span>
       </td>
       <td>{{h.marketValueFen==null?'—':money(h.marketValueFen)}}</td>
       <td :class="pnlTone(h.floatingFen)">{{h.floatingFen==null?'—':money(h.floatingFen)}}</td>
       <td :class="pnlTone(h.returnPercent)">{{h.returnPercent==null?'—':(h.returnPercent>0?'+':'')+h.returnPercent.toFixed(2)+'%'}}</td>
       <td>{{money(h.realized)}}</td>
       <td>{{h.allocationPercent==null?'—':h.allocationPercent.toFixed(2)+'%'}}</td>
       <td class="op-cell">
        <button type="button" class="mini-btn buy" :data-test="'holding-buy-'+h.id" @click="quickTrade(h,1)">加仓</button>
        <button type="button" class="mini-btn sell" :disabled="h.available<=0" :data-test="'holding-sell-'+h.id" @click="quickTrade(h,-1)">卖出</button>
        <a :href="'/market/'+h.id" class="op-link">分析</a>
       </td>
      </tr>
     </tbody>
    </table>
   </div>
   <p class="hint">剩余成本含买入费用；浮动盈亏按最新可用收盘价估算，不是实时行情；点击「加仓/卖出」仅跳转预填表单，绝不自动提交。</p>
  </section>
 </div>

 <div v-show="activeTab==='trades'" role="tabpanel" aria-label="成交记录" class="tab-pane">
  <p v-if="loaded&&!rows.length" class="hint" data-test="simulation-empty">还没有模拟流水。设置初始资金后，可前往「模拟交易」提交委托、手工补记成交，或在「账户总览」导入旧流水/CSV。</p>
  <template v-if="loaded&&rows.length">
   <div class="filter-bar" data-test="trade-filter-bar">
    <label>股票<input v-model.trim="tradeFilterStock" placeholder="名称或代码" data-test="trade-filter-stock"></label>
    <label>方向
     <select v-model="tradeFilterSide" data-test="trade-filter-side">
      <option value="all">全部</option>
      <option value="buy">买入</option>
      <option value="sell">卖出</option>
     </select>
    </label>
    <label>起日<input type="date" v-model="tradeFilterFrom" data-test="trade-filter-from"></label>
    <label>止日<input type="date" v-model="tradeFilterTo" data-test="trade-filter-to"></label>
    <label>盈亏（卖出）
     <select v-model="tradeFilterPnl" data-test="trade-filter-pnl">
      <option value="all">全部</option>
      <option value="win">仅盈利</option>
      <option value="loss">仅亏损</option>
     </select>
    </label>
    <button type="button" @click="clearTradeFilters">重置筛选</button>
   </div>
   <div class="ledger-actions">
    <button :disabled="quotesLoading||busy" @click="refreshQuotes(false)">刷新收盘价</button>
    <button @click="download">导出有效流水 CSV</button>
   </div>
   <p v-if="!filteredTrades.length" class="hint">当前筛选条件下没有匹配的成交记录。</p>
   <ol v-else class="trades" data-test="simulation-trades">
    <li v-for="(r,i) in filteredTrades" :key="r.seq??i" :class="{voided:r.voided}" data-test="simulation-trade">
     <span v-if="r.voided">【已作废】</span>{{r.date}} · {{stockLabel(r.id)}} · {{r.qty}} 股 × {{money(r.price)}} · 费用 {{money(r.fee)}}
     <span v-if="r.qty<0&&!r.voided&&r.seq!=null&&pnlBySeq.has(r.seq)" :class="pnlTone(pnlBySeq.get(r.seq))"> · 单笔盈亏 {{signedMoneyComma(pnlBySeq.get(r.seq)!)}} 元</span>
     <span v-if="r.note"> · 备注：{{r.note}}</span>
     <template v-if="r.voided"><span> · 不参与计算</span></template>
     <template v-else>
      <span> · 累计已实现 {{money(cumulativeBySeq.get(r.seq??-1)??0)}}</span>
      <button v-if="r.seq===lastEffectiveSeq" type="button" :disabled="busy" @click="voidTrade(r)" data-test="void-trade">作废最后一笔</button>
     </template>
    </li>
   </ol>
  </template>
 </div>

 <div v-show="activeTab==='analytics'" role="tabpanel" aria-label="交易复盘" class="tab-pane">
  <section v-if="loaded&&account" class="analytics" data-test="simulation-analytics">
   <h3>复盘统计</h3>
   <p v-if="!activeRows.length" class="hint">还没有有效流水，暂无交易统计。</p>
   <template v-else>
    <dl class="metrics">
     <div><dt>卖出事件</dt><dd data-test="metric-sell-events">{{tradeStats.sellEvents}}</dd></div>
     <div><dt>盈利 / 亏损 / 持平</dt><dd>{{tradeStats.wins}} / {{tradeStats.losses}} / {{tradeStats.flat}}</dd></div>
     <div><dt>胜率</dt><dd data-test="metric-win-rate">{{tradeStats.winRatePercent==null?'—':tradeStats.winRatePercent.toFixed(2)+'%'}}</dd></div>
     <div><dt>盈亏比</dt><dd data-test="metric-profit-loss-ratio">{{tradeStats.profitLossRatio==null?'—':tradeStats.profitLossRatio.toFixed(2)}}</dd></div>
     <div><dt>平均持仓天数（自然日）</dt><dd data-test="metric-holding-days">{{tradeStats.averageHoldingDays==null?'—':tradeStats.averageHoldingDays.toFixed(1)}}</dd></div>
     <div><dt>最大单次盈利</dt><dd class="tone-rise">{{tradeStats.maxWinFen==null?'—':signedMoneyComma(tradeStats.maxWinFen)+' 元'}}</dd></div>
     <div><dt>最大单次亏损</dt><dd class="tone-fall">{{tradeStats.maxLossFen==null?'—':signedMoneyComma(tradeStats.maxLossFen)+' 元'}}</dd></div>
    </dl>
    <p class="hint">胜率按有效卖出事件统计（持平计入分母、不计为盈利）；盈亏比 = 盈利事件平均盈利 ÷ 亏损事件平均亏损绝对值；平均持仓天数按先进先出批次自然日加权。</p>
    <div class="ledger-actions"><button type="button" :disabled="analyticsLoading||busy||!account.initialCashFen||!activeRows.length" @click="loadAnalytics" data-test="simulation-load-analytics">{{analyticsLoading?'正在加载复盘分析…':'加载/刷新复盘分析（权益曲线、回撤、基准）'}}</button></div>
    <p v-if="!account.initialCashFen" class="hint">设置初始资金后可加载权益曲线、最大回撤、同期收益和基准对比；胜率等交易统计无需初始资金。</p>
    <p v-else-if="analyticsError" class="warning" role="alert" data-test="simulation-analytics-error">{{analyticsError}}</p>
    <p v-else-if="analytics&&!analytics.equity" class="warning">行情覆盖不足，无法计算权益曲线、回撤和基准。</p>
    <template v-if="analytics&&analytics.equity">
     <dl class="metrics">
      <div><dt>可用估值日最大回撤</dt><dd data-test="metric-max-drawdown">{{analytics.equity.maxDrawdownPercent.toFixed(2)}}%</dd></div>
      <div><dt>同期模拟收益</dt><dd data-test="metric-period-return">{{analytics.equity.periodReturnPercent.toFixed(2)}}%</dd></div>
      <div><dt>同期基准</dt><dd data-test="metric-benchmark-source">{{benchmarkLabel(analytics.benchmark)}}</dd></div>
      <div><dt>基准收益</dt><dd data-test="metric-benchmark-return">{{analytics.benchmark.benchmarkReturnPercent==null?'—':analytics.benchmark.benchmarkReturnPercent.toFixed(2)+'%'}}</dd></div>
      <div><dt>相对基准</dt><dd data-test="metric-excess-return">{{analytics.benchmark.excessPercent==null?'—':analytics.benchmark.excessPercent.toFixed(2)+'%'}}</dd></div>
     </dl>
     <p class="hint" data-test="simulation-analytics-status">{{analyticsStatusText}}</p>
     <figure v-if="equitySegments.paths.length||equitySegments.dots.length"><figcaption>权益曲线（按可用 RAW 收盘价估算；缺失估值日断开、不补值）</figcaption><svg viewBox="0 0 400 100" width="100%" style="max-width:600px" data-test="simulation-equity-svg"><polyline v-for="(seg,idx) in equitySegments.paths" :key="idx" data-equity-segment fill="none" stroke="#3179d9" stroke-width="2" :points="seg"/><circle v-for="d in equitySegments.dots" :key="d.date" data-equity-dot :cx="d.x" :cy="d.y" r="2.5" fill="#3179d9"/></svg></figure>
    </template>
    <figure v-if="curve.length>1"><figcaption>累计已实现盈亏（按有效流水顺序）</figcaption><svg viewBox="0 0 400 100" width="100%" style="max-width:600px"><polyline fill="none" stroke="#3179d9" stroke-width="2" :points="line"/></svg></figure>
   </template>
  </section>

  <section v-if="closedCycles.length" class="closed" data-test="simulation-closed-cycles">
   <h3>清仓周期明细（{{closedCycles.length}}）</h3>
   <div class="table-wrap">
    <table>
     <thead><tr><th>股票</th><th>建仓日</th><th>清仓日</th><th>持仓天数</th><th>总股数</th><th>买入总成本</th><th>卖出金额</th><th>累计费用</th><th>最终盈亏</th><th>收益率</th></tr></thead>
     <tbody>
      <tr v-for="(c,idx) in closedCycles" :key="c.id+'-'+c.sellDate+'-'+idx">
       <td>{{stockLabel(c.id)}}</td>
       <td>{{c.buyDate}}</td>
       <td>{{c.sellDate}}</td>
       <td>{{c.holdingDays}} 天</td>
       <td>{{c.totalQty}}</td>
       <td>{{moneyComma(c.buyCostFen)}}</td>
       <td>{{moneyComma(c.sellAmountFen)}}</td>
       <td>{{moneyComma(c.totalFeeFen)}}</td>
       <td :class="pnlTone(c.realizedPnlFen)">{{signedMoneyComma(c.realizedPnlFen)}}</td>
       <td :class="pnlTone(c.returnPercent)">{{c.returnPercent==null?'—':(c.returnPercent>0?'+':'')+c.returnPercent.toFixed(2)+'%'}}</td>
      </tr>
     </tbody>
    </table>
   </div>
  </section>

  <section v-if="summary&&summary.closed.length" class="closed" data-test="simulation-closed">
   <h3>已清仓品种的已实现盈亏</h3>
   <ul><li v-for="c in summary.closed" :key="c.id">{{c.id}} · 已实现 {{money(c.realized)}} 元</li></ul>
  </section>
 </div>
</details>
</template>

<style scoped>
.quote-date-sub{display:block;color:var(--muted);font-size:11.5px;font-weight:400}
.simulation{margin:20px 0}
.simulation>summary{font-weight:bold;cursor:pointer;font-size:15px}
.top-bar{margin:10px 0 6px}
.sim-msg{margin:6px 0;font-size:13px;color:light-dark(#1e3a5f,#bfdbfe)}
.book-tabs{display:flex;flex-wrap:wrap;gap:6px;margin:10px 0 14px;border-bottom:1px solid var(--border,#e2e8f0);padding-bottom:6px}
.book-tabs button{display:inline-flex;align-items:center;gap:5px;min-height:38px;padding:6px 13px;border:1px solid transparent;border-radius:8px;background:transparent;color:var(--muted,#64748b);font:inherit;font-size:13.5px;cursor:pointer}
.book-tabs button.active{background:color-mix(in srgb,var(--accent,#2563eb) 12%,var(--surface,#fff));border-color:color-mix(in srgb,var(--accent,#2563eb) 35%,transparent);color:var(--ink);font-weight:700}
.tab-badge{font-size:11px;padding:0 6px;border-radius:999px;background:var(--canvas);color:var(--muted)}
.tab-badge.warn{background:color-mix(in srgb,#d97706 16%,transparent);color:light-dark(#9a3412,#fdba74)}
.tab-pane{display:flex;flex-direction:column;gap:12px}
.hero-card{border:1px solid var(--border,#cbd5e1);border-radius:14px;padding:16px 18px;background:light-dark(#fff,#172231);display:flex;flex-direction:column;gap:12px}
.hero-top{display:flex;flex-direction:column;gap:4px}
.hero-label{margin:0;font-size:12.5px;color:var(--muted)}
.hero-value{margin:0;font-size:28px;font-weight:800;font-variant-numeric:tabular-nums;color:var(--ink)}
.hero-sub,.hero-bottom{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px 16px;font-variant-numeric:tabular-nums}
.hero-bottom{padding-top:10px;border-top:1px solid var(--border,#e2e8f0)}
.hero-sub span,.hero-bottom span{display:block;font-size:12px;color:var(--muted)}
.hero-sub strong,.hero-bottom strong{font-size:15px;color:var(--ink)}
.secondary-metrics{padding-top:10px;border-top:1px dashed var(--border,#e2e8f0)}
.quick-nav-row{display:flex;flex-wrap:wrap;gap:8px;padding-top:6px}
.nav-cta{min-height:38px;padding:6px 14px;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;font-size:13px;cursor:pointer}
.nav-cta.buy{border-color:var(--rise-color,#d93025);background:var(--rise-bg,color-mix(in srgb,#d93025 10%,var(--surface)));color:var(--rise-color,#d93025);font-weight:700}
.manual-box{border:1px solid var(--border,#e2e8f0);border-radius:10px;padding:10px 12px;background:var(--canvas)}
.manual-box>summary{cursor:pointer;font-weight:600;font-size:13.5px}
.simulation form{display:flex;flex-wrap:wrap;gap:10px;align-items:end;margin-top:12px}
.simulation input{display:block;width:145px}
.simulation input[type=file]{width:auto;max-width:100%}
.simulation :is(input,select,button){padding:8px;border-radius:6px;border:1px solid #94a3b8}
.simulation h3{font-size:1em;margin:0 0 8px}
.simulation h4{font-size:.95em;margin:10px 0 6px}
.simulation .hint{color:light-dark(#64748b,#94a3b8);font-size:.9em;line-height:1.55;margin:0}
.simulation .warning{color:light-dark(#b45309,#fbbf24);margin:0}
.ledger-actions,.account-row,.head-controls{display:flex;flex-wrap:wrap;gap:8px 10px;align-items:center}
.sort-label{display:inline-flex;align-items:center;gap:6px;font-size:13px;color:var(--muted)}
.account-panel,.holdings,.closed,.analytics,.import-panel,.archives{padding-top:10px;border-top:1px solid var(--border,#e2e8f0)}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(145px,1fr));gap:8px 14px;margin:8px 0}
.metrics dt{font-size:.82em;color:var(--muted)}
.metrics dd{margin:2px 0 0;font-variant-numeric:tabular-nums;font-weight:600}
.section-head{display:flex;flex-wrap:wrap;gap:8px 10px;align-items:center;justify-content:space-between;margin-bottom:8px}
.table-wrap{overflow-x:auto}
table{border-collapse:collapse;width:100%;min-width:860px;font-size:.9em}
th,td{padding:8px 8px;border-bottom:1px solid var(--border,#e2e8f0);text-align:right;white-space:nowrap;font-variant-numeric:tabular-nums}
th:first-child,td:first-child{text-align:left}
.stock-cell strong{display:block;color:var(--ink)}
.stock-cell small{display:block;color:var(--muted);font-size:11.5px}
.frozen-tag{margin-left:4px;font-size:11px;padding:1px 4px;border-radius:4px;background:color-mix(in srgb,#d97706 16%,transparent);color:light-dark(#9a3412,#fdba74)}
.op-cell{display:flex;align-items:center;justify-content:flex-end;gap:5px}
.mini-btn{padding:4px 9px!important;min-height:30px;font-size:12px!important;border-radius:6px;cursor:pointer;font-weight:600}
.mini-btn.buy{border-color:var(--rise-color,#d93025);background:var(--rise-bg,color-mix(in srgb,#d93025 8%,var(--surface)));color:var(--rise-color,#d93025)}
.mini-btn.sell{border-color:var(--fall-color,#188038);background:var(--fall-bg,color-mix(in srgb,#188038 8%,var(--surface)));color:var(--fall-color,#188038)}
.mini-btn:disabled{opacity:.45;cursor:not-allowed}
.op-link{font-size:12px;color:var(--accent);text-decoration:none;padding:0 4px}
.op-link:hover{text-decoration:underline}
.filter-bar{display:flex;flex-wrap:wrap;gap:8px 12px;align-items:end;padding:10px 12px;border:1px solid var(--border,#e2e8f0);border-radius:10px;background:var(--canvas)}
.filter-bar label{display:flex;flex-direction:column;gap:4px;font-size:12.5px;color:var(--muted)}
.filter-bar input,.filter-bar select{min-height:36px;padding:4px 8px;width:auto;min-width:110px}
.quote-date{font-size:.82em;color:var(--muted)}
.trades{line-height:1.8;padding-left:20px}
.trades li.voided{color:var(--muted);text-decoration:line-through}
.trades li.voided button{display:none}
.archive-list li{margin:6px 0;line-height:1.7}
.import-errors{color:light-dark(#b45309,#fbbf24);line-height:1.7}
.file-label{display:flex;flex-direction:column;gap:4px}
.fee-helper{flex-basis:100%;margin:4px 0}
.fee-helper summary{font-weight:600;cursor:pointer}
.fee-grid{display:flex;flex-wrap:wrap;gap:10px;align-items:end;margin:8px 0}
.analytics figure{margin:8px 0}
.analytics figcaption{font-size:.85em;color:var(--muted);margin-bottom:4px}
.tone-rise{color:var(--rise-color,#d93025)!important}
.tone-fall{color:var(--fall-color,#188038)!important}
.tone-flat{color:var(--muted)!important}
.simulation-guide{margin:20px 0;border:1px solid var(--border,#cbd5e1);border-radius:8px;padding:12px 16px;line-height:1.7}
.simulation-guide summary{font-weight:bold;cursor:pointer}
.simulation-guide .boundary{margin:10px 0;padding:10px 12px;border-left:3px solid #d5b566;background:light-dark(#fffaf0,#2a2418)}
.simulation-guide h3{font-size:1em;margin:14px 0 6px}
.simulation-guide ol,.simulation-guide ul{margin:6px 0;padding-left:22px}
.simulation-guide li{margin:4px 0}
.simulation-guide .example{margin:10px 0;padding:8px 10px;border-radius:6px;background:light-dark(#f1f5f9,#1f2a38)}
@media(max-width:640px){
 .hero-sub,.hero-bottom{grid-template-columns:1fr 1fr}
 .hero-value{font-size:23px}
 .book-tabs button{padding:5px 9px;font-size:12.5px}
}
</style>
