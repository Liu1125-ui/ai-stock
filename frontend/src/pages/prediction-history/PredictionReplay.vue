<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import {predictionHistory,type PredictionRecord} from '../../api/predictions'
import {verificationHistory,type VerificationHistory,type VerificationPoint} from '../../api/verifications'

const props=defineProps<{names?:Map<string,string>}>()
interface Candidate{record:PredictionRecord;check:VerificationHistory;verified:number}
const STEP_MS=900
const open=ref(false),busy=ref(false),error=ref(''),candidateNote=ref('')
const failedReads=ref(0)
const candidates=ref<Candidate[]>([])
const selectedId=ref('')
const revealed=ref(0),playing=ref(false)
let timer:ReturnType<typeof setInterval>|null=null
let generation=0

function stop(){if(timer){clearInterval(timer);timer=null}playing.value=false}
function stockLabel(id:string){return props.names?.get(id)||id}
function rowCount(check:VerificationHistory){
 const points=check.current?.result.points??[]
 return points.filter(p=>p.state==='VERIFIED').length
}
const selected=computed(()=>candidates.value.find(c=>c.record.predictionId===selectedId.value)??null)
const allSteps=computed(()=>{
 const current=selected.value
 if(!current)return []
 const record=current.record, check=current.check
 const points=new Map<number,VerificationPoint>()
 for(const p of check.expectedPoints??[])points.set(p.step,p)
 for(const p of check.current?.result.points??[])points.set(p.step,p)
 return [1,2,3,4,5].map(step=>{
  const point=points.get(step)
  const predicted=record.snapshot?.prediction.points.find(p=>p.step===step)
  return {
   step,
   targetDate:point?.targetDate??predicted?.targetDate??'',
   referencePrice:point?.referencePrice??predicted?.referencePrice??'—',
   state:point?.state??'UNKNOWN',
   actualPrice:point?.state==='VERIFIED'?point.actualPrice??null:null,
   signedError:point?.state==='VERIFIED'?point.signedError??null:null,
   absoluteError:point?.state==='VERIFIED'?point.absoluteError??null:null,
  }
 })
})
// 未揭示的交易日不进入渲染数据，确保 DOM 中不存在后续实际值与误差。
const visibleSteps=computed(()=>allSteps.value.slice(0,revealed.value))
const originDate=computed(()=>selected.value?.record.snapshot?.input.originDate??'—')
const originClose=computed(()=>selected.value?.record.snapshot?.input.originRawClose??'—')
const modelLabel=computed(()=>{
 const r=selected.value?.record
 return r?[r.modelSnapshot?.artifactId,'r'+r.modelSnapshot?.revision].join(' / '):'—'
})

import {verificationState} from '../prediction/verificationState'
function stateText(state:string,date:string){
 const label=verificationState(state,date,selected.value?.check.cutoffDate)
 return state==='VERIFIED'?label:label+'，留空'
}
const chart=computed(()=>{
 const rows=allSteps.value
 if(!rows.length)return {forecast:'',dots:[],segments:[]}
 const visible=visibleSteps.value
 const actualValues=visible.map(s=>typeof s.actualPrice==='string'&&s.actualPrice.trim()!==''&&Number.isFinite(Number(s.actualPrice))?Number(s.actualPrice):null)
 const forecastValues=rows.map(s=>Number(s.referencePrice))
 const values=[...forecastValues.filter(Number.isFinite),...actualValues.filter((v):v is number=>v!==null)]
 if(!values.length)return {forecast:'',dots:[],segments:[]}
 const low=Math.min(...values),span=Math.max(...values)-low||1
 const xy=(value:number,index:number)=>({x:40+index*110,y:170-(value-low)/span*120})
 const forecast=rows.map((s,i)=>{const p=xy(Number(s.referencePrice),i);return `${p.x},${p.y}`}).join(' ')
 const dots=actualValues.flatMap((v,i)=>v===null?[]:[{...xy(v,i),step:i+1}])
 const segments=actualValues.flatMap((v,i)=>i>0&&v!==null&&actualValues[i-1]!==null?[{a:xy(actualValues[i-1]!,i-1),b:xy(v,i),step:i+1}]:[])
 return {forecast,dots,segments}
})

function start(){
 stop()
 if(!selected.value)return
 if(revealed.value>=5)revealed.value=0
 playing.value=true
 timer=setInterval(()=>{
  if(revealed.value>=5){stop();return}
  revealed.value+=1
  if(revealed.value>=5)stop()
 },STEP_MS)
}
function togglePlay(){
 if(playing.value){stop();return}
 if(!selected.value)return
 if(revealed.value>=5)revealed.value=0
 start()
}
function previous(){
 stop()
 if(revealed.value>0)revealed.value-=1
}
function restart(){
 stop()
 revealed.value=0
 if(selected.value)start()
}
watch(selectedId,()=>{
 stop();revealed.value=0
 if(selected.value)start()
})

async function loadCandidates(){
 const id=++generation
 busy.value=true;error.value='';candidateNote.value='';failedReads.value=0
 candidates.value=[];selectedId.value='';revealed.value=0;stop()
 const records=new Map<string,PredictionRecord>()
 try{
  for(let page=1;page<=5&&records.size<30;page++){
   const list=await predictionHistory(page)
   if(id!==generation)return
   for(const row of list.items){
    if(!row.hidden&&row.horizon===5&&row.state==='SUCCEEDED'&&row.snapshot)records.set(row.predictionId,row)
    if(records.size===30)break
   }
   if(!list.items.length||list.page*list.size>=list.total)break
  }
 }catch(e){
  if(id!==generation)return
  busy.value=false;error.value=(e as Error).message+' 读取历史预测列表失败，请重试。';return
 }
 const queue=[...records.values()]
 const found:Candidate[]=[]
 let failed=0
 async function worker(){
  while(id===generation){
   const record=queue.shift()
   if(!record)return
   try{
    const check=await verificationHistory(record.predictionId)
    if(id!==generation)return
    if(check.predictionId===record.predictionId&&rowCount(check)>0)found.push({record,check,verified:rowCount(check)})
   }catch{if(id===generation)failed++}
  }
 }
 await Promise.all([worker(),worker()])
 if(id!==generation)return
 found.sort((a,b)=>b.record.createdAt.localeCompare(a.record.createdAt))
 candidates.value=found
 failedReads.value=failed
 if(!found.length&&failed>0){
  error.value=`核验记录读取失败（${failed} 条未读到），请稍后重试。`
  candidateNote.value=''
 }else{
  candidateNote.value=failed?`另有 ${failed} 条记录核验读取失败，未列入可选列表，可重试。`:''
 }
 busy.value=false
}
function toggle(){
 open.value=!open.value
 if(open.value)void loadCandidates()
 else {generation++;stop();candidates.value=[];selectedId.value='';revealed.value=0}
}
onBeforeUnmount(()=>{generation++;stop()})
</script>

<template>
<section class="replay" aria-label="历史预测回放">
 <button type="button" class="toggle" :aria-expanded="open" @click="toggle">{{open?'收起':'查看'}}历史预测回放</button>
 <div v-if="open" aria-live="polite">
  <p class="hint">只读取本人已保存的预测与核验记录，从预测原点开始逐日揭示真实价格与误差；未揭示的交易日不会提前显示实际值，缺失或停牌日留空、不补值。</p>
  <p v-if="busy" role="status">正在查找本人已核验的五日预测记录…</p>
  <template v-else>
   <p v-if="error" role="alert">{{error}} <button type="button" data-test="replay-retry" @click="loadCandidates">重试</button></p>
   <template v-else>
    <p v-if="!candidates.length" data-test="replay-empty">暂无可回放的已核验记录：需要至少一个交易日已取得真实行情核验的本人五日预测。</p>
    <template v-else>
     <p v-if="candidateNote" role="status">{{candidateNote}}</p>
     <label class="selector">选择已核验记录
      <select v-model="selectedId" data-test="replay-select">
       <option value="">请选择本人已核验记录</option>
       <option v-for="c in candidates" :key="c.record.predictionId" :value="c.record.predictionId">
        {{stockLabel(c.record.instrumentId)}} · {{c.record.createdAt.slice(0,10)}} · 已核验 {{c.verified}}/5 · 编号 {{c.record.predictionId.slice(0,8)}}
       </option>
      </select>
     </label>
     <template v-if="selected">
      <div class="origin" data-test="replay-origin">
       <h4>预测原点</h4>
       <dl>
        <div><dt>原点日期（输入最后交易日）</dt><dd>{{originDate}}</dd></div>
        <div><dt>原点收盘价</dt><dd>{{originClose}} 元</dd></div>
        <div><dt>模型版本</dt><dd>{{modelLabel}}</dd></div>
        <div><dt>回放记录编号</dt><dd>{{selected.record.predictionId}}</dd></div>
       </dl>
      </div>
      <div class="controls" role="group" aria-label="回放控制">
       <button type="button" :disabled="revealed>=5&&!playing" data-test="replay-toggle" @click="togglePlay">{{playing?'暂停':revealed>=5?'已回放完':'继续'}}</button>
       <button type="button" :disabled="revealed<=0" data-test="replay-prev" @click="previous">上一步</button>
       <button type="button" data-test="replay-restart" @click="restart">重播</button>
       <span role="status" data-test="replay-progress">已揭示 {{revealed}}/5 个交易日</span>
      </div>
      <figure class="chart">
       <figcaption>虚线：原预测参考价格（五个目标日）；圆点与实线：已揭示的已核验实际价格。缺失日不连线。</figcaption>
       <svg viewBox="0 0 540 210" role="img" aria-label="历史预测回放价格对照图；数值见下方逐日表">
        <path d="M40 20 V180 H500" fill="none" stroke="var(--border)"/>
        <polyline :points="chart.forecast" fill="none" stroke="var(--accent)" stroke-width="2" stroke-dasharray="6 4"/>
        <line v-for="s in chart.segments" :key="'l'+s.step" :x1="s.a.x" :y1="s.a.y" :x2="s.b.x" :y2="s.b.y" stroke="var(--ink)" stroke-width="2"/>
        <circle v-for="p in chart.dots" :key="'d'+p.step" :cx="p.x" :cy="p.y" r="4" fill="var(--ink)"/>
        <text v-for="(s,i) in allSteps" :key="'t'+s.step" :x="40+i*110" y="204" text-anchor="middle" fill="var(--muted)" font-size="12">{{s.targetDate.slice(5)}}</text>
       </svg>
      </figure>
      <div class="table-wrap" tabindex="0" role="region" aria-label="逐日回放实际价格与误差">
       <table data-test="replay-table">
        <caption>原点股本口径（元）；有符号误差＝参考价格－实际价格。未揭示或缺失的交易日留空。</caption>
        <thead><tr><th>步骤</th><th>目标交易日</th><th>参考价格</th><th>实际价格</th><th>有符号误差</th><th>绝对误差</th><th>状态</th></tr></thead>
        <tbody>
         <tr data-test="replay-origin-row">
          <td>原点</td><td>{{originDate}}</td><td>—</td><td>{{originClose}}</td><td>—</td><td>—</td><td>预测原点收盘</td>
         </tr>
         <tr v-for="s in visibleSteps" :key="s.step" :data-step="s.step" data-test="replay-row">
          <td>第 {{s.step}} 日</td>
          <td>{{s.targetDate}}</td>
          <td>{{s.referencePrice}}</td>
          <td>{{s.state==='VERIFIED'&&s.actualPrice!=null?s.actualPrice:'—'}}</td>
          <td>{{s.state==='VERIFIED'&&s.signedError!=null?s.signedError:'—'}}</td>
          <td>{{s.state==='VERIFIED'&&s.absoluteError!=null?s.absoluteError:'—'}}</td>
          <td>{{stateText(s.state,s.targetDate)}}</td>
         </tr>
        </tbody>
       </table>
      </div>
      <p class="hint">回放只读取旧记录，不重新预测、不修改核验结果；缺失日留空，不估算、不补前值。</p>
     </template>
    </template>
   </template>
  </template>
 </div>
</section>
</template>

<style scoped>
.replay{margin:16px 0;color:var(--ink);overflow-wrap:anywhere}
.toggle{font:inherit;min-height:42px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:inherit;cursor:pointer}
.toggle:focus-visible,button:focus-visible,select:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.hint{color:var(--muted);font-size:.9em;line-height:1.6}
button,select{font:inherit;min-height:40px;padding:6px 12px;border-radius:8px;border:1px solid var(--border);background:var(--surface);color:inherit;cursor:pointer}
button:disabled{opacity:.5;cursor:not-allowed}
.selector{display:flex;flex-direction:column;gap:6px;max-width:560px;margin:10px 0;color:var(--muted)}
.selector select{max-width:100%;color:var(--ink)}
.origin{margin:12px 0;padding:12px;border:1px solid var(--border);border-radius:10px;background:light-dark(#f8fafc,#1b2637)}
.origin h4{margin:0 0 8px;font-size:.95em}
.origin dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,200px),1fr));gap:8px 14px;margin:0}
.origin dt{font-size:.78em;color:var(--muted)}
.origin dd{margin:2px 0 0;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.controls{display:flex;flex-wrap:wrap;gap:10px;align-items:center;margin:10px 0}
.chart{margin:10px 0}
.chart figcaption{font-size:.85em;color:var(--muted);margin-bottom:4px}
.chart svg{display:block;width:100%;max-width:700px;height:auto}
.table-wrap{overflow-x:auto;margin:10px 0}
table{border-collapse:collapse;width:100%;min-width:620px;font-size:.9em;font-variant-numeric:tabular-nums}
caption{text-align:left;color:var(--muted);padding:6px 0;line-height:1.5}
th,td{padding:8px 10px;border-bottom:1px solid var(--border);text-align:left;white-space:nowrap}
</style>
