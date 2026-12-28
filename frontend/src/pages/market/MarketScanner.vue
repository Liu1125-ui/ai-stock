<script setup lang="ts">
import {computed,nextTick,ref,watch,onBeforeUnmount} from 'vue'
import {useRoute} from 'vue-router'
import {request} from '../../api/auth'
import InfoTip from '../../components/InfoTip.vue'
import {stockRoute} from '../../router/listContext'
import {useAuthStore} from '../../stores/auth'
import {openQuickAlert,openQuickOrder} from '../../components/quickActions'
import {useCompareTray} from '../../stores/compareTray'
const compareTray=useCompareTray()
import {rules,ruleDetails,featureScoreVersion,factorLabels,type Rule} from './screen'
import {
 screeningPlans,saveScreeningPlan,copyScreeningPlan,deleteScreeningPlan,
 saveScreeningRun,screeningRuns,screeningRun,compareScreeningRuns,
 type ScreeningPlan,ScreeningRunSummary,ScreeningRunDetail,ScreeningComparison,SaveRunInput
} from '../../api/screening'

interface RuleSpec{key:string;label:string;window:number;rule:string;excludesToday:boolean}
interface ScoreSpec{version:string;totalWeight:number;factors:{key:string;label:string;weight:number;window:number;rule:string}[];note:string}
interface Score{score:number;version:string;factors:Record<string,boolean>}
interface HitItem{instrumentId:string;name:string;date:string;rules:string[];facts?:Record<string,Record<string,string|null>>;score?:Score|null;board?:string;stCurrentName?:boolean;avgAmount5Yuan?:string|null;changePercent?:string|null;extRules?:string[]}
interface Scan {
 industry?:{date:string;previous:string;standard:string;excluded:number;groups:{name:string;count:number;up:number;previousUp:number}[]}|null
 state:'IDLE'|'RUNNING'|'DONE'|'FAILED'
 scanned:number
 skipped:number
 failed:number
 finished?:string|null
 items:HitItem[]
 tradeDate?:string|null
 participated?:number
 missing?:number
 missingReasons?:Record<string,number>
 rulesSpec?:RuleSpec[]
 scoreSpec?:ScoreSpec
 industryConfigured?:boolean
}
const props=defineProps<{saved:string[];busy:boolean;predictable:(id:string)=>boolean;ready:boolean}>()
defineEmits<{add:[id:string]}>()
const auth=useAuthStore()
const route=useRoute()
const fromPath=computed(()=>route?.fullPath||'/')
const userId=computed(()=>auth.profile?.userId||'')
const selected=ref<Rule[]>(['ma']),model=ref(false),page=ref(1)
const extLabels:Record<string,string>={
 ma_bull:'均线多头排列',pullback_ma20:'缩量回踩 MA20',macd_zero_cross:'MACD 零轴上方金叉',
 macd_hist_turn:'MACD 柱走强',not_chase:'涨幅 < 7%（防追高）',
 min_amount_100m:'5 日均额 ≥ 1 亿',min_amount_50m:'5 日均额 ≥ 5000 万',
}
const boardLabels:Record<string,string>={MAIN:'主板',CHINEXT:'创业板',STAR:'科创板'}
const extSelected=ref<string[]>([])
const boardsSelected=ref<string[]>([])
const excludeSt=ref(false)
const matchMode=ref<'ALL'|'ANY'>('ALL')
const sortBy=ref<'default'|'score'|'change'|'amount'|'hits'>('default')
function applyPreset(name:'pullback'|'breakout'|'trend'){
 if(name==='pullback'){selected.value=['rsi'];extSelected.value=['pullback_ma20','min_amount_50m'];matchMode.value='ALL'}
 else if(name==='breakout'){selected.value=['high','volume'];extSelected.value=['not_chase','min_amount_100m'];matchMode.value='ALL'}
 else {selected.value=['rise'];extSelected.value=['ma_bull','macd_hist_turn','min_amount_50m'];matchMode.value='ALL'}
 page.value=1
}
const data=ref<Scan>(),loading=ref(false),note=ref(''),error=ref('')
const storageKey=computed(()=>userId.value?'stock.screen.v1.'+userId.value:'stock.screen.v1.guest')
const filtered=computed(()=>{
 const rows=data.value?.items.filter(row=>{
  const coreOk=!selected.value.length?true:(matchMode.value==='ALL'?selected.value.every(r=>row.rules.includes(r)):selected.value.some(r=>row.rules.includes(r)))
  const ext=row.extRules??[]
  const extOk=!extSelected.value.length?true:extSelected.value.every(k=>ext.includes(k))
  const boardOk=!boardsSelected.value.length||boardsSelected.value.includes(row.board||'')
  const stOk=!excludeSt.value||!row.stCurrentName
  const modelOk=!model.value||(props.ready&&props.predictable(row.instrumentId))
  return (selected.value.length>0||extSelected.value.length>0)&&coreOk&&extOk&&boardOk&&stOk&&modelOk
 })??[]
 if(sortBy.value==='default')return rows
 return [...rows].sort((a,b)=>{
  if(sortBy.value==='score')return (b.score?.score??-1)-(a.score?.score??-1)
  if(sortBy.value==='change'){
   const av=a.changePercent!=null&&a.changePercent!==''?Number(a.changePercent):Number.NEGATIVE_INFINITY
   const bv=b.changePercent!=null&&b.changePercent!==''?Number(b.changePercent):Number.NEGATIVE_INFINITY
   return bv-av
  }
  if(sortBy.value==='amount'){
   const av=a.avgAmount5Yuan!=null&&a.avgAmount5Yuan!==''?Number(a.avgAmount5Yuan):Number.NEGATIVE_INFINITY
   const bv=b.avgAmount5Yuan!=null&&b.avgAmount5Yuan!==''?Number(b.avgAmount5Yuan):Number.NEGATIVE_INFINITY
   return bv-av
  }
  return ((b.rules.length+(b.extRules?.length??0))-(a.rules.length+(a.extRules?.length??0)))
 })
})
const visible=computed(()=>filtered.value.slice((page.value-1)*20,page.value*20))
const participated=computed(()=>data.value?(data.value.participated??Math.max(0,data.value.scanned-(data.value.missing??data.value.skipped??0))):0)
const missing=computed(()=>data.value?(data.value.missing??data.value.skipped??0):0)
const industryCoverage=computed(()=>{
 const ind=data.value?.industry
 const scanned=data.value?.scanned??0
 if(!ind||!ind.groups.length||scanned<=0)return null
 const comparable=ind.groups.reduce((sum,group)=>sum+group.count,0)
 const percent=comparable/scanned*100
 return {comparable,scanned,excluded:ind.excluded,percent,partial:percent<95}
})
const missingBreakdown=computed(()=>{
 const reasons=data.value?.missingReasons||{}
 const labels:Record<string,string>={noData:'无行情',staleDate:'行情日期落后',suspended:'停牌',invalid:'数据异常'}
 return Object.entries(labels).filter(([key])=>Number(reasons[key]||0)>0).map(([key,label])=>label+' '+Number(reasons[key]))
})
// —— 09 选股解释：命中/不命中/停牌/数据不足单独统计，命中行给出各条件实际值 ——
const nonHitCount=computed(()=>data.value?Math.max(0,participated.value-filtered.value.length):0)
const hasExtraFilter=computed(()=>extSelected.value.length>0||boardsSelected.value.length>0||excludeSt.value||model.value)
const suspendedCount=computed(()=>Number(data.value?.missingReasons?.suspended||0))
const insufficientCount=computed(()=>{
 const reasons=data.value?.missingReasons||{}
 return Number(reasons.noData||0)+Number(reasons.staleDate||0)+Number(reasons.invalid||0)
})
function factText(code:string,f:Record<string,string|null>|undefined){
 if(!f)return ''
 const v=(key:string)=>f[key]??'—'
 if(code==='rsi')return f.rsi14?`RSI14 实际 ${f.rsi14}（阈值 > 50）`:''
 if(code==='ma')return f.ma5&&f.ma20?`MA5 ${f.ma5} > MA20 ${f.ma20}（前一日 MA5 ${v('prevMa5')} ≤ MA20 ${v('prevMa20')}）`:''
 if(code==='macd')return f.dif&&f.dea?`DIF ${f.dif} > DEA ${f.dea}（前一日 DIF ${v('prevDif')} ≤ DEA ${v('prevDea')}）`:''
 if(code==='high')return f.close?`收盘 ${f.close} > 前 20 日最高价 ${v('priorHigh20')}`:''
 if(code==='volume')return f.volume?`成交量 ${f.volume} ≥ 前 5 日均量 ${v('avgVolume5')} × 2`:''
 if(code==='rise')return f.close?`收盘 ${f.close} > 5 个交易日前收盘 ${v('close5Ago')}`:''
 if(code==='ma_bull')return f.ma5?`MA5 ${f.ma5} > MA10 ${v('ma10')} > MA20 ${v('ma20')} > MA60 ${v('ma60')}`:''
 if(code==='pullback_ma20')return f.ma20?`最低 ${v('low')} · 收盘 ${v('close')} · MA20 ${f.ma20}（偏离 ${v('ma20DeviationPct')}%）`:''
 if(code==='macd_zero_cross')return f.dif?`DIF ${f.dif} > DEA ${v('dea')}（零轴上）`:''
 if(code==='macd_hist_turn')return f.macd?`MACD 柱 ${v('prevMacd')} → ${f.macd}`:''
 if(code==='not_chase')return f.changePercent?`当日涨跌 ${f.changePercent}% < 7%`:''
 if(code==='min_amount_100m'||code==='min_amount_50m')return f.avgAmount5Yuan?`5 日均成交额 ${(Number(f.avgAmount5Yuan)/1e8).toFixed(2)} 亿元`:''
 return ''
}
const factorEntries=computed(()=>Object.entries(factorLabels) as [keyof typeof factorLabels,string][])
const specFactors=computed(()=>data.value?.scoreSpec?.factors||[])
let timer:ReturnType<typeof setTimeout>|undefined,revision=0

function stop(){
 revision++
 clearTimeout(timer)
 loading.value=false
}

// —— 账号方案与本机偏好 ——
const plans=ref<ScreeningPlan[]>([]),activePlanId=ref(''),planName=ref('')
const planBusy=ref(false),planError=ref(''),planNotice=ref(''),confirmDelete=ref(false),plansLoading=ref(false)
const copyName=computed(()=>{
 const base=[...(planName.value||'方案').trim()].slice(0,24).join('')
 return base+' 副本'
})
function persistLocal(){
 try{localStorage.setItem(storageKey.value,JSON.stringify({rules:selected.value,model:model.value}))}catch{/* 本机存储不可用时仍可操作当前页 */}
}
function restoreLocal(){
 selected.value=['ma']
 model.value=false
 try{
  const pref=JSON.parse(localStorage.getItem(storageKey.value)||'null')
  if(Array.isArray(pref?.rules)&&pref.rules.length&&pref.rules.every((r:string)=>Object.hasOwn(rules,r))){
   selected.value=pref.rules.filter((r:string):r is Rule=>Object.hasOwn(rules,r))
   model.value=pref.model===true
  }
 }catch{note.value='本机偏好无法读取，已采用默认条件。'}
}
// —— 09：返回时恢复筛选与扫描结果（按账号存 sessionStorage，不跨标签页共享） ——
const resultKey=computed(()=>userId.value?'stock.screen.result.v1.'+userId.value:'stock.screen.result.v1.guest')
const openState=ref(false)
let restoringResult=false
function persistResult(){
 try{
  if(!data.value||data.value.state!=='DONE'){sessionStorage.removeItem(resultKey.value);return}
  sessionStorage.setItem(resultKey.value,JSON.stringify({selected:selected.value,model:model.value,page:page.value,open:openState.value,data:data.value}))
 }catch{/* 存储不可用或超出配额时只影响返回恢复，不影响当前页操作 */}
}
function restoreResult(){
 let saved:any=null
 try{saved=JSON.parse(sessionStorage.getItem(resultKey.value)||'null')}catch{saved=null}
 const valid=saved&&saved.data&&saved.data.state==='DONE'&&Array.isArray(saved.data.items)&&typeof saved.data.tradeDate==='string'
  &&Array.isArray(saved.selected)&&saved.selected.every((r:string)=>Object.hasOwn(rules,r))
 if(!valid){
  data.value=undefined;error.value='';page.value=1;openState.value=false
  return false
 }
 restoringResult=true
 selected.value=[...saved.selected]
 model.value=saved.model===true
 data.value=saved.data
 openState.value=saved.open===true
 void nextTick(()=>{
  // 等筛选/方案的 watcher 先把页码重置为 1 后，再恢复返回前所在页
  page.value=Math.max(1,Number(saved.page)||1)
  restoringResult=false
 })
 return true
}
function onScannerToggle(event:Event){
 const el=event.target as HTMLDetailsElement
 openState.value=el.open
 if(!el.open)stop()
 persistResult()
}
function applyPlan(plan:ScreeningPlan){
 activePlanId.value=plan.planId
 planName.value=plan.name
 const valid=plan.rules.filter((r):r is Rule=>Object.hasOwn(rules,r))
 if(valid.length)selected.value=valid
 model.value=plan.modelOnly
 confirmDelete.value=false
}
async function refreshPlans(){
 const list=await screeningPlans()
 plans.value=list
 if(activePlanId.value&&!list.some(p=>p.planId===activePlanId.value))activePlanId.value=''
 return list
}
async function loadPlans(){
 if(!userId.value){plans.value=[];activePlanId.value='';planName.value='';planError.value='';return}
 plansLoading.value=true;planError.value=''
 try{
  const list=await refreshPlans()
  if(!userId.value)return
  if(activePlanId.value){
   const current=list.find(p=>p.planId===activePlanId.value)
   if(current)planName.value=current.name
  }else if(list.length){
   applyPlan(list[0]!)
   planNotice.value='已载入账号方案：'+list[0]!.name
  }else{
   planNotice.value=userId.value?'尚未保存账号方案，可在下方填名称保存当前筛选条件。':'未登录时条件仅保存在本浏览器，登录后可保存账号方案。'
  }
 }catch(e){
  if(userId.value)planError.value='账号方案暂不可用：'+(e as Error).message+'；当前仍使用本机偏好。'
 }finally{plansLoading.value=false}
}
function onSelectPlan(){
 planNotice.value='';planError.value='';confirmDelete.value=false
 if(!activePlanId.value){planName.value='';return}
 const plan=plans.value.find(p=>p.planId===activePlanId.value)
 if(plan)applyPlan(plan)
}
async function savePlan(){
 planError.value='';planNotice.value=''
 if(!userId.value){
  persistLocal()
  planNotice.value='未登录：条件只保存在此浏览器；登录后可保存为账号方案并在其他设备恢复。'
  return
 }
 const name=planName.value.trim()
 if(!name){planError.value='请填写方案名称（1–30 字）。';return}
 if(planBusy.value)return
 const updating=!!activePlanId.value
 planBusy.value=true
 try{
  const saved=await saveScreeningPlan({planId:activePlanId.value||null,name,rules:selected.value,modelOnly:model.value})
  activePlanId.value=saved.planId;planName.value=saved.name
  await refreshPlans()
  planNotice.value=updating?'方案修改已保存。':'已保存为新方案，可在其他设备登录后载入。'
  persistLocal()
 }catch(e){planError.value=(e as Error).message}
 finally{planBusy.value=false}
}
async function copyPlan(){
 planError.value='';planNotice.value=''
 if(!userId.value){planError.value='请先登录后再复制账号方案。';return}
 if(!activePlanId.value){planError.value='请先选择要复制的账号方案。';return}
 if(planBusy.value)return
 planBusy.value=true
 try{
  const copied=await copyScreeningPlan(activePlanId.value,copyName.value)
  await refreshPlans()
  const current=plans.value.find(p=>p.planId===copied.planId)
  if(current)applyPlan(current)
  else applyPlan(copied)
  planNotice.value='已复制为「'+copied.name+'」。'
 }catch(e){planError.value=(e as Error).message}
 finally{planBusy.value=false}
}
async function removePlan(){
 planError.value='';planNotice.value=''
 if(!userId.value||!activePlanId.value||planBusy.value)return
 planBusy.value=true
 try{
  await deleteScreeningPlan(activePlanId.value)
  activePlanId.value=''
  const list=await refreshPlans()
  confirmDelete.value=false
  if(list.length)applyPlan(list[0]!)
  else planName.value=''
  planNotice.value='已删除方案；已有执行历史仍保留。'
 }catch(e){planError.value=(e as Error).message}
 finally{planBusy.value=false}
}

// —— 执行历史、自动记录与比较 ——
const pendingRun=ref<SaveRunInput|null>(null),runBusy=ref(false),runNotice=ref(''),runError=ref('')
const historyOpen=ref(false),runs=ref<ScreeningRunSummary[]>([]),runsLoading=ref(false),runsError=ref('')
const selectedRuns=ref<string[]>([]),compareBusy=ref(false),compareError=ref(''),comparison=ref<ScreeningComparison|null>(null)
const detail=ref<ScreeningRunDetail|null>(null),detailError=ref('')
function uuid(){
 const c=globalThis.crypto
 if(c?.randomUUID)return c.randomUUID()
 const bytes=new Uint8Array(16)
 if(c?.getRandomValues)c.getRandomValues(bytes)
 else for(let i=0;i<16;i++)bytes[i]=Math.floor(Math.random()*256)
 bytes[6]=(bytes[6]!&0x0f)|0x40;bytes[8]=(bytes[8]!&0x3f)|0x80
 const hex=[...bytes].map(b=>b.toString(16).padStart(2,'0')).join('')
 return `${hex.slice(0,8)}-${hex.slice(8,12)}-${hex.slice(12,16)}-${hex.slice(16,20)}-${hex.slice(20)}`
}
async function flushRun(){
 if(!pendingRun.value||runBusy.value)return
 runBusy.value=true;runError.value=''
 try{
  const runId=pendingRun.value.runId
  await saveScreeningRun(pendingRun.value)
  pendingRun.value=null
  runNotice.value='本次执行已保存到执行历史（编号 '+runId+'）。'
  if(historyOpen.value)void loadRuns()
 }catch(e){
  runError.value='执行记录暂未保存：'+(e as Error).message+'；可重试，将沿用同一执行编号。'
 }finally{runBusy.value=false}
}
async function recordRun(result:Scan){
 if(!userId.value||result.state!=='DONE'||!result.tradeDate)return
 if(pendingRun.value)await flushRun()
 if(pendingRun.value)return
 if(extSelected.value.length||boardsSelected.value.length||excludeSt.value){
  runNotice.value='当前筛选含实战形态/板块/排 ST 条件；为保证历史记录与筛选条件口径一致，本次未写入基础 6 项执行历史。'
  return
 }
 const hits=filtered.value.map(row=>({id:row.instrumentId,name:row.name||row.instrumentId,rules:row.rules}))
 const plan=plans.value.find(p=>p.planId===activePlanId.value)
 pendingRun.value={
  runId:uuid(),planId:activePlanId.value||null,planName:plan?.name||planName.value.trim()||'',
  rules:selected.value,modelOnly:model.value,tradeDate:result.tradeDate,
  scanned:result.scanned,participated:participated.value,missing:missing.value,failed:result.failed||0,
  hits
 }
 await flushRun()
}
async function loadRuns(){
 if(!userId.value){runs.value=[];return}
 runsLoading.value=true;runsError.value=''
 try{
  const list=await screeningRuns(undefined,20)
  runs.value=list
  const ids=new Set(list.map(r=>r.runId))
  selectedRuns.value=selectedRuns.value.filter(id=>ids.has(id))
  if(comparison.value&&(!ids.has(comparison.value.from.runId)||!ids.has(comparison.value.to.runId)))comparison.value=null
 }catch(e){runsError.value='执行历史暂不可用：'+(e as Error).message}
 finally{runsLoading.value=false}
}
function toggleHistory(){
 historyOpen.value=!historyOpen.value
 if(historyOpen.value)void loadRuns()
}
function toggleRun(id:string){
 const index=selectedRuns.value.indexOf(id)
 if(index>=0)selectedRuns.value=selectedRuns.value.filter(x=>x!==id)
 else if(selectedRuns.value.length<2)selectedRuns.value=[...selectedRuns.value,id]
 compareError.value=index<0&&selectedRuns.value.length>=2?'最多选择两次执行进行比较。':''
 comparison.value=null
}
async function compare(){
 const [from,to]=selectedRuns.value
 if(!from||!to||compareBusy.value)return
 compareBusy.value=true;compareError.value=''
 try{comparison.value=await compareScreeningRuns(from,to)}
 catch(e){compareError.value='比较暂不可用：'+(e as Error).message;comparison.value=null}
 finally{compareBusy.value=false}
}
async function showDetail(runId:string){
 detailError.value=''
 try{detail.value=await screeningRun(runId)}
 catch(e){detailError.value='明细读取失败：'+(e as Error).message;detail.value=null}
}
function ruleText(code:string){return code in rules?rules[code as Rule]:code}
function rulesText(codes:string[]){return codes.map(ruleText).join(' + ')}

let applying=false
watch(selected,()=>{page.value=1;if(!applying)persistLocal()},{deep:true})
watch(model,()=>{page.value=1;if(!applying)persistLocal()})
watch(storageKey,()=>{
 stop()
 data.value=undefined
 error.value=note.value=''
 planError.value='';planNotice.value='';planBusy.value=false
 plans.value=[];activePlanId.value='';planName.value='';confirmDelete.value=false
 pendingRun.value=null;runNotice.value=runError.value=''
 runs.value=[];selectedRuns.value=[];comparison.value=null;detail.value=null;runsError.value=compareError.value=detailError.value=''
 if(historyOpen.value)historyOpen.value=false
 applying=true
 restoreLocal()
 applying=false
 restoreResult()
 persistLocal()
 void loadPlans()
},{immediate:true})
watch(filtered,()=>{if(!restoringResult)page.value=1})
watch(page,()=>{persistResult()})
onBeforeUnmount(stop)

async function scan(id:number){
 loading.value=true
 error.value=''
 try{
  const result=await request<Scan>('/instruments/screen')
  if(id!==revision)return
  data.value=result
  if(result.state==='RUNNING'){
   timer=setTimeout(()=>void scan(id),4000)
   return
  }
  if(result.state==='FAILED')error.value='行情快照读取失败，请在 30 秒后重试。'
  else if(result.state==='DONE'){persistResult();void recordRun(result)}
 }catch{if(id===revision)error.value='筛选服务暂不可用，请重试。'}
 if(id===revision)loading.value=false
}
</script>
<template>
 <details id="scanner" class="scanner" :open="openState" @toggle="onScannerToggle">
  <summary>沪深全市场条件选股</summary>
  <div class="scanner-intro">
   <p class="compact-line">同一交易日快照 · 最近 21 个正常交易日 · 缺失不伪造命中</p>
   <InfoTip label="选股口径与数据缺失说明">
    <p>按同一交易日快照的最近 21 个正常交易日行情筛选，历史窗口不含当日。勾选多项须同时满足；数据不足、日期落后或停牌计入缺失，不伪造命中。</p>
   </InfoTip>
  </div>
  <p class="login-hint">{{userId?'已登录：选股方案保存在账号，执行记录自动保存。':'未登录：条件仅保存在本浏览器，登录后可保存账号方案并在其他设备恢复。'}}</p>
  <div class="preset-bar" role="group" aria-label="选股预设模板">
   <span>一键预设：</span>
   <button type="button" @click="applyPreset('pullback')">趋势回踩</button>
   <button type="button" @click="applyPreset('breakout')">放量突破</button>
   <button type="button" @click="applyPreset('trend')">稳健均线多头</button>
  </div>
  <div class="choices">
   <label v-for="(title,k) in rules" :key="k" :title="ruleDetails[k]"><input type="checkbox" v-model="selected" :value="k"> {{title}}</label>
   <label><input type="checkbox" v-model="model"> 仅看五日模型覆盖的股票</label>
  </div>
  <div class="ext-filters">
   <div class="ext-group"><strong>实战形态与风控：</strong>
    <label v-for="(label,key) in extLabels" :key="key"><input type="checkbox" v-model="extSelected" :value="key"> {{label}}</label>
   </div>
   <div class="ext-group"><strong>板块与排雷：</strong>
    <label v-for="(label,key) in boardLabels" :key="key"><input type="checkbox" v-model="boardsSelected" :value="key"> {{label}}</label>
    <label><input type="checkbox" v-model="excludeSt"> 排除 ST（当前简称）</label>
    <InfoTip label="ST 过滤口径"><p>按当前证券简称含 ST/*ST 过滤，非历史逐日 ST 状态。</p></InfoTip>
    <label>条件关系 <select v-model="matchMode" aria-label="基础条件组合方式"><option value="ALL">全部满足</option><option value="ANY">满足任意一项</option></select></label>
    <label>排序 <select v-model="sortBy" aria-label="结果排序方式"><option value="default">默认</option><option value="score">评分降序</option><option value="change">涨跌幅降序</option><option value="amount">5日均额降序</option><option value="hits">命中条数降序</option></select></label>
   </div>
  </div>
  <details class="spec"><summary>条件口径说明</summary>
   <ul>
    <li v-for="(text,k) in ruleDetails" :key="k"><strong>{{rules[k]}}</strong>：{{text}}</li>
   </ul>
  </details>
    <div v-if="userId" class="plans">
     <h3>选股方案</h3>
     <div class="row">
      <label>载入方案
       <select v-model="activePlanId" aria-label="选择选股方案" @change="onSelectPlan">
        <option value="">新方案（不载入）</option>
        <option v-for="p in plans" :key="p.planId" :value="p.planId">{{p.name}}</option>
       </select>
      </label>
      <label>方案名称 <input v-model="planName" type="text" maxlength="30" placeholder="1–30 字" aria-label="方案名称"></label>
      <button type="button" :disabled="planBusy||plansLoading||!planName.trim()" @click="savePlan">{{activePlanId?'保存修改':'保存为新方案'}}</button>
      <button type="button" :disabled="planBusy||!activePlanId" @click="copyPlan">复制为副本</button>
      <button type="button" :disabled="planBusy||!activePlanId" @click="confirmDelete=true">删除方案</button>
     </div>
     <div v-if="confirmDelete&&activePlanId" class="confirm" role="alertdialog" aria-label="确认删除方案">
      <p>删除方案「{{planName}}」？只会移除保存的条件，不影响已有执行历史。</p>
      <button type="button" :disabled="planBusy" @click="removePlan">确认删除</button>
      <button type="button" :disabled="planBusy" @click="confirmDelete=false">取消</button>
     </div>
     <p v-if="planError" role="alert" class="error">{{planError}}</p>
     <p v-if="planNotice" role="status" class="notice">{{planNotice}}</p>
    </div>
    <div v-else class="plans">
     <button type="button" @click="savePlan">保存到本机偏好</button>
     <p role="status" class="notice">{{planNotice||'登录后可保存账号方案并跨设备载入。'}}</p>
    </div>

  <div class="row">
   <button type="button" :disabled="loading||(!selected.length&&!extSelected.length)" @click="scan(++revision)">{{loading?'扫描中…':error?'重试':'查看全市场结果'}}</button>
   <button v-if="loading" type="button" @click="stop">停止查询进度</button>
  </div>
  <p role="status" class="notice">{{note}} {{error}}</p>
  <p v-if="!selected.length&&!extSelected.length" role="alert">请至少选择一个行情条件或实战形态条件。</p>
  <p v-else-if="model&&!ready" class="notice">模型范围暂未确认，请稍后再看或取消模型筛选。</p>
  <template v-else-if="data">
   <p role="status" data-test="screen-counts">行情日期 {{data.tradeDate||'—'}} · 扫描 {{data.scanned}} 只 · 命中 {{filtered.length}} 只 · {{hasExtraFilter?'未命中或被附加过滤':'不命中'}} {{nonHitCount}} 只 · 停牌 {{suspendedCount}} 只 · 数据不足 {{insufficientCount}} 只 · 读取失败 {{data.failed}} 只</p>
   <p class="notice" data-test="screen-participants">参与 {{participated}} 只（= 命中 + 不命中）；缺失 {{missing}} 只不参与命中判断：停牌 {{suspendedCount}} 只、数据不足 {{insufficientCount}} 只（无行情 / 行情日期落后 / 数据异常）。</p>
   <p v-if="missingBreakdown.length" class="notice">缺失原因：{{missingBreakdown.join('，')}}。缺失股票不参与命中判断。</p>
   <template v-if="data.state==='DONE'">
    <details v-if="data.industry?.groups.length">
     <summary>行业轮动 · {{data.industry.previous}} 至 {{data.industry.date}}</summary>
<p>{{data.industry.standard}} · 仅覆盖有同期分类与行情的可比样本，不随选股条件变化；按上涨家数占比变化排序，使用未复权收盘价。另有 {{data.industry.excluded}} 只候选缺少同期分类或日期不一致。</p>
<p v-if="industryCoverage" data-test="industry-coverage" :class="['coverage-line',industryCoverage.partial?'notice':'small']">
 行业比较样本 {{industryCoverage.comparable}} / 全目录 {{industryCoverage.scanned}}（{{industryCoverage.percent.toFixed(1)}}%）<template v-if="industryCoverage.partial">，当前为部分快照，未覆盖股票不参与行业轮动比较。</template>
</p>
     <div v-for="g in data.industry.groups" :key="g.name" class="hit">
      <strong>{{g.name}}</strong><span>上涨 {{g.previousUp}}/{{g.count}} → {{g.up}}/{{g.count}}</span>
      <span>{{g.up>g.previousUp?'+':''}}{{((g.up-g.previousUp)*100/g.count).toFixed(1)}} 个百分点</span>
     </div>
    </details>
    <p v-else class="notice">暂无可对齐的行业分类，暂不展示板块排名。</p>
    <p>匹配 {{filtered.length}} 只 · {{data.finished?new Date(data.finished).toLocaleString('zh-CN'):'计算完成'}}，结果复用 10 分钟。</p>
    <div class="score-note">
      <InfoTip label="评分规则与免责声明">
        <p>{{data.scoreSpec?.note||'评分仅按公开规则对最近 21 个交易日行情加权（0–100），不是上涨概率，也不构成投资建议。'}}</p>
        <p>版本 {{data.scoreSpec?.version||featureScoreVersion}}，总权重 {{data.scoreSpec?.totalWeight||100}}。</p>
      </InfoTip>
      <span>{{data.scoreSpec?.note||'评分仅按公开规则加权，不是上涨概率，也不构成投资建议。'}} 版本 {{data.scoreSpec?.version||featureScoreVersion}}</span>
    </div>
    <details v-if="specFactors.length" class="spec"><summary>评分因子与权重</summary>
     <ul><li v-for="factor in specFactors" :key="factor.key">{{factor.label}}（{{factor.weight}} 分）：{{factor.rule}}</li></ul>
    </details>
    <div class="hit" v-for="row in visible" :key="row.instrumentId" data-test="hit-row">
     <div class="hit-main">
      <router-link :to="stockRoute('/market/'+row.instrumentId,fromPath)">{{row.name}} · {{row.instrumentId}}</router-link>
      <small data-test="hit-date">行情日期 {{row.date}}</small>
      <span class="tags">{{[...row.rules.map(code=>ruleText(code)),...(row.extRules??[]).map(code=>extLabels[code]||code)].join(' + ')}}</span>
      <small v-if="row.board">{{boardLabels[row.board]||row.board}}<template v-if="row.changePercent"> · {{Number(row.changePercent)>=0?'+':''}}{{Number(row.changePercent).toFixed(2)}}%</template><template v-if="row.avgAmount5Yuan"> · 5日均额 {{(Number(row.avgAmount5Yuan)/1e8).toFixed(2)}}亿</template></small>
      <span class="score" v-if="row.score" :title="Object.entries(row.score.factors).filter(([,hit])=>hit).map(([key])=>factorLabels[key as keyof typeof factorLabels]||key).join('、')">{{row.score.score}} 分 <small>{{row.score.version}}</small></span>
      <span class="score missing-score" v-else>数据不足，不评分</span>
     </div>
     <ul v-if="row.facts&&[...row.rules,...(row.extRules??[])].some(code=>row.facts![code])" class="hit-facts" data-test="hit-facts">
      <li v-for="code in row.rules.filter(c=>row.facts&&row.facts[c])" :key="'core-'+code">{{ruleText(code)}}：{{factText(code,row.facts[code])}}</li>
      <li v-for="code in (row.extRules??[]).filter(c=>row.facts&&row.facts[c]&&factText(c,row.facts[c]))" :key="'ext-'+code">{{extLabels[code]||code}}：{{factText(code,row.facts[code])}}</li>
     </ul>
     <div v-if="row.score" class="factors">
      <span v-for="[key,label] in factorEntries" :key="key" class="factor" :class="{on:row.score.factors[key]}">{{label}}</span>
     </div>
     <div class="hit-actions">
      <button type="button" :disabled="busy||saved.includes(row.instrumentId)" @click="$emit('add',row.instrumentId)">{{saved.includes(row.instrumentId)?'已在自选':'加入自选'}}</button>
      <button type="button" @click="compareTray.toggle(row.instrumentId,row.name)">{{compareTray.has(row.instrumentId)?'移出对比篮':'+ 对比篮'}}</button>
      <button v-if="userId" type="button" @click="openQuickAlert({instrumentId:row.instrumentId,name:row.name,close:row.facts?.high?.close??row.facts?.rise?.close??row.facts?.pullback_ma20?.close??null,ma20:row.facts?.ma?.ma20??row.facts?.ma_bull?.ma20??row.facts?.pullback_ma20?.ma20??null})">快捷预警</button>
      <button v-if="userId" type="button" @click="openQuickOrder({instrumentId:row.instrumentId,name:row.name,close:row.facts?.high?.close??row.facts?.rise?.close??row.facts?.pullback_ma20?.close??null})">快捷下单</button>
     </div>
    </div>
    <div v-if="filtered.length>20" class="pager">
     <button type="button" :disabled="page<=1" @click="page--">上一页</button>
     {{page}} / {{Math.ceil(filtered.length/20)}}
     <button type="button" :disabled="page*20>=filtered.length" @click="page++">下一页</button>
    </div>
   </template>
  </template>
  <div v-if="userId&&pendingRun" class="run-warning" role="alert">
   <span>上一次执行记录尚未保存（编号 {{pendingRun.runId}}）。</span>
   <button type="button" :disabled="runBusy" @click="flushRun">{{runBusy?'重试中…':'重试保存记录'}}</button>
  </div>
  <p v-if="runError" role="alert" class="error">{{runError}}</p>
  <p v-else-if="runNotice" role="status" class="notice">{{runNotice}}</p>
  <div v-if="userId" class="history">
   <button type="button" :disabled="!userId" @click="toggleHistory">{{historyOpen?'收起执行历史':'查看执行历史'}}</button>
   <template v-if="historyOpen">
    <div class="row">
     <button type="button" :disabled="runsLoading" @click="loadRuns">{{runsLoading?'读取中…':'刷新执行历史'}}</button>
     <button type="button" :disabled="selectedRuns.length!==2||compareBusy" @click="compare">{{compareBusy?'比较中…':'比较所选两次执行'}}</button>
     <span class="notice">已选 {{selectedRuns.length}}/2（选择两次执行）</span>
    </div>
    <p v-if="runsError" role="alert" class="error">{{runsError}}</p>
    <p v-else-if="!runsLoading&&!runs.length" class="notice">暂无执行历史。完成一次扫描后会自动保存。</p>
    <div v-for="run in runs" :key="run.runId" class="run-row">
     <label><input type="checkbox" :checked="selectedRuns.includes(run.runId)" :disabled="!selectedRuns.includes(run.runId)&&selectedRuns.length>=2" @change="toggleRun(run.runId)">
      {{new Date(run.createdAt).toLocaleString('zh-CN')}} · {{run.planName||'临时条件'}} · 行情日 {{run.tradeDate}} · 命中 {{run.hitCount}} 只 · 参与 {{run.participated}} · 缺失 {{run.missing}}</label>
     <small>{{rulesText(run.rules)}}{{run.modelOnly?' · 仅模型覆盖':''}}</small>
     <button type="button" @click="showDetail(run.runId)">查看命中</button>
    </div>
    <p v-if="detailError" role="alert" class="error">{{detailError}}</p>
    <div v-else-if="detail" class="detail" role="region" aria-label="执行明细">
     <p>明细 · 行情日 {{detail.run.tradeDate}} · {{rulesText(detail.run.rules)}} · 命中 {{detail.hits.length}} 只</p>
     <p v-if="!detail.hits.length" class="notice">该次执行没有命中股票。</p>
     <span v-for="hit in detail.hits" :key="hit.id" class="chip">{{hit.name}} {{hit.id}}</span>
    </div>
    <p v-if="compareError" role="alert" class="error">{{compareError}}</p>
    <div v-if="comparison" class="comparison" role="region" aria-label="执行比较结果">
     <h3>两次执行比较</h3>
     <p>条件变化：{{comparison.conditionChanged?'是':'否'}}（{{rulesText(comparison.from.rules)}}{{comparison.from.modelOnly?' · 仅模型覆盖':''}} → {{rulesText(comparison.to.rules)}}{{comparison.to.modelOnly?' · 仅模型覆盖':''}}）</p>
     <p>行情日期变化：{{comparison.dateChanged?'是':'否'}}（{{comparison.from.tradeDate}} → {{comparison.to.tradeDate}}）</p>
     <p>缺失变化：{{comparison.missingDiff.fromMissing}} → {{comparison.missingDiff.toMissing}}（{{comparison.missingDiff.delta>0?'+':''}}{{comparison.missingDiff.delta}}）；参与 {{comparison.missingDiff.fromParticipated}} → {{comparison.missingDiff.toParticipated}}。</p>
     <p>新增命中 {{comparison.hitDiff.addedCount}} 只：<span v-for="id in comparison.hitDiff.added" :key="id" class="chip added">{{id}}</span><span v-if="!comparison.hitDiff.added.length" class="notice">无</span></p>
     <p>移除命中 {{comparison.hitDiff.removedCount}} 只：<span v-for="id in comparison.hitDiff.removed" :key="id" class="chip removed">{{id}}</span><span v-if="!comparison.hitDiff.removed.length" class="notice">无</span></p>
     <p>保留命中 {{comparison.hitDiff.keptCount}} 只：<span v-for="id in comparison.hitDiff.kept" :key="id" class="chip">{{id}}</span><span v-if="!comparison.hitDiff.kept.length" class="notice">无</span></p>
     <p class="notice">比较仅用于区分条件变化与缺失差异，不表示因果或收益。</p>
    </div>
   </template>
  </div>
 </details>
</template>
<style scoped>
.scanner{margin-bottom:16px;line-height:1.65;overflow-wrap:anywhere}
.scanner-intro,.score-note{display:flex;align-items:center;gap:2px;flex-wrap:wrap;margin:4px 0}
.compact-line{margin:0;color:var(--muted);font-size:.88rem}
.score-note span{color:var(--muted);font-size:.85rem}
summary{cursor:pointer;font-weight:650}
.choices{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(240px,100%),1fr))}
.preset-bar{display:flex;flex-wrap:wrap;align-items:center;gap:6px;margin:6px 0;font-size:.88rem}
.preset-bar button{min-height:34px;padding:2px 10px;font-size:.84rem}
.ext-filters{display:grid;gap:6px;margin:6px 0;padding:8px 10px;border:1px solid var(--border);border-radius:8px;font-size:.86rem}
.ext-group{display:flex;flex-wrap:wrap;align-items:center;gap:4px 10px}
label{padding-block:6px;cursor:pointer}
button{min-height:42px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;color:inherit;background:var(--surface);cursor:pointer}
button:disabled{opacity:.6;cursor:not-allowed}
input[type=text],select{min-height:40px;padding:4px 8px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:inherit;max-width:100%}
.row{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:8px 0}
.notice,small,p{color:var(--muted)}
.error{color:light-dark(#b42318,#ffb4ab)}
.login-hint{font-size:.9rem}
.hit{border-top:1px solid var(--border);display:flex;flex-direction:column;gap:6px;padding:8px 0}
.hit-main{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.hit-main a{margin-right:auto;font-weight:600}
.tags{font-size:.88rem;color:var(--muted)}
.score{border:1px solid var(--border);border-radius:999px;padding:2px 10px;font-weight:600}
.missing-score{font-weight:400;color:var(--muted)}
.hit-actions{display:flex;flex-wrap:wrap;gap:6px;align-items:center}
.hit-facts{margin:0;padding-left:20px;font-size:.88rem;color:var(--muted);line-height:1.7}
.factors{display:flex;flex-wrap:wrap;gap:6px}
.factor{font-size:.8rem;border:1px solid var(--border);border-radius:999px;padding:1px 8px;color:var(--muted)}
.factor.on{color:inherit;border-color:var(--accent);background:color-mix(in srgb,var(--accent) 14%,transparent)}
.plans,.history,.confirmation,.comparison{margin-top:12px;padding-top:8px;border-top:1px dashed var(--border)}
.plans h3,.comparison h3{font-size:1rem;margin:6px 0}
.spec{margin:6px 0;font-size:.9rem}
.spec ul{margin:4px 0;padding-left:20px}
.confirm{border:1px solid var(--border);border-radius:8px;padding:8px;margin:8px 0}
.pager{display:flex;gap:8px;align-items:center;margin-top:8px}
.run-warning{border:1px solid light-dark(#f0b429,#8a6d1d);border-radius:8px;padding:8px;margin-top:8px;display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.run-row{border-top:1px solid var(--border);padding:6px 0;display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.run-row label{flex:1 1 100%;padding:0}
.run-row small{flex:1 1 auto}
.detail,.comparison{border:1px solid var(--border);border-radius:8px;padding:10px;margin-top:8px}
.chip{display:inline-block;margin:2px 4px 2px 0;padding:1px 8px;border:1px solid var(--border);border-radius:999px;font-size:.85rem}
.chip.added{border-color:light-dark(#b42318,#ffb4ab);color:light-dark(#b42318,#ffb4ab)}
.chip.removed{border-color:light-dark(#027a48,#75e0a7);color:light-dark(#027a48,#75e0a7)}
@media(max-width:480px){.row label{flex:1 1 100%}.row select,.row input[type=text]{width:100%}}
</style>
