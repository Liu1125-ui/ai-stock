<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRouter} from 'vue-router'
import {useAuthStore} from '../stores/auth'
import {calculateFee} from './simulationFee'
import {parseYuanToCents,quotePriceToCents,simulationOverview,type SimulationOverview} from './simulationReview'
import {availableSellQuantity,buyRatioQuantity,buyStep,isStarBoard,maxBuyCapacity,minBuyQty,ORDER_FEE_RATES,sellRatioQuantity} from './simulationOrderDraft'
import {getSimulationAccount,getSimulationOrders,getSimulationTrades,submitSimulationOrder,type SimulationAccount,type SimulationOrder} from '../api/simulation'
import {QUICK_ORDER_EVENT,type QuickOrderDetail} from './quickActions'

const auth=useAuthStore(),router=useRouter()
const RATIOS=[{label:'1/4',num:1,den:4},{label:'1/3',num:1,den:3},{label:'1/2',num:1,den:2},{label:'全部',num:1,den:1}] as const
const open=ref(false),detail=ref<QuickOrderDetail|null>(null)
const account=ref<SimulationAccount|null>(null),overview=ref<SimulationOverview|null>(null),orders=ref<SimulationOrder[]>([])
const loading=ref(false),loadError=ref(''),submitting=ref(false),submitError=ref(''),created=ref<SimulationOrder|null>(null)
const side=ref<1|-1>(1),qty=ref(''),limit=ref('')
const linkedPredictionId=ref(''),linkedOriginDate=ref(''),predictionReason=ref('')
const previousFocus=ref<HTMLElement|null>(null),limitInput=ref<HTMLInputElement|null>(null)
let attemptKey='',lastFingerprint='',loadSeq=0

const money=(fen:number|null|undefined)=>{
  if(fen==null||!Number.isFinite(fen))return '—'
  const sign=fen<0?'-':'',abs=Math.abs(fen)
  return sign+(Math.trunc(abs/100)).toLocaleString('zh-CN')+'.'+String(abs%100).padStart(2,'0')
}
const normalizedId=computed(()=>detail.value?.instrumentId?.trim().toUpperCase()||'')
const limitFen=computed(()=>parseYuanToCents(limit.value))
const qtyNumber=computed(()=>/^[1-9]\d*$/.test(qty.value.trim())?Number(qty.value.trim()):0)
const availableCashFen=computed(()=>overview.value?.cashFen??null)
const heldQty=computed(()=>overview.value?.holdings.find(h=>h.id===normalizedId.value)?.qty??0)
const frozenSellQty=computed(()=>orders.value.filter(o=>o.instrumentId===normalizedId.value&&o.side===-1&&(o.status==='PENDING'||o.status==='NEEDS_REVIEW')).reduce((sum,o)=>sum+o.qty,0))
const availableSellQty=computed(()=>availableSellQuantity(heldQty.value,frozenSellQty.value))
const buyMin=computed(()=>minBuyQty(normalizedId.value))
const buyLotStep=computed(()=>buyStep(normalizedId.value))
const buyCap=computed(()=>side.value===1&&limitFen.value&&limitFen.value>0&&availableCashFen.value!=null?maxBuyCapacity(availableCashFen.value,limitFen.value,ORDER_FEE_RATES,normalizedId.value):null)
const feePreview=computed(()=>{
  if(!qtyNumber.value||!limitFen.value||limitFen.value<=0)return null
  try{
    const fee=calculateFee(side.value,qtyNumber.value,limitFen.value,ORDER_FEE_RATES)
    const amountFen=qtyNumber.value*limitFen.value
    return {...fee,amountFen,reserveFen:side.value===1?amountFen+fee.feeFen:amountFen}
  }catch{return null}
})

async function loadState(){
  const turn=++loadSeq
  loading.value=true;loadError.value=''
  try{
    const [acc,trades,ords]=await Promise.all([getSimulationAccount(),getSimulationTrades(),getSimulationOrders()])
    if(turn!==loadSeq)return
    account.value=acc
    orders.value=ords
    overview.value=simulationOverview(trades,acc.initialCashFen,{},acc.frozenCashFen)
  }catch(e){
    if(turn===loadSeq)loadError.value=(e as Error).message||'无法读取模拟账户状态，请稍后重试。'
  }finally{
    if(turn===loadSeq)loading.value=false
  }
}

function handleOpen(event:Event){
  if(!auth.profile)return
  const payload=(event as CustomEvent<QuickOrderDetail>).detail
  if(!payload||!/^(SH|SZ)[0-9]{6}$/.test(payload.instrumentId.toUpperCase()))return
  previousFocus.value=document.activeElement instanceof HTMLElement?document.activeElement:null
  detail.value={...payload,instrumentId:payload.instrumentId.toUpperCase()}
  side.value=payload.side??1
  const cents=payload.close?quotePriceToCents(payload.close):null
  limit.value=cents&&cents>0?(Math.trunc(cents/100)+'.'+String(cents%100).padStart(2,'0')):''
  qty.value=''
  linkedPredictionId.value=payload.predictionId?.trim()||''
  linkedOriginDate.value=payload.predictionOriginDate?.trim()||''
  predictionReason.value=''
  submitError.value=''
  created.value=null
  attemptKey='';lastFingerprint=''
  open.value=true
  void loadState()
  void nextTick(()=>limitInput.value?.focus())
}

function applyRatio(num:number,den:number){
  if(side.value===1){
    if(!buyCap.value||buyCap.value.qty<buyMin.value)return
    const next=buyRatioQuantity(buyCap.value.qty,num,den,buyLotStep.value)
    if(next>=buyMin.value)qty.value=String(next)
  }else{
    const next=sellRatioQuantity(availableSellQty.value,num,den)
    if(next>0)qty.value=String(next)
  }
}

function close(restore=true){
  if(!open.value)return
  open.value=false
  loadSeq++
  if(restore)void nextTick(()=>previousFocus.value?.focus())
}

function onKeydown(event:KeyboardEvent){
  if(event.key==='Escape'&&open.value){event.preventDefault();event.stopPropagation();close()}
}

async function submit(){
  if(!detail.value||submitting.value)return
  submitError.value=''
  if(!limitFen.value||limitFen.value<=0){submitError.value='限价须为大于 0 的金额，最多两位小数。';return}
  if(!qtyNumber.value){submitError.value='数量须为正整数。';return}
  if(side.value===1&&(qtyNumber.value<buyMin.value||(qtyNumber.value-buyMin.value)%buyLotStep.value!==0)){
    submitError.value=isStarBoard(normalizedId.value)
      ?`科创板买入须 ${buyMin.value} 股起步，超出部分按 ${buyLotStep.value} 股递增。`
      :`买入数量须为 ${buyMin.value} 股整数倍。`
    return
  }
  if(side.value===1&&availableCashFen.value===null){submitError.value='请先前往模拟账户设置初始资金后再提交买入委托。';return}
  if(side.value===1&&feePreview.value&&availableCashFen.value!==null&&feePreview.value.reserveFen>availableCashFen.value){
    submitError.value=`可用资金不足（需冻结 ${money(feePreview.value.reserveFen)} 元，当前可用 ${money(availableCashFen.value)} 元）。`;return
  }
  if(side.value===-1&&qtyNumber.value>availableSellQty.value){
    submitError.value=`可卖数量不足（当前可卖 ${availableSellQty.value} 股）。`;return
  }
  const fp=`${normalizedId.value}|${side.value}|${qtyNumber.value}|${limitFen.value}|${linkedPredictionId.value}`
  if(fp!==lastFingerprint){attemptKey=crypto.randomUUID();lastFingerprint=fp}
  submitting.value=true
  try{
    created.value=await submitSimulationOrder({
      orderId:attemptKey,instrumentId:normalizedId.value,side:side.value,qty:qtyNumber.value,limitPriceFen:limitFen.value,
      ...(linkedPredictionId.value?{predictionId:linkedPredictionId.value,predictionReason:predictionReason.value.trim()||undefined}:{}),
    })
    attemptKey='';lastFingerprint=''
    void loadState()
  }catch(e){
    submitError.value=(e as Error).message||'提交模拟委托失败，请核对委托列表。'
  }finally{
    submitting.value=false
  }
}

function goSimulation(){
  const id=normalizedId.value
  const pred=linkedPredictionId.value||created.value?.predictionId||''
  close(false)
  const query:Record<string,string>={}
  if(id)query.instrumentId=id
  if(pred)query.predictionId=pred
  void router.push(Object.keys(query).length?{path:'/simulation',query}:'/simulation')
}

watch(()=>auth.profile?.userId,()=>{if(open.value)close(false);detail.value=null;account.value=null;overview.value=null;orders.value=[];created.value=null})
onMounted(()=>{
  window.addEventListener(QUICK_ORDER_EVENT,handleOpen)
  window.addEventListener('keydown',onKeydown)
})
onUnmounted(()=>{
  window.removeEventListener(QUICK_ORDER_EVENT,handleOpen)
  window.removeEventListener('keydown',onKeydown)
})
</script>
<template>
  <Teleport to="body">
    <div v-if="open&&detail" class="drawer-backdrop" data-test="quick-order-drawer" @mousedown.self="close()">
      <section class="drawer-panel" role="dialog" aria-modal="true" aria-labelledby="quick-order-title">
        <header class="drawer-head">
          <div>
            <p class="eyebrow">模拟账户 · 快捷限价委托</p>
            <h2 id="quick-order-title">{{detail.name||detail.instrumentId}} <small>{{detail.instrumentId}}</small></h2>
          </div>
          <button type="button" class="drawer-close" aria-label="关闭下单抽屉" @click="close()">×</button>
        </header>
        <p class="drawer-banner">绝不连接券商、不自动交易、不影响真实持仓；按目标交易日开盘价与限价规则结算，当日 09:30 前可撤单。</p>
        <div v-if="linkedPredictionId" class="pred-link-box" data-test="quick-order-prediction-link">
          <span>已关联预测 <b>{{linkedPredictionId.slice(0,8)}}…</b><template v-if="linkedOriginDate"> · 原点 {{linkedOriginDate}}</template>（成交后自动进入预测复盘；撤单或未成交保留在委托记录）</span>
          <button type="button" class="mini-clear" @click="linkedPredictionId='';linkedOriginDate='';predictionReason=''">取消关联</button>
        </div>
        <p v-if="loading" class="drawer-hint">正在读取模拟账户可用资金与持仓…</p>
        <p v-else-if="loadError" class="drawer-error" role="alert">{{loadError}}</p>
        <div v-else class="account-strip">
          <span>可用资金 <strong>{{availableCashFen===null?'未设置':money(availableCashFen)+' 元'}}</strong></span>
          <span>持仓/可卖 <strong>{{heldQty}} / {{availableSellQty}} 股</strong></span>
        </div>
        <div v-if="created" class="drawer-success" role="status">
          <p><strong>已提交模拟委托</strong> · {{created.side===1?'买入':'卖出'}} {{created.instrumentId}} {{created.qty}} 股 @ {{money(created.limitPriceFen)}} 元</p>
          <p class="small">委托号：{{created.orderId}} · 冻结金额/费用上限：{{created.side===1?money(created.reserveCashFen)+' 元':'冻结 '+created.qty+' 股'}}</p>
          <p v-if="created.predictionId" class="small">已绑定预测 {{created.predictionId.slice(0,8)}}…；成交后可在「预测复盘」查看。</p>
          <div class="drawer-actions">
            <button type="button" @click="created=null">继续委托</button>
            <button type="button" class="primary" @click="goSimulation">查看全部委托</button>
          </div>
        </div>
        <form v-else class="drawer-form" @submit.prevent="submit">
          <div class="side-toggle" role="group" aria-label="买卖方向">
            <button type="button" :aria-pressed="side===1" :class="{active:side===1,buy:side===1}" @click="side=1;qty=''">买入</button>
            <button type="button" :aria-pressed="side===-1" :class="{active:side===-1,sell:side===-1}" @click="side=-1;qty=''">卖出</button>
          </div>
          <label>限价（元）
            <input ref="limitInput" v-model="limit" type="text" inputmode="decimal" placeholder="例如 25.00"/>
          </label>
          <label>数量（股{{side===1?(isStarBoard(normalizedId)?`，${buyMin} 股起步，按 ${buyLotStep} 股递增`:`，${buyMin} 的整数倍`):'，允许零股'}}）
            <input v-model="qty" type="text" inputmode="numeric" :placeholder="side===1?`例如 ${buyMin}`:'例如 100'"/>
          </label>
          <label v-if="linkedPredictionId">关联理由（可选，最多 200 字）
            <input v-model="predictionReason" type="text" maxlength="200" placeholder="例如：依据五日预测尝试小仓位模拟验证"/>
          </label>
          <div class="ratio-row" role="group" aria-label="快捷仓位比例">
            <button v-for="r in RATIOS" :key="r.label" type="button"
              :disabled="side===1?(!buyCap||buyRatioQuantity(buyCap.qty,r.num,r.den,buyLotStep)<buyMin):(availableSellQty<=0||sellRatioQuantity(availableSellQty,r.num,r.den)<=0)"
              @click="applyRatio(r.num,r.den)">{{r.label}}</button>
            <small v-if="side===1&&buyCap">最多 {{buyCap.qty}} 股</small>
            <small v-else-if="side===-1">可卖 {{availableSellQty}} 股</small>
          </div>
          <div v-if="feePreview" class="fee-box">
            <span>限价金额 <b>{{money(feePreview.amountFen)}} 元</b></span>
            <span>预计费用上限 <b>{{money(feePreview.feeFen)}} 元</b>（佣金 {{money(feePreview.commissionFen)}} / 印花 {{money(feePreview.stampFen)}} / 过户 {{money(feePreview.transferFen)}}）</span>
            <span v-if="side===1">提交预计冻结 <b>{{money(feePreview.reserveFen)}} 元</b></span>
          </div>
          <p v-if="submitError" class="drawer-error" role="alert">{{submitError}}</p>
          <div class="drawer-actions">
            <button type="button" @click="close()">取消</button>
            <button type="submit" class="primary" :disabled="submitting||loading">{{submitting?'提交中…':'提交模拟委托'}}</button>
          </div>
        </form>
      </section>
    </div>
  </Teleport>
</template>
<style scoped>
.drawer-backdrop{position:fixed;inset:0;z-index:130;display:flex;justify-content:flex-end;background:rgba(10,20,35,.4)}
.drawer-panel{width:min(440px,100vw);height:100%;overflow:auto;padding:20px;background:var(--surface);color:var(--ink);border-left:1px solid var(--border);box-shadow:-12px 0 32px rgba(10,25,50,.22);display:flex;flex-direction:column;gap:12px}
.drawer-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px}
.drawer-head h2{margin:2px 0 0;font-size:20px;overflow-wrap:anywhere}
.drawer-head small{font-size:13px;font-weight:400;color:var(--muted)}
.drawer-close{min-width:44px;min-height:44px;border:1px solid var(--border);border-radius:8px;background:transparent;color:var(--ink);font-size:20px;cursor:pointer}
.drawer-banner{margin:0;padding:8px 10px;border-radius:8px;background:light-dark(#fff8e6,#2a2414);color:light-dark(#775117,#ffda95);font-size:12px;line-height:1.55}
.pred-link-box{display:flex;align-items:center;justify-content:space-between;gap:8px;padding:8px 10px;border-radius:8px;border:1px solid color-mix(in srgb,var(--accent,#315ed0) 35%,var(--border));background:color-mix(in srgb,var(--accent,#315ed0) 8%,var(--surface));font-size:12px;line-height:1.5}
.mini-clear{min-height:28px;padding:2px 8px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);font:inherit;font-size:12px;cursor:pointer;white-space:nowrap}
.account-strip{display:flex;flex-wrap:wrap;gap:6px 14px;padding:8px 10px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);font-size:13px;font-variant-numeric:tabular-nums}
.drawer-hint,.small{margin:0;font-size:13px;color:var(--muted);line-height:1.5}
.drawer-form{display:grid;gap:12px}
.drawer-form label{display:grid;gap:5px;font-size:14px;font-weight:600}
.drawer-form input{min-height:44px;padding:6px 10px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit;font-variant-numeric:tabular-nums}
.side-toggle{display:grid;grid-template-columns:1fr 1fr;gap:8px}
.side-toggle button{min-height:44px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;font-weight:600;cursor:pointer}
.side-toggle button.active.buy{border-color:var(--rise-color);background:var(--rise-bg);color:var(--rise-color)}
.side-toggle button.active.sell{border-color:var(--fall-color);background:var(--fall-bg);color:var(--fall-color)}
.ratio-row{display:flex;align-items:center;flex-wrap:wrap;gap:6px}
.ratio-row button{min-height:36px;padding:2px 10px;border:1px solid var(--border);border-radius:7px;background:var(--surface);color:var(--ink);font:inherit;font-size:13px;cursor:pointer}
.ratio-row button:disabled{opacity:.45;cursor:not-allowed}
.ratio-row small{color:var(--muted);font-size:12px;margin-left:auto}
.fee-box{display:grid;gap:3px;padding:9px 11px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);font-size:12px;color:var(--muted);font-variant-numeric:tabular-nums}
.fee-box b{color:var(--ink)}
.drawer-error{margin:0;color:light-dark(#b42318,#ffb4ab);font-size:13px}
.drawer-success{padding:12px;border:1px solid var(--border);border-radius:10px;background:color-mix(in srgb,var(--accent) 8%,var(--surface));display:grid;gap:8px}
.drawer-success p{margin:0;font-size:14px}
.drawer-actions{display:flex;justify-content:flex-end;gap:10px;flex-wrap:wrap}
.drawer-actions button{min-height:44px;padding:6px 16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.drawer-actions button.primary{border:0;background:var(--action-bg,var(--accent));color:#fff;font-weight:600}
.drawer-actions button:disabled{opacity:.55;cursor:not-allowed}
</style>
