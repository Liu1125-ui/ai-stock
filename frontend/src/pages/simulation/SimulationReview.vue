<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,reactive,ref,watch} from 'vue'
import {getSimulationTrades} from '../../api/simulation'
import {prediction,type PredictionRecord} from '../../api/predictions'
import {verificationHistory,type VerificationHistory} from '../../api/verifications'
import type {Trade} from '../../components/userTools'
import {errorComparison,groupPnl,linkedGroups,timingFlags,timingLabel,type LinkedTradeGroup} from '../../components/predictionReview'

const props=defineProps<{owner:string;focusPrediction?:string}>()
interface RemoteState{prediction:PredictionRecord|null;predictionLoading:boolean;predictionError:string;verification:VerificationHistory|null;verificationLoading:boolean;verificationError:string}
const rows=ref<Trade[]>([])
const loading=ref(false),error=ref('')
const remote=reactive<Record<string,RemoteState>>({})
let generation=0
const groups=computed(()=>linkedGroups(rows.value))
const linkedCount=computed(()=>groups.value.reduce((n,g)=>n+g.trades.length,0))

function entry(id:string){
 if(!remote[id])remote[id]={prediction:null,predictionLoading:false,predictionError:'',verification:null,verificationLoading:false,verificationError:''}
 return remote[id]!
}
function shortId(value:string){return value.length>13?value.slice(0,8)+'…':value}
function yuan(fen:number){return (fen/100).toFixed(2)}
function signedYuan(fen:number){return (fen>0?'+':'')+(fen/100).toFixed(2)+' 元'}
function formatTime(value:string|null){if(!value)return '未记录';const d=new Date(value);return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{hour12:false,timeZone:'Asia/Shanghai'})}
function percent(value:number|null){return value==null?'暂无可比较数据':value.toFixed(2)+'%'}
function shortQty(qty:number){return qty>0?'买入 '+qty+' 股':'卖出 '+(-qty)+' 股'}

async function loadRows(){
 const token=++generation
 loading.value=true;error.value=''
 for(const key of Object.keys(remote))delete remote[key]
 rows.value=[]
 try{
  const data=await getSimulationTrades()
  if(token!==generation)return
  rows.value=data
  await nextTick()
  if(props.focusPrediction&&groups.value.some(g=>g.predictionId===props.focusPrediction)){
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
watch(()=>groups.value.map(g=>g.predictionId).join(','),()=>{ensureRemote(groups.value.map(g=>g.predictionId))},{flush:'post'})
watch(()=>props.owner,()=>{void loadRows()},{flush:'sync'})
onMounted(()=>{void loadRows()})
onUnmounted(()=>{generation++})

function points(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state)return []
 return state.verification?.current?.result.points??state.verification?.expectedPoints??[]
}
function comparison(group:LinkedTradeGroup){
 return errorComparison(points(group))
}
function pnl(group:LinkedTradeGroup){
 try{return groupPnl(group.trades,points(group))}catch{return null}
}
function pnlFen(group:LinkedTradeGroup){return pnl(group)?.pnlFen??null}
function pnlQty(group:LinkedTradeGroup){return pnl(group)?.qty??0}
function pnlNetCash(group:LinkedTradeGroup){return pnl(group)?.netCashFen??0}
function pnlLatestFen(group:LinkedTradeGroup){return pnl(group)?.latestActualFen??0}
function pnlLatestDate(group:LinkedTradeGroup){return pnl(group)?.latestDate??''}
function pnlClass(group:LinkedTradeGroup){const v=pnlFen(group);return v==null?'':v>0?'up':v<0?'down':''}
function artifact(group:LinkedTradeGroup){return remote[group.predictionId]?.prediction?.modelSnapshot?.artifactId??''}
function progress(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state)return {loading:true,error:false,verified:0}
 if(state.verificationError&&!state.verification)return {loading:false,error:true,verified:0}
 if(!state.verification)return {loading:true,error:false,verified:0}
 const verified=points(group).filter(p=>p.state==='VERIFIED').length
 return {loading:false,error:false,verified}
}
function firstTarget(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 return state?.prediction?.snapshot?.prediction.points?.[0]?.targetDate??state?.verification?.expectedPoints?.[0]?.targetDate??null
}
function flags(group:LinkedTradeGroup){
 return timingFlags(group.recordedAt,group.trades.map(t=>t.date),firstTarget(group))
}
function referencePoints(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state?.prediction||state.prediction.hidden)return []
 return state.prediction.snapshot?.prediction.points??[]
}
function isHidden(group:LinkedTradeGroup){return remote[group.predictionId]?.prediction?.hidden===true}
function verificationText(group:LinkedTradeGroup){
 const state=remote[group.predictionId]
 if(!state?.verification)return ''
 const current=state.verification.current
 if(!current)return '当前尚无已核验交易日，等待真实行情核验。'
 const verified=current.result.points.filter(p=>p.state==='VERIFIED').length
 if(verified>=5)return '已核验 5/5 个交易日，核验完成。'
 return '未到期或待核验：已核验 '+verified+'/5 个交易日，剩余 '+(5-verified)+' 天暂不计入模型误差与模拟盈亏。'
}
</script>

<template>
<section class="simulation-review" aria-label="预测模拟交易复盘" data-test="simulation-review">
 <p class="boundary">只读复盘：将本人模拟账本中关联了预测的流水，与预测原点、真实行情核验结果分开对照。不发起新预测、不调用 AI、不自动交易，结果仅用于个人复盘。</p>
 <div class="head">
  <p>当前账本共 {{rows.length}} 条流水，其中 {{linkedCount}} 条有效流水关联了 {{groups.length}} 条预测。</p>
  <button type="button" :disabled="loading" @click="loadRows">重新读取</button>
 </div>
 <p v-if="loading" role="status">正在读取模拟账本…</p>
 <p v-else-if="error" role="alert" class="error" data-test="review-error">{{error}} <button type="button" @click="loadRows">重试</button></p>
 <template v-else>
  <p v-if="!groups.length" class="empty" data-test="review-empty">当前账本没有关联预测的有效流水。可在 <router-link to="/predictions">预测记录</router-link> 或预测详情点击“记录模拟交易”，登记后会出现在这里。</p>
  <article v-for="g in groups" :key="g.predictionId" :id="'review-'+g.predictionId" class="review-card" :class="{focused:g.predictionId===focusPrediction}" data-test="review-card">
   <header>
    <div>
     <h3>{{g.stock}} · 关联预测 <span :title="g.predictionId">{{shortId(g.predictionId)}}</span></h3>
     <p class="hint">按预测编号分组，同一预测下的多笔模拟流水合并计算模拟盈亏。</p>
    </div>
    <span class="timing" :class="{warn:flags(g).afterDue||flags(g).backfilledTrade}" data-test="review-timing">{{timingLabel(flags(g))}}</span>
   </header>
   <dl class="meta" data-test="review-saved-meta">
    <div><dt>预测原点</dt><dd>{{g.originDate||'未保存'}}</dd></div>
    <div><dt>模型版本</dt><dd :title="g.modelVersionId||''">{{g.modelVersionId?shortId(g.modelVersionId):'未保存'}}<span v-if="artifact(g)" class="sub"> · {{artifact(g)}}</span></dd></div>
    <div><dt>个人理由</dt><dd>{{g.reason||'未填写'}}</dd></div>
    <div><dt>登记时间（服务端）</dt><dd>{{formatTime(g.recordedAt)}}<span v-if="flags(g).recordedDate" class="sub">（上海日期 {{flags(g).recordedDate}}）</span></dd></div>
   </dl>
   <ol class="trades" data-test="review-trades">
    <li v-for="t in g.trades" :key="t.seq">
     {{t.date}} · {{shortQty(t.qty)}} · 成交价 {{yuan(t.price)}} 元 · 费用 {{yuan(t.fee)}} 元<span v-if="t.note"> · 备注：{{t.note}}</span>
    </li>
   </ol>
   <p v-if="flags(g).afterDue" class="flag" data-test="review-backfill-flag">登记日晚于预测首个目标交易日：这是事后补记的关联，不能当作事前预测决策；模拟盈亏也仅按真实已核验行情回溯计算。</p>
   <p v-else-if="flags(g).backfilledTrade" class="flag" data-test="review-backfill-flag">成交日早于登记日：属于补记成交，页面按服务端登记时间如实标注。</p>

   <div v-if="remote[g.predictionId]?.predictionError" class="remote-error" role="alert" data-test="review-prediction-error">
    <span>预测服务读取失败：{{remote[g.predictionId]!.predictionError}}。已保存的模拟交易与登记信息不受影响。</span>
    <button type="button" data-test="review-retry-prediction" @click="retryPrediction(g.predictionId)">重试读取预测</button>
   </div>
   <p v-else-if="remote[g.predictionId]?.predictionLoading" role="status" class="hint">正在读取原预测记录…</p>
   <div v-if="remote[g.predictionId]?.verificationError" class="remote-error" role="alert" data-test="review-verification-error">
    <span>核验记录读取失败：{{remote[g.predictionId]!.verificationError}}。模拟交易已保存；模型/基线误差与模拟盈亏需读取核验后计算。</span>
    <button type="button" data-test="review-retry-verification" @click="retryVerification(g.predictionId)">重试读取核验</button>
   </div>
   <div v-if="isHidden(g)" class="remote-error" role="status" data-test="review-hidden-notice">
    <span>原预测记录已隐藏：保留已保存的预测编号、原点、版本与理由，不再展示预测明细与误差对照。</span>
   </div>
   <template v-else>
    <div class="compare" data-test="review-compare">
     <div class="block">
      <span class="label">模型平均误差</span>
      <b data-test="review-model-error">{{comparison(g).modelPercent==null?'暂无可比较数据':percent(comparison(g).modelPercent)}}</b>
      <span class="hint">同一批 {{comparison(g).count}} 个已核验日期的平均绝对误差 ÷ 预测原点收盘价</span>
     </div>
     <div class="block">
      <span class="label">价格不变基线平均误差</span>
      <b data-test="review-baseline-error">{{comparison(g).baselinePercent==null?'暂无可比较数据':percent(comparison(g).baselinePercent)}}</b>
      <span class="hint">同一批 {{comparison(g).count}} 个已核验日期假设收盘价保持预测原点不变</span>
     </div>
     <div class="block">
      <span class="label">模拟交易盈亏</span>
      <template v-if="pnlFen(g)!=null">
       <b :class="pnlClass(g)" data-test="review-sim-pnl">{{signedYuan(pnlFen(g) ?? 0)}}</b>
       <span class="hint" data-test="review-pnl-formula">净股数 {{pnlQty(g)}} 股 × 最新已核验价 {{yuan(pnlLatestFen(g))}} 元（{{pnlLatestDate(g)}}） + 净现金流 {{signedYuan(pnlNetCash(g))}} = 模拟交易盈亏；费用已计入。</span>
      </template>
      <template v-else>
       <b data-test="review-sim-pnl">待核验后计算</b>
       <span class="hint">尚无已核验的实际收盘价；未到期不估算模拟盈亏。</span>
      </template>
     </div>
    </div>
    <div class="progress" data-test="review-progress">
     <div class="bar" role="progressbar" aria-label="核验进度" aria-valuemin="0" aria-valuemax="5" :aria-valuenow="progress(g).verified">
      <span :style="{width:(progress(g).verified/5*100)+'%'}"></span>
     </div>
     <span>{{progress(g).loading?'正在读取核验进度…':progress(g).error?'核验进度暂不可用':verificationText(g)}}</span>
    </div>
    <details v-if="referencePoints(g).length" class="references">
     <summary>查看当时预测的五个目标交易日与参考价</summary>
     <ol>
      <li v-for="p in referencePoints(g)" :key="p.step">第 {{p.step}} 日 {{p.targetDate}}：参考价 {{p.referencePrice}} 元</li>
     </ol>
     <p class="hint">参考价按预测原点股本口径换算；当时可用依据即该预测已保存的输入版本与快照，本页只读展示，不回写或重算。</p>
    </details>
   </template>
  </article>
 </template>
</section>
</template>

<style scoped>
.simulation-review{color:var(--ink,#17253d);overflow-wrap:anywhere}
.boundary{margin:0 0 12px;padding:10px 12px;border-left:3px solid #d5b566;background:light-dark(#fffaf0,#2a2418);line-height:1.6}
.head{display:flex;flex-wrap:wrap;gap:10px;align-items:center;justify-content:space-between;margin-bottom:10px}
.head p{margin:0;color:var(--muted,#526179)}
button{font:inherit;min-height:40px;padding:6px 12px;border-radius:8px;border:1px solid var(--border,#dbe3ed);background:var(--surface,#fff);color:inherit;cursor:pointer}
button:disabled{opacity:.55;cursor:not-allowed}
button:focus-visible{outline:2px solid var(--accent,#315ed0);outline-offset:2px}
.review-card{border:1px solid var(--border,#dbe3ed);border-radius:12px;padding:16px;margin:14px 0;background:var(--surface,#fff);scroll-margin-top:90px}
.review-card.focused{box-shadow:0 0 0 2px var(--accent,#315ed0)}
.review-card header{display:flex;flex-wrap:wrap;gap:10px;align-items:flex-start;justify-content:space-between}
h3{margin:0;font-size:17px}
.hint{color:var(--muted,#526179);font-size:.88em;line-height:1.55;margin:4px 0 0;display:block}
.timing{font-size:.85em;padding:4px 10px;border-radius:999px;background:light-dark(#eef3fb,#22334b);color:var(--ink,#17253d);white-space:normal}
.timing.warn{background:light-dark(#fff3d6,#3b2f17);color:light-dark(#8a5300,#ffd28a)}
.meta{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,210px),1fr));gap:8px 14px;margin:12px 0}
.meta div{min-width:0}
.meta dt{font-size:.78em;color:var(--muted,#526179)}
.meta dd{margin:2px 0 0;overflow-wrap:anywhere}
.meta .sub{color:var(--muted,#526179);font-size:.88em}
.trades{margin:8px 0;padding-left:20px;line-height:1.7}
.flag{margin:8px 0;padding:8px 10px;border-radius:8px;background:light-dark(#fff3d6,#3b2f17);color:light-dark(#8a5300,#ffd28a);line-height:1.55}
.remote-error{display:flex;flex-wrap:wrap;gap:10px;align-items:center;justify-content:space-between;margin:10px 0;padding:10px 12px;border:1px solid light-dark(#e0b7bc,#6b3a40);border-radius:8px;background:light-dark(#fff5f6,#2d1d1f);color:light-dark(#8c1d2a,#ffb3ba);line-height:1.55}
.compare{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin:12px 0}
.block{display:flex;flex-direction:column;gap:4px;padding:12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;min-width:0;background:var(--canvas,#f4f7fb)}
.block .label{font-size:.82em;color:var(--muted,#526179)}
.block b{font-size:20px;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.up{color:light-dark(#c0392b,#ff8a80)}
.down{color:light-dark(#1e7e34,#8be28b)}
.progress{display:flex;flex-wrap:wrap;gap:10px;align-items:center;margin:10px 0 6px;color:var(--muted,#526179);font-size:.92em}
.bar{flex:0 0 140px;height:8px;border-radius:999px;background:light-dark(#e2e8f0,#2a3a52);overflow:hidden}
.bar span{display:block;height:100%;background:var(--accent,#315ed0)}
.references{margin-top:8px}
.references summary{cursor:pointer;min-height:32px;line-height:32px;color:var(--accent,#315ed0)}
.references ol{padding-left:20px;line-height:1.7}
.empty{color:var(--muted,#526179);line-height:1.7}
.error{color:light-dark(#aa2836,#ffabab);line-height:1.6}
@media(max-width:720px){.compare{grid-template-columns:1fr}}
</style>
