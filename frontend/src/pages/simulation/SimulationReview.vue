<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,reactive,ref,watch} from 'vue'
import {getSimulationTrades,linkSimulationTradePrediction,unlinkSimulationTradePrediction} from '../../api/simulation'
import {prediction,predictionHistory,type PredictionRecord} from '../../api/predictions'
import {verificationHistory,type VerificationHistory} from '../../api/verifications'
import {summaries,type Summary} from '../../api/market'
import {fetchStockNames,formatStockName} from '../../components/stockNames'
import {verificationState} from '../prediction/verificationState'
import ReviewComparisonChart from './ReviewComparisonChart.vue'
import type {Trade} from '../../components/userTools'
import {
 EMPTY_REVIEW_FILTER,
 effectiveLinkKind,
 errorComparison,
 groupLedgerBreakdown,
 groupPnl,
 linkedGroups,
 linkKindInfo,
 matchesStockQuery,
 matchesVerificationFilter,
 rankCandidatePredictions,
 timingFlags,
 tradeHoldingWindow,
 unlinkedTrades,
 verificationCounts,
 type LinkedTradeGroup,
 type PredictionLinkKind,
 type ReviewFilterState,
} from '../../components/predictionReview'

const props=defineProps<{owner:string;focusPrediction?:string}>()
interface RemoteState{
 prediction:PredictionRecord|null
 predictionLoading:boolean
 predictionError:string
 verification:VerificationHistory|null
 verificationLoading:boolean
 verificationError:string
}
interface CandidateEntry{
 record:PredictionRecord
 kind:PredictionLinkKind
 verification:VerificationHistory|null
 verifiedCount:number|null
 verificationLoading:boolean
}

const rows=ref<Trade[]>([])
const loading=ref(false),error=ref(''),actionMsg=ref(''),actionErr=ref('')
const remote=reactive<Record<string,RemoteState>>({})
const stockNames=ref<Map<string,string>>(new Map())
const quotes=reactive<Record<string,Summary>>({})
const expandedMap=reactive<Record<string,boolean>>({})
const filters=reactive<ReviewFilterState>({...EMPTY_REVIEW_FILTER})

// 关联弹窗状态
const linkingTrade=ref<Trade|null>(null)
const candidateLoading=ref(false),candidateError=ref('')
const candidates=ref<CandidateEntry[]>([])
const hiddenOrFailedNote=ref('')
const selectedCandidateId=ref('')
const linkReason=ref('')
const linkSubmitting=ref(false),linkSubmitError=ref('')
const unlinkBusySeq=ref<number|null>(null)
const unlinkConfirmSeq=ref<number|null>(null)
const linkDialogRef=ref<HTMLElement|null>(null)
let prevFocus:HTMLElement|null=null
let generation=0,candidateSeq=0

const isWide=typeof window!=='undefined'&&!window.matchMedia?.('(max-width: 720px)')?.matches
const storageKey=computed(()=>`aistock:sim-review:${props.owner}`)

function restoreUiState(){
 if(typeof window==='undefined'||!props.owner)return
 try{
  const raw=window.sessionStorage.getItem(storageKey.value)
  if(!raw)return
  const parsed=JSON.parse(raw) as {filters?:Partial<ReviewFilterState>;expanded?:Record<string,boolean>}
  if(parsed.filters){
   filters.stock=typeof parsed.filters.stock==='string'?parsed.filters.stock:''
   filters.dateFrom=typeof parsed.filters.dateFrom==='string'?parsed.filters.dateFrom:''
   filters.dateTo=typeof parsed.filters.dateTo==='string'?parsed.filters.dateTo:''
   filters.linkStatus=parsed.filters.linkStatus??'all'
   filters.verification=parsed.filters.verification??'all'
  }
  for(const k of Object.keys(expandedMap))delete expandedMap[k]
  if(parsed.expanded&&typeof parsed.expanded==='object'){
   for(const [k,v] of Object.entries(parsed.expanded))if(typeof v==='boolean')expandedMap[k]=v
  }
 }catch{/* ignore storage errors */}
}

function saveUiState(){
 if(typeof window==='undefined'||!props.owner)return
 try{
  window.sessionStorage.setItem(storageKey.value,JSON.stringify({filters:{...filters},expanded:{...expandedMap}}))
 }catch{/* ignore storage errors */}
}

watch([filters,expandedMap],()=>{saveUiState()},{deep:true})

function isExpanded(key:string,defaultOpen=false){
 return key in expandedMap?!!expandedMap[key]:defaultOpen
}
function onToggle(key:string,event:Event){
 const el=event.target as HTMLDetailsElement|null
 if(!el)return
 expandedMap[key]=el.open
}

const allGroups=computed(()=>linkedGroups(rows.value))
const allUnlinked=computed(()=>unlinkedTrades(rows.value))
const linkedTradeCount=computed(()=>allGroups.value.reduce((n,g)=>n+g.trades.length,0))
const activeFilterCount=computed(()=>{
 let count=0
 if(filters.stock.trim())count++
 if(filters.dateFrom)count++
 if(filters.dateTo)count++
 if(filters.linkStatus!=='all')count++
 if(filters.verification!=='all')count++
 return count
})

const filteredUnlinked=computed(()=>{
 if(filters.linkStatus==='linked'||filters.linkStatus==='BASIS'||filters.linkStatus==='UNCERTAIN'||filters.linkStatus==='POST_HOC')return []
 if(filters.verification!=='all')return []
 return allUnlinked.value.filter(t=>{
  if(!matchesStockQuery(t.id,stockNames.value.get(t.id),filters.stock))return false
  if(filters.dateFrom&&t.date<filters.dateFrom)return false
  if(filters.dateTo&&t.date>filters.dateTo)return false
  return true
 })
})

const filteredGroups=computed(()=>{
 if(filters.linkStatus==='unlinked')return []
 return allGroups.value.filter(g=>{
  if(!matchesStockQuery(g.stock,stockNames.value.get(g.stock),filters.stock))return false
  if(filters.dateFrom&&!g.trades.some(t=>t.date>=filters.dateFrom))return false
  if(filters.dateTo&&!g.trades.some(t=>t.date<=filters.dateTo))return false
  if(filters.linkStatus==='BASIS'||filters.linkStatus==='UNCERTAIN'||filters.linkStatus==='POST_HOC'){
   if(effectiveLinkKind(g,firstTarget(g))!==filters.linkStatus)return false
  }
  if(filters.verification!=='all'){
   if(!matchesVerificationFilter(vCounts(g),filters.verification))return false
  }
  return true
 })
})

function resetFilters(){
 Object.assign(filters,EMPTY_REVIEW_FILTER)
}

function entry(id:string){
 if(!remote[id])remote[id]={prediction:null,predictionLoading:false,predictionError:'',verification:null,verificationLoading:false,verificationError:''}
 return remote[id]!
}
function stockLabel(code:string){return formatStockName(code,stockNames.value)}
function shortId(value:string){return value.length>13?value.slice(0,8)+'…':value}
function yuan(fen:number){return (fen/100).toFixed(2)}
function signedYuan(fen:number){
 const sign=fen>0?'+':fen<0?'-':''
 const abs=Math.abs(fen)
 return sign+Math.trunc(abs/100).toLocaleString('zh-CN')+'.'+String(abs%100).padStart(2,'0')+' 元'
}
function formatTime(value:string|null|undefined){
 if(!value)return '未记录'
 const d=new Date(value)
 return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{hour12:false,timeZone:'Asia/Shanghai'})
}
function tradeTimeLabel(trade:Trade){
 if(trade.tradeSource==='ORDER'||trade.orderCreatedAt||trade.filledAt){
  const parts:string[]=[]
  if(trade.filledAt)parts.push(`成交 ${formatTime(trade.filledAt)}`)
  else parts.push(`成交日 ${trade.date}`)
  if(trade.orderCreatedAt)parts.push(`下单 ${formatTime(trade.orderCreatedAt)}`)
  return parts.join(' · ')
 }
 return `${trade.date}（手工流水，仅日期）`
}
function percent(value:number|null){return value==null?'暂无可比较数据':value.toFixed(2)+'%'}
function shortQty(qty:number){return qty>0?'买入 '+qty+' 股':'卖出 '+(-qty)+' 股'}

async function loadMetadata(codes:string[],token:number){
 const unique=[...new Set(codes.filter(Boolean))]
 if(!unique.length)return
 try{
  const fetched=await fetchStockNames(unique)
  if(token!==generation)return
  if(fetched.size){
   const next=new Map(stockNames.value)
   for(const [k,v] of fetched)next.set(k,v)
   stockNames.value=next
  }
 }catch{/* fallback to code */}
 try{
  const list=await summaries(unique.slice(0,100))
  if(token!==generation||!Array.isArray(list))return
  for(const q of list){
   quotes[q.instrumentId]=q
   if(q.displayNameVerified&&q.displayName&&q.displayName!==q.instrumentId){
    stockNames.value.set(q.instrumentId,q.displayName)
   }
  }
 }catch{/* optional fallback quote */}
}

async function loadRows(){
 const token=++generation
 loading.value=true;error.value=''
 for(const key of Object.keys(remote))delete remote[key]
 rows.value=[]
 try{
  const data=await getSimulationTrades()
  if(token!==generation)return
  rows.value=data
  void loadMetadata(data.map(r=>r.id),token)
  await nextTick()
  if(props.focusPrediction&&allGroups.value.some(g=>g.predictionId===props.focusPrediction)){
   document.getElementById('review-'+props.focusPrediction)?.scrollIntoView?.({block:'start'})
  }
 }catch(e){
  if(token===generation)error.value=(e as Error).message+' 未能读取模拟账本，请稍后重试。'
 }finally{if(token===generation)loading.value=false}
}

async function loadPrediction(id:string,token=generation){
 const state=entry(id)
 if(state.predictionLoading)return
 state.predictionLoading=true;state.predictionError=''
 try{
  const record=await prediction(id)
  if(token!==generation||!remote[id])return
  state.prediction=record
 }catch(e){
  if(token===generation&&remote[id])state.predictionError=(e as Error).message||'预测服务暂不可用'
 }finally{if(remote[id])state.predictionLoading=false}
}
async function loadVerification(id:string,token=generation){
 const state=entry(id)
 if(state.verificationLoading)return
 state.verificationLoading=true;state.verificationError=''
 try{
  const result=await verificationHistory(id)
  if(token!==generation||!remote[id])return
  state.verification=result
 }catch(e){
  if(token===generation&&remote[id])state.verificationError=(e as Error).message||'核验服务暂不可用'
 }finally{if(remote[id])state.verificationLoading=false}
}
function retryPrediction(id:string){const state=entry(id);state.predictionError='';void loadPrediction(id)}
function retryVerification(id:string){const state=entry(id);state.verificationError='';void loadVerification(id)}

function ensureRemote(ids:string[]){
 for(const id of ids){
  const state=remote[id]
  if(!state){void loadPrediction(id);void loadVerification(id);continue}
  if(!state.prediction&&!state.predictionLoading&&!state.predictionError)void loadPrediction(id)
  if(!state.verification&&!state.verificationLoading&&!state.verificationError)void loadVerification(id)
 }
}
watch(()=>allGroups.value.map(g=>g.predictionId).join(','),()=>{ensureRemote(allGroups.value.map(g=>g.predictionId))},{flush:'post'})
watch(()=>props.owner,()=>{restoreUiState();closeLinkModal(false);void loadRows()},{flush:'sync'})
onMounted(()=>{
 restoreUiState()
 window.addEventListener('keydown',onGlobalKeydown)
 void loadRows()
})
onUnmounted(()=>{
 generation++
 candidateSeq++
 window.removeEventListener('keydown',onGlobalKeydown)
})

function points(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state)return []
 return state.verification?.current?.result.points??state.verification?.expectedPoints??[]
}
function comparison(group:LinkedTradeGroup){return errorComparison(points(group))}
function vCounts(group:LinkedTradeGroup){return verificationCounts(points(group))}
function pnl(group:LinkedTradeGroup){try{return groupPnl(group.trades,points(group))}catch{return null}}
function breakdown(group:LinkedTradeGroup){
 const q=quotes[group.stock]
 return groupLedgerBreakdown(group.trades,rows.value,points(group),q?.state==='AVAILABLE'?{close:q.close,asOf:q.lastTradeDate}:null)
}
function holding(group:LinkedTradeGroup){return tradeHoldingWindow(group.trades,points(group))}
function pnlFen(group:LinkedTradeGroup){return pnl(group)?.pnlFen??null}
function pnlQty(group:LinkedTradeGroup){return pnl(group)?.qty??0}
function pnlNetCash(group:LinkedTradeGroup){return pnl(group)?.netCashFen??0}
function pnlLatestFen(group:LinkedTradeGroup){return pnl(group)?.latestActualFen??0}
function pnlLatestDate(group:LinkedTradeGroup){return pnl(group)?.latestDate??''}
function displayPnlFen(group:LinkedTradeGroup){
 const b=breakdown(group)
 if(b.status==='CLOSED')return b.realizedPnlFen
 const legacy=pnlFen(group)
 return legacy??b.floatingPnlFen
}
function pnlClass(val:number|null){return val==null?'':val>0?'up':val<0?'down':''}
function artifact(group:LinkedTradeGroup){return remote[group.predictionId]?.prediction?.modelSnapshot?.artifactId??''}
function predCreatedAt(group:LinkedTradeGroup){return group.predictionCreatedAt??remote[group.predictionId]?.prediction?.createdAt??null}
function firstTarget(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 return state?.prediction?.snapshot?.prediction.points?.[0]?.targetDate??state?.verification?.expectedPoints?.[0]?.targetDate??null
}
function flags(group:LinkedTradeGroup){
 return timingFlags(group.recordedAt,group.trades.map(t=>t.date),firstTarget(group))
}
function badgeInfo(group:LinkedTradeGroup){
 const kind=group.linkKind
 const f=flags(group)
 if(kind==='BASIS'||kind==='UNCERTAIN'||kind==='POST_HOC')return linkKindInfo(kind,f)
 return linkKindInfo(null,f)
}
function progress(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state)return {loading:true,error:false,verified:0}
 if(state.verificationError&&!state.verification)return {loading:false,error:true,verified:0}
 if(!state.verification)return {loading:true,error:false,verified:0}
 return {loading:false,error:false,verified:vCounts(group).verified}
}
function referencePoints(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state?.prediction||state.prediction.hidden)return []
 return state.prediction.snapshot?.prediction.points??[]
}
function isHidden(group:LinkedTradeGroup){return remote[group.predictionId]?.prediction?.hidden===true}
function pointStatusLabel(p:{state:string;targetDate?:string},group:LinkedTradeGroup){
 const cutoff=remote[group.predictionId]?.verification?.cutoffDate??null
 return verificationState(p.state,p.targetDate??'',cutoff,false)
}
function verificationText(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state?.verification)return ''
 const counts=vCounts(group)
 const parts=[`已核验 ${counts.verified}/5 天`]
 if(counts.waiting)parts.push(`待核验/待发布 ${counts.waiting} 天`)
 if(counts.failed)parts.push(`核验失败/缺失 ${counts.failed} 天`)
 if(counts.suspended)parts.push(`停牌 ${counts.suspended} 天`)
 return parts.join(' · ')+(counts.verified>=5?'，核验完成。':'（仅使用已有实际行情的日期计算误差）。')
}

// ---------- 第一阶段：待关联交易 -> 候选预测弹窗 ----------
function onGlobalKeydown(event:KeyboardEvent){
 if(event.key==='Escape'&&linkingTrade.value)closeLinkModal()
}

async function openLinkModal(trade:Trade){
 if(trade.seq==null)return
 prevFocus=document.activeElement instanceof HTMLElement?document.activeElement:null
 linkingTrade.value=trade
 candidateLoading.value=true
 candidateError.value=''
 hiddenOrFailedNote.value=''
 candidates.value=[]
 selectedCandidateId.value=trade.prediction?.predictionId??''
 linkReason.value=trade.prediction?.reason??''
 linkSubmitError.value=''
 await nextTick()
 linkDialogRef.value?.focus()

 const seq=++candidateSeq
 try{
  const allItems:PredictionRecord[]=[]
  for(let page=1;page<=5;page++){
   const res=await predictionHistory(page,trade.id)
   if(seq!==candidateSeq)return
   allItems.push(...(res.items||[]))
   if(page*res.size>=res.total||!res.items?.length)break
  }
  const sameStock=allItems.filter(r=>r.instrumentId===trade.id)
  const eligible=sameStock.filter(r=>r.state==='SUCCEEDED'&&!r.hidden&&!!r.snapshot?.prediction.points?.length)
  const excludedCount=sameStock.length-eligible.length
  if(excludedCount>0){
   hiddenOrFailedNote.value=`另有 ${excludedCount} 条同股记录因未成功或已隐藏，不能用于复盘关联。`
  }
  const ranked=rankCandidatePredictions(trade,eligible.map(r=>({
   ...r,
   predictionId:r.predictionId,
   createdAt:r.createdAt,
   originDate:r.snapshot?.input.originDate??null,
  })))
  candidates.value=ranked.map(({item,kind})=>({
   record:item,
   kind,
   verification:null,
   verifiedCount:null,
   verificationLoading:true,
  }))
  if(!selectedCandidateId.value&&candidates.value.length){
   selectedCandidateId.value=candidates.value[0]!.record.predictionId
  }
  // 并发补齐前 12 条候选的核验进度
  await Promise.allSettled(candidates.value.slice(0,12).map(async cand=>{
   try{
    const vh=await verificationHistory(cand.record.predictionId)
    if(seq!==candidateSeq)return
    const pts=vh.current?.result.points??vh.expectedPoints??[]
    cand.verification=vh
    cand.verifiedCount=pts.filter(p=>p.state==='VERIFIED').length
   }catch{
    if(seq===candidateSeq)cand.verifiedCount=null
   }finally{
    if(seq===candidateSeq)cand.verificationLoading=false
   }
  }))
  for(const cand of candidates.value.slice(12))cand.verificationLoading=false
 }catch(e){
  if(seq===candidateSeq)candidateError.value=(e as Error).message||'未能读取同股预测记录，请稍后重试。'
 }finally{
  if(seq===candidateSeq)candidateLoading.value=false
 }
}

function closeLinkModal(restoreFocus=true){
 candidateSeq++
 linkingTrade.value=null
 linkSubmitError.value=''
 linkSubmitting.value=false
 if(restoreFocus)void nextTick(()=>prevFocus?.focus())
}

const selectedCandidate=computed(()=>candidates.value.find(c=>c.record.predictionId===selectedCandidateId.value)??null)

async function confirmLink(){
 const trade=linkingTrade.value
 const cand=selectedCandidate.value
 if(!trade||trade.seq==null||!cand||linkSubmitting.value)return
 linkSubmitting.value=true
 linkSubmitError.value=''
 actionMsg.value='';actionErr.value=''
 try{
  const updated=await linkSimulationTradePrediction({
   seq:trade.seq,
   predictionId:cand.record.predictionId,
   reason:linkReason.value.trim()||undefined,
  })
  rows.value=updated
  delete remote[cand.record.predictionId]
  const label=linkKindInfo(cand.kind).label
  actionMsg.value=`已将 ${stockLabel(trade.id)}（${trade.date}）关联到预测 ${shortId(cand.record.predictionId)}，标记为「${label}」。成交数量、成本与盈亏保持原流水不变。`
  closeLinkModal()
  await nextTick()
  document.getElementById('review-'+cand.record.predictionId)?.scrollIntoView?.({block:'nearest'})
 }catch(e){
  linkSubmitError.value=(e as Error).message||'关联失败，原流水未修改，请稍后重试。'
 }finally{
  linkSubmitting.value=false
 }
}

async function confirmUnlink(trade:Trade){
 if(trade.seq==null||unlinkBusySeq.value!=null)return
 unlinkBusySeq.value=trade.seq
 actionMsg.value='';actionErr.value=''
 try{
  rows.value=await unlinkSimulationTradePrediction(trade.seq)
  unlinkConfirmSeq.value=null
  actionMsg.value=`已解除 ${stockLabel(trade.id)}（${trade.date}）的预测关联。资金、持仓和盈亏未受任何影响。`
 }catch(e){
  actionErr.value=(e as Error).message||'解除关联失败，请稍后重试。'
 }finally{
  unlinkBusySeq.value=null
 }
}
</script>

<template>
<section class="simulation-review" aria-label="预测模拟交易复盘" data-test="simulation-review">
 <p class="boundary">只读复盘与事后关联：将本人模拟成交流水与同股预测分开对照。模型表现与模拟交易盈亏分别展示；补链/解除关联仅改变复盘归属，绝不改动资金、持仓、成交成本或盈亏。不发起新预测、不调用 AI、不自动交易。</p>

 <div class="summary-strip" data-test="review-summary-strip">
  <div class="stat-pill"><span>待关联成交</span><b data-test="stat-unlinked-count">{{allUnlinked.length}} 笔</b></div>
  <div class="stat-pill"><span>关联预测数</span><b data-test="stat-linked-predictions">{{allGroups.length}} 条</b></div>
  <div class="stat-pill"><span>关联成交笔数</span><b data-test="stat-linked-trades">{{linkedTradeCount}} 笔</b></div>
  <div class="stat-pill muted-pill"><span>账本有效流水</span><b>{{rows.filter(r=>!r.voided).length}} 笔</b></div>
  <button type="button" class="refresh-btn" :disabled="loading" @click="loadRows">重新读取</button>
 </div>

 <p v-if="actionMsg" role="status" class="ok-banner" data-test="review-action-msg">{{actionMsg}}</p>
 <p v-if="actionErr" role="alert" class="error">{{actionErr}}</p>

 <section class="filter-bar" aria-label="复盘筛选条件" data-test="review-filter-bar">
  <label class="filter-field filter-stock">
   <span>股票</span>
   <input v-model="filters.stock" type="text" placeholder="名称或代码，如 茅台 / SH600519" data-test="filter-stock">
  </label>
  <label class="filter-field">
   <span>起始日期</span>
   <input v-model="filters.dateFrom" type="date" data-test="filter-date-from">
  </label>
  <label class="filter-field">
   <span>截止日期</span>
   <input v-model="filters.dateTo" type="date" data-test="filter-date-to">
  </label>
  <label class="filter-field">
   <span>关联状态</span>
   <select v-model="filters.linkStatus" data-test="filter-link-status">
    <option value="all">全部</option>
    <option value="unlinked">仅看待关联</option>
    <option value="linked">仅看已关联</option>
    <option value="BASIS">交易依据</option>
    <option value="UNCERTAIN">时间顺序待确认</option>
    <option value="POST_HOC">事后对照</option>
   </select>
  </label>
  <label class="filter-field">
   <span>核验进度</span>
   <select v-model="filters.verification" data-test="filter-verification">
    <option value="all">全部</option>
    <option value="complete">已核验 5/5</option>
    <option value="partial">部分核验 1–4/5</option>
    <option value="waiting">待核验 0/5</option>
    <option value="issue">含缺失/失败/停牌</option>
   </select>
  </label>
  <button v-if="activeFilterCount" type="button" class="reset-btn" data-test="filter-reset" @click="resetFilters">清空筛选（{{activeFilterCount}}）</button>
 </section>

 <p v-if="loading" role="status">正在读取模拟账本…</p>
 <p v-else-if="error" role="alert" class="error" data-test="review-error">{{error}} <button type="button" @click="loadRows">重试</button></p>
 <template v-else>
  <!-- 第一阶段：待关联交易列表 -->
  <section v-if="filteredUnlinked.length" class="unlinked-section" aria-label="待关联模拟交易" data-test="unlinked-section">
   <header class="section-head">
    <h2 data-test="unlinked-heading">{{filteredUnlinked.length}} 笔交易待关联</h2>
    <p class="hint">优先推荐同一股票、下单前已生成的预测。由你确认后建立关联，成交金额和盈亏始终以原流水为准。</p>
   </header>
   <ul class="unlinked-list">
    <li v-for="t in filteredUnlinked" :key="t.seq??`${t.id}-${t.date}-${t.price}`" class="unlinked-row" data-test="unlinked-trade-row">
     <div class="unlinked-main">
      <strong>{{stockLabel(t.id)}}</strong>
      <span class="side-chip" :class="t.qty>0?'buy':'sell'">{{shortQty(t.qty)}}</span>
      <span class="price-text">成交价 {{yuan(t.price)}} 元 · 费用 {{yuan(t.fee)}} 元</span>
      <span class="source-chip">{{t.tradeSource==='ORDER'||t.orderId?'委托成交':'手工流水'}}</span>
     </div>
     <div class="unlinked-meta">
      <span>{{tradeTimeLabel(t)}}</span>
      <span v-if="t.note"> · 备注：{{t.note}}</span>
     </div>
     <div class="unlinked-actions">
      <button type="button" class="link-btn" :disabled="t.seq==null" :data-test="'link-trade-'+t.seq" data-role="link-trade-btn" @click="openLinkModal(t)">关联预测</button>
     </div>
    </li>
   </ul>
  </section>

  <!-- 全部为空 -->
  <p v-if="!allGroups.length&&!allUnlinked.length" class="empty" data-test="review-empty">
   当前账本暂无有效模拟交易。可在 <router-link to="/predictions">预测记录</router-link> 或预测详情发起模拟委托，或前往模拟账本登记成交后回来复盘。
  </p>
  <p v-else-if="!filteredGroups.length&&!filteredUnlinked.length" class="empty" data-test="review-filter-empty">
   没有符合当前筛选条件的交易或复盘记录。<button type="button" @click="resetFilters">清空筛选</button>
  </p>

  <!-- 第二阶段：预测复盘卡片 -->
  <article v-for="g in filteredGroups" :key="g.predictionId" :id="'review-'+g.predictionId" class="review-card" :class="{focused:g.predictionId===focusPrediction}" data-test="review-card">
   <header class="card-head">
    <div>
     <h3>{{stockLabel(g.stock)}} · 预测 <span :title="g.predictionId">{{shortId(g.predictionId)}}</span></h3>
     <p class="hint">同一预测关联 {{g.trades.length}} 笔模拟成交，合并在本卡展示；模型误差与交易盈亏分别计算。</p>
    </div>
    <span class="timing" :class="{warn:badgeInfo(g).warn}" data-test="review-timing">{{badgeInfo(g).label}}</span>
   </header>

   <p v-if="badgeInfo(g).warn" class="flag" data-test="review-backfill-flag">{{badgeInfo(g).desc}}</p>

   <div v-if="remote[g.predictionId]?.predictionError" class="remote-error" role="alert" data-test="review-prediction-error">
    <span>预测服务读取失败：{{remote[g.predictionId]!.predictionError}}。已保存的模拟交易与登记信息不受影响。</span>
    <button type="button" data-test="review-retry-prediction" @click="retryPrediction(g.predictionId)">重试读取预测</button>
   </div>
   <p v-else-if="remote[g.predictionId]?.predictionLoading" role="status" class="hint">正在读取原预测记录…</p>
   <div v-if="remote[g.predictionId]?.verificationError" class="remote-error" role="alert" data-test="review-verification-error">
    <span>核验记录读取失败：{{remote[g.predictionId]!.verificationError}}。模拟交易已保存；模型/基线误差需读取核验后计算。</span>
    <button type="button" data-test="review-retry-verification" @click="retryVerification(g.predictionId)">重试读取核验</button>
   </div>

   <div v-if="isHidden(g)" class="remote-error" role="status" data-test="review-hidden-notice">
    <span>原预测记录已隐藏：保留已保存的预测编号、原点、版本与理由，不再展示预测明细与误差对照。</span>
   </div>

   <!-- 首屏三问：手机端通过 CSS order 优先展示核验进度与交易盈亏 -->
   <div class="questions-grid" :class="{hidden:isHidden(g)}">
    <!-- 问题 1：当时预测了什么？ -->
    <section class="q-box q-forecast" data-test="review-q-forecast">
     <h4>当时预测了什么？</h4>
     <dl class="compact-dl">
      <div><dt>预测生成时间</dt><dd>{{formatTime(predCreatedAt(g))}}</dd></div>
      <div><dt>预测原点</dt><dd>{{g.originDate||'未保存'}}</dd></div>
     </dl>
     <div v-if="referencePoints(g).length" class="target-chips" aria-label="五个目标交易日">
      <span v-for="p in referencePoints(g)" :key="p.step" class="date-chip">T+{{p.step}} {{p.targetDate.slice(5)}}</span>
     </div>
     <p v-else-if="!isHidden(g)" class="hint">等待读取五个目标交易日…</p>
    </section>

    <!-- 问题 2：后来预测得怎么样？ -->
    <section v-if="!isHidden(g)" class="q-box q-accuracy" data-test="review-q-accuracy">
     <h4>后来预测得怎么样？（模型表现）</h4>
     <div class="progress" data-test="review-progress">
      <div class="bar" role="progressbar" aria-label="核验进度" aria-valuemin="0" aria-valuemax="5" :aria-valuenow="progress(g).verified">
       <span :style="{width:(progress(g).verified/5*100)+'%'}"></span>
      </div>
      <span>{{progress(g).loading?'正在读取核验进度…':progress(g).error?'核验进度暂不可用':verificationText(g)}}</span>
     </div>
     <div class="compare" data-test="review-compare">
      <div class="metric-cell">
       <span class="label">模型平均误差</span>
       <b data-test="review-model-error">{{comparison(g).modelPercent==null?'暂无可比较数据':percent(comparison(g).modelPercent)}}</b>
      </div>
      <div class="metric-cell">
       <span class="label">不变价基线误差</span>
       <b data-test="review-baseline-error">{{comparison(g).baselinePercent==null?'暂无可比较数据':percent(comparison(g).baselinePercent)}}</b>
      </div>
     </div>
     <p class="hint">仅统计同一批 {{comparison(g).count}} 个已核验且同时有模型与基线值的日期（误差 ÷ 预测原点收盘价）。</p>
    </section>

    <!-- 问题 3：我的模拟交易赚亏多少？ -->
    <section class="q-box q-pnl" data-test="review-q-pnl">
     <h4>我的模拟交易赚亏多少？（账本盈亏）</h4>
     <div class="pnl-hero">
      <template v-if="displayPnlFen(g)!=null">
       <b :class="pnlClass(displayPnlFen(g))" data-test="review-sim-pnl">{{signedYuan(displayPnlFen(g)!)}}</b>
       <span class="pnl-kind">{{breakdown(g).status==='CLOSED'?'已实现盈亏':'浮动盈亏'}}</span>
      </template>
      <template v-else>
       <b data-test="review-sim-pnl">待核验后计算</b>
       <span class="pnl-kind">尚无已核验收盘价</span>
      </template>
     </div>
     <p class="hint" data-test="review-pnl-formula">
      <template v-if="pnlFen(g)!=null">
       净股数 {{pnlQty(g)}} 股 × 最新已核验价 {{yuan(pnlLatestFen(g))}} 元（{{pnlLatestDate(g)}}） + 净现金流 {{signedYuan(pnlNetCash(g))}}；费用合计 {{yuan(breakdown(g).totalFeeFen)}} 元。
      </template>
      <template v-else-if="breakdown(g).status==='CLOSED'">
       已清仓：卖出金额 {{yuan(breakdown(g).sellAmountFen)}} 元，累计费用 {{yuan(breakdown(g).totalFeeFen)}} 元<span v-if="breakdown(g).usesPriorLedgerCost">（含关联前账本买入成本）</span>。
      </template>
      <template v-else-if="breakdown(g).floatingPnlFen!=null">
       按最近行情 {{yuan(breakdown(g).latestPriceFen!)}} 元（{{breakdown(g).latestPriceDate||'最新'}}）估算浮动盈亏，费用已计入。
      </template>
      <template v-else>尚无已核验的实际收盘价；未到期不估算模拟盈亏。</template>
     </p>
     <ol class="trades" data-test="review-trades">
      <li v-for="t in g.trades" :key="t.seq??`${t.id}-${t.date}-${t.price}`">
       <div class="trade-line">
        <span><b>{{shortQty(t.qty)}}</b> · 成交价 {{yuan(t.price)}} 元 · 费用 {{yuan(t.fee)}} 元</span>
        <span class="trade-time">{{tradeTimeLabel(t)}}<span v-if="t.note"> · {{t.note}}</span></span>
       </div>
       <div v-if="t.seq!=null" class="trade-ops">
        <button type="button" class="mini-btn" :data-test="'change-link-'+t.seq" @click="openLinkModal(t)">更正关联</button>
        <template v-if="unlinkConfirmSeq===t.seq">
         <span class="unlink-warn">解除后资金与盈亏不变</span>
         <button type="button" class="mini-btn danger" :disabled="unlinkBusySeq===t.seq" :data-test="'confirm-unlink-'+t.seq" @click="confirmUnlink(t)">确认解除</button>
         <button type="button" class="mini-btn" @click="unlinkConfirmSeq=null">取消</button>
        </template>
        <button v-else type="button" class="mini-btn" :data-test="'unlink-trade-'+t.seq" @click="unlinkConfirmSeq=t.seq!">解除关联</button>
       </div>
      </li>
     </ol>
    </section>
   </div>

   <!-- 按需展开：图表、逐日明细、版本依据 -->
   <div class="detail-stack">
    <details v-if="!isHidden(g)&&points(g).length" :open="isExpanded('chart-'+g.predictionId,isWide)" @toggle="onToggle('chart-'+g.predictionId,$event)">
     <summary>查看五日预测与实际走势对照图（含实际持有区间）</summary>
     <ReviewComparisonChart :points="points(g)" :holding="holding(g)"/>
    </details>

    <details v-if="!isHidden(g)&&points(g).length" :open="isExpanded('daily-'+g.predictionId,false)" @toggle="onToggle('daily-'+g.predictionId,$event)">
     <summary>查看逐日核验明细（待发布行情、核验失败、已核验分开显示）</summary>
     <div class="table-scroll" tabindex="0" role="region" aria-label="逐日核验明细">
      <table class="daily-table">
       <thead>
        <tr><th>目标日</th><th>参考价</th><th>实际收盘</th><th>模型归一化误差</th><th>不变价基线误差</th><th>状态</th></tr>
       </thead>
       <tbody>
        <tr v-for="p in points(g)" :key="p.targetDate??p.step">
         <td>{{p.targetDate||'T+'+p.step}}</td>
         <td>{{p.referencePrice??'—'}}</td>
         <td>{{p.state==='VERIFIED'&&p.actualPrice?p.actualPrice:'—'}}</td>
         <td>{{p.state==='VERIFIED'&&p.normalizedAbsoluteError?(Number(p.normalizedAbsoluteError)*100).toFixed(2)+'%':'—'}}</td>
         <td>{{p.state==='VERIFIED'&&p.baselineNormalizedAbsoluteError?(Number(p.baselineNormalizedAbsoluteError)*100).toFixed(2)+'%':'—'}}</td>
         <td><span class="state-chip" :class="p.state.toLowerCase()">{{pointStatusLabel(p,g)}}</span></td>
        </tr>
       </tbody>
      </table>
     </div>
    </details>

    <details :open="isExpanded('meta-'+g.predictionId,false)" @toggle="onToggle('meta-'+g.predictionId,$event)">
     <summary>查看原预测元数据、模型版本与个人理由</summary>
     <dl class="meta" data-test="review-saved-meta">
      <div><dt>预测原点</dt><dd>{{g.originDate||'未保存'}}</dd></div>
      <div><dt>模型版本</dt><dd :title="g.modelVersionId||''">{{g.modelVersionId?shortId(g.modelVersionId):'未保存'}}<span v-if="artifact(g)" class="sub"> · {{artifact(g)}}</span></dd></div>
      <div><dt>个人理由</dt><dd>{{g.reason||'未填写'}}</dd></div>
      <div><dt>登记时间（服务端）</dt><dd>{{formatTime(g.recordedAt)}}<span v-if="flags(g).recordedDate" class="sub">（上海日期 {{flags(g).recordedDate}}）</span></dd></div>
     </dl>
     <div class="meta-links">
      <router-link :to="'/predictions?id='+g.predictionId">打开原预测详情 →</router-link>
      <router-link :to="'/market/'+g.stock">查看该股最新行情 →</router-link>
     </div>
    </details>
   </div>
  </article>
 </template>

 <!-- 关联/更正预测弹窗 -->
 <Teleport to="body">
  <div v-if="linkingTrade" class="modal-backdrop" data-test="link-prediction-modal" @mousedown.self="closeLinkModal()">
   <section ref="linkDialogRef" tabindex="-1" class="modal-panel" role="dialog" aria-modal="true" aria-labelledby="link-modal-title">
    <header class="modal-head">
     <div>
      <p class="eyebrow">复盘关联预测</p>
      <h2 id="link-modal-title">{{stockLabel(linkingTrade.id)}}</h2>
      <p class="hint">目标流水：{{shortQty(linkingTrade.qty)}} · 成交价 {{yuan(linkingTrade.price)}} 元 · {{tradeTimeLabel(linkingTrade)}}</p>
     </div>
     <button type="button" class="close-btn" aria-label="关闭关联弹窗" @click="closeLinkModal()">×</button>
    </header>

    <p v-if="candidateLoading" role="status" class="hint">正在查询同股已保存预测与核验进度…</p>
    <p v-else-if="candidateError" role="alert" class="error">{{candidateError}}</p>
    <template v-else>
     <p v-if="hiddenOrFailedNote" class="hint">{{hiddenOrFailedNote}}</p>
     <div v-if="!candidates.length" class="no-candidates" data-test="no-candidates">
      <p>当前账号暂无「{{stockLabel(linkingTrade.id)}}」已成功且未隐藏的五日预测，因此暂时无法建立复盘关联。</p>
      <div class="no-cand-links">
       <router-link to="/predictions" @click="closeLinkModal(false)">查看预测历史</router-link>
       <router-link :to="'/market/'+linkingTrade.id+'/predict'" @click="closeLinkModal(false)">为该股票准备新预测</router-link>
      </div>
     </div>
     <div v-else class="candidate-list" role="radiogroup" aria-label="选择同股预测">
      <label v-for="c in candidates" :key="c.record.predictionId" class="candidate-item" :class="{selected:selectedCandidateId===c.record.predictionId}" data-test="candidate-prediction-item">
       <input v-model="selectedCandidateId" type="radio" name="candidate-prediction" :value="c.record.predictionId">
       <div class="candidate-body">
        <div class="candidate-top">
         <strong>预测 {{shortId(c.record.predictionId)}}</strong>
         <span class="timing" :class="{warn:c.kind!=='BASIS'}">{{linkKindInfo(c.kind).label}}</span>
         <span class="progress-tag">
          {{c.verificationLoading?'核验查询中…':c.verifiedCount!=null?`已核验 ${c.verifiedCount}/5 天`:'核验暂不可用'}}
         </span>
        </div>
        <div class="candidate-meta">
         <span>生成时间 {{formatTime(c.record.createdAt)}}</span>
         <span>原点 {{c.record.snapshot?.input.originDate||'未知'}}</span>
        </div>
        <div class="target-chips">
         <span v-for="p in c.record.snapshot?.prediction.points||[]" :key="p.step" class="date-chip">T+{{p.step}} {{p.targetDate.slice(5)}}</span>
        </div>
       </div>
      </label>
     </div>

     <label v-if="candidates.length" class="reason-field">
      <span>关联备注 / 理由（可选，最多 200 字）</span>
      <input v-model="linkReason" type="text" maxlength="200" placeholder="例如：下单前参考该五日预测，或事后对照偏差" data-test="link-reason-input">
     </label>
    </template>

    <p v-if="linkSubmitError" role="alert" class="error">{{linkSubmitError}}</p>
    <p class="hint">关联仅改变复盘归属，不会修改成交数量、成本、手续费或模拟盈亏；交易后生成的预测将自动标为「事后对照」。</p>
    <footer class="modal-actions">
     <button type="button" :disabled="linkSubmitting" @click="closeLinkModal()">取消</button>
     <button v-if="candidates.length" type="button" class="primary-btn" :disabled="!selectedCandidate||linkSubmitting" data-test="confirm-link-btn" @click="confirmLink">{{linkSubmitting?'正在保存…':'确认关联'}}</button>
    </footer>
   </section>
  </div>
 </Teleport>
</section>
</template>

<style scoped>
.simulation-review{color:var(--ink,#17253d);overflow-wrap:anywhere}
.boundary{margin:0 0 12px;padding:10px 12px;border-left:3px solid #d5b566;background:light-dark(#fffaf0,#2a2418);line-height:1.6;font-size:.93em}
.summary-strip{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin-bottom:12px}
.stat-pill{display:flex;align-items:baseline;gap:6px;padding:7px 12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;background:var(--surface,#fff);font-size:.9em}
.stat-pill span{color:var(--muted,#526179)}
.stat-pill b{font-variant-numeric:tabular-nums;font-size:1.05em}
.muted-pill{background:var(--canvas,#f4f7fb)}
.refresh-btn{margin-left:auto}
.ok-banner{margin:0 0 10px;padding:9px 12px;border-radius:8px;background:light-dark(#eefaf1,#1a2f22);color:light-dark(#176534,#8be28b);line-height:1.5}
.filter-bar{display:flex;flex-wrap:wrap;gap:8px 10px;align-items:flex-end;margin:0 0 14px;padding:10px 12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;background:var(--canvas,#f4f7fb)}
.filter-field{display:flex;flex-direction:column;gap:4px;font-size:.82em;color:var(--muted,#526179);min-width:128px;flex:1 1 130px}
.filter-field.filter-stock{min-width:210px;flex:1.8 1 220px}
.filter-field input,.filter-field select,.reason-field input{font:inherit;color:var(--ink,#17253d);background:var(--surface,#fff);border:1px solid var(--border,#dbe3ed);border-radius:8px;min-height:38px;padding:4px 9px}
.reset-btn{min-height:38px}
button{font:inherit;min-height:38px;padding:5px 12px;border-radius:8px;border:1px solid var(--border,#dbe3ed);background:var(--surface,#fff);color:inherit;cursor:pointer}
button:disabled{opacity:.55;cursor:not-allowed}
button:focus-visible,input:focus-visible,select:focus-visible,summary:focus-visible,a:focus-visible{outline:2px solid var(--accent,#315ed0);outline-offset:2px}
.unlinked-section{border:1px solid var(--border,#dbe3ed);border-radius:12px;padding:14px 16px;margin:0 0 16px;background:var(--surface,#fff)}
.section-head{display:flex;flex-wrap:wrap;align-items:baseline;justify-content:space-between;gap:6px 14px;margin-bottom:10px}
.section-head h2{margin:0;font-size:18px}
.unlinked-list{list-style:none;margin:0;padding:0;display:grid;gap:8px}
.unlinked-row{display:grid;grid-template-columns:1fr auto;gap:4px 12px;align-items:center;padding:10px 12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;background:var(--canvas,#f4f7fb)}
.unlinked-main{display:flex;flex-wrap:wrap;align-items:center;gap:6px 10px;grid-column:1}
.unlinked-meta{grid-column:1;font-size:.86em;color:var(--muted,#526179)}
.unlinked-actions{grid-column:2;grid-row:1 / span 2}
.side-chip{font-size:.82em;padding:2px 8px;border-radius:999px;font-weight:600}
.side-chip.buy{background:light-dark(#fdecec,#3b1d20);color:light-dark(#c0392b,#ff8a80)}
.side-chip.sell{background:light-dark(#eaf7ee,#183121);color:light-dark(#1e7e34,#8be28b)}
.source-chip{font-size:.78em;padding:2px 7px;border-radius:6px;background:light-dark(#e8eef7,#22334b);color:var(--muted,#526179)}
.price-text{font-size:.92em;font-variant-numeric:tabular-nums}
.link-btn,.primary-btn{background:var(--action-bg,var(--accent,#315ed0));color:#fff;border-color:transparent;font-weight:600}
.review-card{border:1px solid var(--border,#dbe3ed);border-radius:12px;padding:16px;margin:14px 0;background:var(--surface,#fff);scroll-margin-top:90px}
.review-card.focused{box-shadow:0 0 0 2px var(--accent,#315ed0)}
.card-head{display:flex;flex-wrap:wrap;gap:10px;align-items:flex-start;justify-content:space-between;margin-bottom:8px}
h3{margin:0;font-size:17px}
.hint{color:var(--muted,#526179);font-size:.86em;line-height:1.5;margin:3px 0 0;display:block}
.timing{font-size:.82em;padding:4px 10px;border-radius:999px;background:light-dark(#eef3fb,#22334b);color:var(--ink,#17253d);white-space:normal}
.timing.warn{background:light-dark(#fff3d6,#3b2f17);color:light-dark(#8a5300,#ffd28a)}
.flag{margin:8px 0;padding:8px 10px;border-radius:8px;background:light-dark(#fff3d6,#3b2f17);color:light-dark(#8a5300,#ffd28a);line-height:1.55;font-size:.9em}
.remote-error{display:flex;flex-wrap:wrap;gap:10px;align-items:center;justify-content:space-between;margin:10px 0;padding:10px 12px;border:1px solid light-dark(#e0b7bc,#6b3a40);border-radius:8px;background:light-dark(#fff5f6,#2d1d1f);color:light-dark(#8c1d2a,#ffb3ba);line-height:1.55}
.questions-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin:10px 0}
.questions-grid.hidden{grid-template-columns:repeat(2,minmax(0,1fr))}
.q-box{display:flex;flex-direction:column;gap:8px;padding:12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;background:var(--canvas,#f4f7fb);min-width:0}
.q-box h4{margin:0;font-size:.92em;color:var(--muted,#526179);font-weight:700}
.compact-dl{display:grid;gap:6px;margin:0}
.compact-dl dt{font-size:.76em;color:var(--muted,#526179)}
.compact-dl dd{margin:1px 0 0;font-size:.93em;font-variant-numeric:tabular-nums}
.target-chips{display:flex;flex-wrap:wrap;gap:5px}
.date-chip{font-size:.78em;padding:2px 6px;border-radius:6px;background:var(--surface,#fff);border:1px solid var(--border,#dbe3ed);font-variant-numeric:tabular-nums}
.compare{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}
.metric-cell{display:flex;flex-direction:column;gap:2px;padding:8px 10px;border:1px solid var(--border,#dbe3ed);border-radius:8px;background:var(--surface,#fff)}
.metric-cell .label{font-size:.78em;color:var(--muted,#526179)}
.metric-cell b{font-size:18px;font-variant-numeric:tabular-nums}
.pnl-hero{display:flex;flex-wrap:wrap;align-items:baseline;gap:8px}
.pnl-hero b{font-size:21px;font-variant-numeric:tabular-nums}
.pnl-kind{font-size:.78em;padding:2px 8px;border-radius:999px;background:var(--surface,#fff);border:1px solid var(--border,#dbe3ed);color:var(--muted,#526179)}
.up{color:light-dark(#c0392b,#ff8a80)}
.down{color:light-dark(#1e7e34,#8be28b)}
.progress{display:flex;flex-direction:column;gap:5px;color:var(--muted,#526179);font-size:.86em}
.bar{width:100%;height:7px;border-radius:999px;background:light-dark(#e2e8f0,#2a3a52);overflow:hidden}
.bar span{display:block;height:100%;background:var(--accent,#315ed0)}
.trades{margin:2px 0 0;padding:0;list-style:none;display:grid;gap:6px;font-size:.86em}
.trades li{padding:7px 9px;border-radius:8px;background:var(--surface,#fff);border:1px solid var(--border,#dbe3ed);display:grid;gap:4px}
.trade-line{display:flex;flex-direction:column;gap:2px}
.trade-time{color:var(--muted,#526179);font-size:.88em}
.trade-ops{display:flex;flex-wrap:wrap;align-items:center;gap:6px}
.mini-btn{min-height:30px;padding:2px 9px;font-size:.82em;border-radius:6px}
.mini-btn.danger{border-color:light-dark(#e0b7bc,#6b3a40);color:light-dark(#b42318,#ff8a80)}
.unlink-warn{font-size:.82em;color:light-dark(#8a5300,#ffd28a)}
.detail-stack{display:grid;gap:6px;margin-top:8px}
.detail-stack details{border-top:1px dashed var(--border,#dbe3ed);padding-top:6px}
.detail-stack summary{cursor:pointer;min-height:34px;line-height:34px;color:var(--accent,#315ed0);font-weight:600;font-size:.92em}
.table-scroll{overflow-x:auto;margin-top:6px}
.daily-table{width:100%;border-collapse:collapse;font-size:.88em;font-variant-numeric:tabular-nums;text-align:left}
.daily-table th,.daily-table td{padding:7px 10px;border-bottom:1px solid var(--border,#dbe3ed);white-space:nowrap}
.state-chip{font-size:.82em;padding:2px 7px;border-radius:6px;background:light-dark(#eef3fb,#22334b)}
.state-chip.verified{background:light-dark(#eaf7ee,#183121);color:light-dark(#176534,#8be28b)}
.state-chip.waiting,.state-chip.pending{background:var(--canvas,#f4f7fb);color:var(--muted,#526179)}
.state-chip.missing,.state-chip.failed,.state-chip.calendar_changed{background:light-dark(#fff5f6,#2d1d1f);color:light-dark(#b42318,#ffb3ba)}
.state-chip.suspended{background:light-dark(#f3e8ff,#36254a);color:light-dark(#7e22ce,#d8b4fe)}
.meta{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,210px),1fr));gap:8px 14px;margin:8px 0}
.meta dt{font-size:.78em;color:var(--muted,#526179)}
.meta dd{margin:2px 0 0;overflow-wrap:anywhere}
.meta .sub{color:var(--muted,#526179);font-size:.88em}
.meta-links{display:flex;flex-wrap:wrap;gap:10px 18px;margin-top:8px;font-size:.9em}
.empty{color:var(--muted,#526179);line-height:1.7;padding:14px 0}
.error{color:light-dark(#aa2836,#ffabab);line-height:1.6}
.modal-backdrop{position:fixed;inset:0;z-index:1100;display:flex;align-items:center;justify-content:center;padding:16px;background:rgba(10,20,35,.45)}
.modal-panel{width:min(680px,100%);max-height:calc(100vh - 32px);overflow:auto;padding:20px;border-radius:14px;background:var(--surface,#fff);color:var(--ink,#17253d);border:1px solid var(--border,#dbe3ed);box-shadow:0 16px 40px rgba(0,0,0,.22);display:grid;gap:12px}
.modal-head{display:flex;justify-content:space-between;align-items:flex-start;gap:12px}
.modal-head h2{margin:2px 0;font-size:20px}
.eyebrow{margin:0;font-size:12px;color:var(--accent,#315ed0);font-weight:700}
.close-btn{min-width:40px;min-height:40px;font-size:20px;padding:0}
.candidate-list{display:grid;gap:8px;max-height:360px;overflow-y:auto}
.candidate-item{display:flex;gap:10px;align-items:flex-start;padding:10px 12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;cursor:pointer;background:var(--canvas,#f4f7fb)}
.candidate-item.selected{border-color:var(--accent,#315ed0);background:color-mix(in srgb,var(--accent,#315ed0) 8%,var(--surface,#fff))}
.candidate-body{display:grid;gap:4px;min-width:0;flex:1}
.candidate-top{display:flex;flex-wrap:wrap;align-items:center;gap:6px 8px}
.candidate-meta{display:flex;flex-wrap:wrap;gap:4px 12px;font-size:.84em;color:var(--muted,#526179)}
.progress-tag{font-size:.8em;color:var(--muted,#526179)}
.no-candidates{padding:12px;border:1px dashed var(--border,#dbe3ed);border-radius:10px;background:var(--canvas,#f4f7fb)}
.no-candidates p{margin:0 0 8px}
.no-cand-links{display:flex;flex-wrap:wrap;gap:14px}
.reason-field{display:grid;gap:4px;font-size:.88em;color:var(--muted,#526179)}
.modal-actions{display:flex;justify-content:flex-end;gap:10px;flex-wrap:wrap}
@media(max-width:960px){.questions-grid{grid-template-columns:1fr}}
@media(max-width:720px){
 .unlinked-row{grid-template-columns:1fr}
 .unlinked-actions{grid-column:1;grid-row:auto;margin-top:4px}
 .unlinked-actions button{width:100%}
 .q-accuracy{order:1}
 .q-pnl{order:2}
 .q-forecast{order:3}
 .refresh-btn{margin-left:0}
}
</style>
