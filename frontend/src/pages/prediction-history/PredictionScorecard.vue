<script setup lang="ts">
import {computed,onBeforeUnmount,ref} from 'vue'
import {predictionHistory,type PredictionRecord} from '../../api/predictions'
import {request} from '../../api/auth'
import {verificationHistory} from '../../api/verifications'
import {collect,cutoff,type Sample} from './scorecard'

defineProps<{names?:Map<string,string>}>()
const open=ref(false),busy=ref(false),failed=ref(0),scanned=ref(0),partial=ref(false)
type Target=Pick<Sample,'stock'|'version'|'step'|'date'>
interface Totals {count:number;modelSum:number;baseSum:number;wins:number;directions:number;hits:number;pending:number}
interface Group {key:Target;totals:Totals}
interface Card {scanned:number;failed:number;groups:Group[]}
const groups=ref<Group[]>([])
const unavailable=ref(false),legacy=ref(false)
const empty=():Totals=>({count:0,modelSum:0,baseSum:0,wins:0,directions:0,hits:0,pending:0})
function combine(rows:Group[]){
  const sum=empty()
  for(const {totals} of rows){
    for(const k of Object.keys(sum) as (keyof Totals)[])sum[k]+=totals[k]
  }
  return {...sum,model:sum.count?sum.modelSum/sum.count:null,base:sum.count?sum.baseSum/sum.count:null}
}
const days=ref(90),stock=ref(''),version=ref(''),step=ref(0)

const stocks=computed(()=>[...new Set(groups.value.map(r=>r.key.stock))])
const versions=computed(()=>[...new Set(groups.value.map(r=>r.key.version))])
const asOf=ref(new Date())
const from=computed(()=>cutoff(days.value,asOf.value))
const through=computed(()=>cutoff(1,asOf.value))
const matches=(r:Target)=>r.date>=from.value&&r.date<=through.value
    &&(!stock.value||r.stock===stock.value)&&(!version.value||r.version===version.value)
const baseFiltered=computed(()=>groups.value.filter(r=>matches(r.key)))
const selected=computed(()=>baseFiltered.value.filter(r=>!step.value||r.key.step===step.value))
const summary=computed(()=>combine(selected.value))
const dates=computed(()=>new Set(selected.value.filter(r=>r.totals.count).map(r=>r.key.date)).size)
const byStep=computed(()=>[1,2,3,4,5].map(step=>({step,...combine(baseFiltered.value.filter(r=>r.key.step===step))})))
const incomplete=computed(()=>partial.value||failed.value>0)
function percent(n:number){return (100*n).toFixed(2)+'%'}
let generation=0
onBeforeUnmount(()=>{generation++})
function toggle(){
  open.value=!open.value
  if(open.value)void load()
  else {generation++;groups.value=[]}
}
async function load(){
  const id=++generation
  busy.value=true
  partial.value=false
  failed.value=scanned.value=0
  legacy.value=false
  unavailable.value=false
  groups.value=[]
  asOf.value=new Date()
  try{
    const card=await request<Card>('/predictions/scorecard')
    if(id!==generation)return
    groups.value=card.groups
    scanned.value=card.scanned
    failed.value=card.failed
    finish()
    return
  }catch(error){
    if(id!==generation)return
    if((error as {status?:number})?.status!==404){
      unavailable.value=true
      busy.value=false
      return
    }
  }
  // 兼容尚未部署聚合接口的旧服务。
  const records=new Map<string,PredictionRecord>()
  const data:Sample[]=[]
  try{
    for(let page=1;page<=200;page++){
      const list=await predictionHistory(page)
      if(id!==generation)return
      for(const row of list.items){
        if(!row.hidden)records.set(row.predictionId,row)
      }
      if(list.page*list.size>=list.total)break
      if(!list.items.length||page===200){partial.value=true;break}
    }
  }catch{
    if(id!==generation)return
    partial.value=true
  }
  scanned.value=records.size
  const outstanding:Target[]=[]
  const queue=[...records.values()].filter(r=>r.horizon===5&&r.state==='SUCCEEDED')
  legacy.value=true
  async function worker(){
    while(id===generation){
      const record=queue.shift()
      if(!record)return
      try{
        const check=await verificationHistory(record.predictionId)
        if(id!==generation)return
        if(check.predictionId!==record.predictionId||!record.snapshot){failed.value++;continue}
        const current=check.current?.result.points??[]
        data.push(...collect(record,current))
        // 当前核验覆盖预期点，缺失的步长才从原始预测补齐。
        const targets=new Map<number,string>()
        for(const p of record.snapshot.prediction?.points??[])targets.set(p.step,p.targetDate)
        for(const p of [...(check.expectedPoints??[]),...current]){
          if(p.state==='WAITING'||p.state==='PENDING')targets.set(p.step,p.targetDate)
          else targets.delete(p.step)
        }
        const model=record.modelSnapshot
        for(const [step,date] of targets){
          if(Number.isInteger(step)&&step>=1&&step<=5)outstanding.push({
            stock:record.instrumentId,version:[record.modelId,model.artifactId,'r'+model.revision].join(' · '),step,date
          })
        }
      }catch{if(id===generation)failed.value++}
    }
  }
  await Promise.all([worker(),worker(),worker()])
  if(id!==generation)return
  groups.value=[
    ...data.map(key=>({key,totals:{...empty(),count:1,modelSum:key.model,baseSum:key.base,
      wins:Number(key.model<key.base),directions:Number(typeof key.hit==='boolean'),hits:Number(key.hit===true)}})),
    ...outstanding.map(key=>({key,totals:{...empty(),pending:1}}))
  ]
  finish()
}
function finish(){
  if(!stocks.value.includes(stock.value))stock.value=''
  if(!versions.value.includes(version.value))version.value=''
  busy.value=false
}
</script>
<template>
<section class="score">
  <button type="button" :aria-expanded="open" @click="toggle">{{open?'收起':'查看'}}预测模型成绩单</button>
  <div v-if="open" aria-live="polite">
    <p v-if="busy">正在读取本人预测和核验记录…</p>
    <p v-else-if="unavailable" role="alert">成绩单暂时无法读取，原预测已保留。<button @click="load">重试</button></p>
    <template v-else>
      <p v-if="incomplete" role="alert" data-test="scorecard-incomplete">{{partial?'历史列表分页读取失败，仅统计已成功读取的记录。':''}}{{failed?failed+' 条核验读取失败。':''}}统计不完整，结果可能偏少或偏差。 <button data-retry @click="load">重试</button></p>
      <p>{{partial?"已读取本人部分":"已读取本人全部"}} {{scanned}} 条可见预测{{legacy?"（兼容模式，含未成功记录）":"（成功的五日记录）"}}；有效点 {{summary.count}} 个、不同目标日期 {{dates}} 个、待核验点 {{summary.pending}} 个。不同目标日期按有效点去重，待核验点仅计所选期间内截至今天的目标。误差仅统计已有实际价格的五日预测；模型与价格不变基线只比较同一批同时具备两种误差的有效日期。</p>
      <div class="filters">
        <select v-model="days" aria-label="统计期间"><option v-for="d in [30,90,180]" :key="d" :value="d">近 {{d}} 天</option></select>
        <select v-model="stock" aria-label="股票"><option value="">全部股票</option><option v-for="s in stocks" :key="s" :value="s">{{names?.get(s) || s}}</option></select>
        <select v-model="version" aria-label="模型版本"><option value="">全部模型版本</option><option v-for="v in versions" :key="v" :value="v">{{v}}</option></select>
        <select v-model="step" aria-label="预测天数"><option :value="0">全部预测天数</option><option v-for="i in 5" :key="i" :value="i">T+{{i}}</option></select>
      </div>
      <template v-if="summary.model!==null&&summary.base!==null">
        <p><strong>{{summary.count}} 个有效样本 · {{percent(summary.model)===percent(summary.base)?'模型误差与不变价基线显示值接近':summary.model<summary.base?'模型误差低于不变价基线':'模型误差高于不变价基线'}}（模型 {{percent(summary.model)}} vs 不变价基线 {{percent(summary.base)}}）</strong></p>
        <dl>
          <div><dt>有效样本数</dt><dd>{{summary.count}}</dd></div>
          <div><dt>模型平均误差</dt><dd>{{percent(summary.model)}}</dd></div>
          <div><dt>不变价平均误差</dt><dd>{{percent(summary.base)}}</dd></div>
          <div><dt>方向命中</dt><dd>{{summary.directions?percent(summary.hits/summary.directions):'—'}} <small>{{summary.hits}}/{{summary.directions}}</small></dd></div>
          <div><dt>误差小于不变价</dt><dd>{{percent(summary.wins/summary.count)}} <small>{{summary.wins}}/{{summary.count}}</small></dd></div>
        </dl>
        <p>不变价假设收盘价保持在预测原点。两组均按相同预测点计算绝对误差，除以各自原点收盘价后取平均。方向仅统计有判断的点。不同预测可能覆盖同一交易日，结果仅反映个人历史样本。</p>
      </template>
      <p v-else>暂无符合条件的核验数据。</p>
      <div class="table-wrap">
        <table data-test="scorecard-by-step" aria-label="第1至5日预测误差分项">
          <caption>第 1–5 日分项（按上方期间、股票、模型版本筛选；模型与基线只比较同批有效日期，样本不足不显示均值）</caption>
          <thead><tr><th>预测天数</th><th>有效样本数</th><th>模型平均误差</th><th>价格不变基线平均误差</th><th>方向命中</th></tr></thead>
          <tbody>
            <tr v-for="row in byStep" :key="row.step" :data-step="row.step">
              <td>T+{{row.step}}</td>
              <td data-test="step-count">{{row.count}}</td>
              <td>{{row.model==null?'—':percent(row.model)}}</td>
              <td>{{row.base==null?'—':percent(row.base)}}</td>
              <td>{{row.directions?row.hits+'/'+row.directions:'—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </div>
</section>
</template>
<style scoped>
.score{margin:1rem 0;color:var(--ink);overflow-wrap:anywhere}
.score p,dt{color:var(--muted);line-height:1.6;font-size:.93rem}
strong{color:var(--ink)}
button,select{background:var(--surface);color:inherit;border:1px solid var(--border);border-radius:8px;min-height:42px;padding:6px 12px;max-width:100%;cursor:pointer}
.filters,dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,155px),1fr));gap:10px}
dl div{padding:12px;border:1px solid var(--border);border-radius:10px}
dd{margin:.4rem 0 0;font-size:1.2rem;font-weight:650;font-variant-numeric:tabular-nums}
small{font-size:.8rem;color:var(--muted)}
.table-wrap{overflow-x:auto;margin:12px 0}
table{border-collapse:collapse;width:100%;min-width:560px;font-size:.9rem}
caption{text-align:left;color:var(--muted);padding:6px 0;font-size:.85rem;line-height:1.5}
th,td{padding:8px 10px;border-bottom:1px solid var(--border);text-align:right;white-space:nowrap;font-variant-numeric:tabular-nums}
th:first-child,td:first-child{text-align:left}
</style>
