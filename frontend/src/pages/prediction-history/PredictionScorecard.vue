<script setup lang="ts">
import {computed,onBeforeUnmount,ref} from 'vue'
import {predictionHistory,type PredictionRecord} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import {collect,cutoff,summarize,summarizeByStep,type Sample} from './scorecard'

defineProps<{names?:Map<string,string>}>()
const open=ref(false),busy=ref(false),failed=ref(0),scanned=ref(0),partial=ref(false)
const predictions=ref(0),dates=ref(0),pending=ref(0)
const days=ref(90),stock=ref(''),version=ref(''),step=ref(0)
const samples=ref<Sample[]>([])
const stocks=computed(()=>[...new Set(samples.value.map(r=>r.stock))])
const versions=computed(()=>[...new Set(samples.value.map(r=>r.version))])
const asOf=ref(new Date())
const baseFiltered=computed(()=>{
  const from=cutoff(days.value,asOf.value),through=cutoff(1,asOf.value)
  return samples.value.filter(r=>r.date>=from&&r.date<=through&&(!stock.value||r.stock===stock.value)
    &&(!version.value||r.version===version.value))
})
const summary=computed(()=>summarize(step.value?baseFiltered.value.filter(r=>r.step===step.value):baseFiltered.value))
const byStep=computed(()=>summarizeByStep(baseFiltered.value))
const incomplete=computed(()=>partial.value||failed.value>0)
function percent(n:number){return (100*n).toFixed(2)+'%'}
let generation=0
onBeforeUnmount(()=>{generation++})
function toggle(){
  open.value=!open.value
  if(open.value)void load()
  else {generation++;samples.value=[]}
}
async function load(){
  const id=++generation
  busy.value=true
  partial.value=false
  failed.value=scanned.value=0
  predictions.value=dates.value=pending.value=0
  samples.value=[]
  asOf.value=new Date()
  const records=new Map<string,PredictionRecord>()
  const data:Sample[]=[]
  try{
    for(let page=1;page<=200;page++){
      const list=await predictionHistory(page)
      if(id!==generation)return
      for(const row of list.items){
        if(!row.hidden)records.set(row.predictionId,row)
      }
      if(!list.items.length||list.page*list.size>=list.total)break
    }
  }catch{
    if(id!==generation)return
    partial.value=true
  }
  scanned.value=records.size
  predictions.value=records.size
  const queue=[...records.values()].filter(r=>r.horizon===5&&r.state==='SUCCEEDED')
  async function worker(){
    while(id===generation){
      const record=queue.shift()
      if(!record)return
      try{
        const check=await verificationHistory(record.predictionId)
        if(id!==generation)return
        if(check.predictionId!==record.predictionId||!record.snapshot){failed.value++;continue}
        if(check.current){
          data.push(...collect(record,check.current.result.points))
          pending.value+=check.current.result.points.filter(p=>p.state==='WAITING'||p.state==='PENDING').length
        }else pending.value+=(check.expectedPoints||[]).filter(p=>p.state==='WAITING'||p.state==='PENDING').length
      }catch{if(id===generation)failed.value++}
    }
  }
  await Promise.all([worker(),worker(),worker()])
  if(id!==generation)return
  samples.value=data
  dates.value=new Set(data.map(row=>row.date)).size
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
    <template v-else>
      <p v-if="incomplete" role="alert" data-test="scorecard-incomplete">{{partial?'历史列表分页读取失败，仅统计已成功读取的记录。':''}}{{failed?failed+' 条核验读取失败。':''}}统计不完整，结果可能偏少或偏差。 <button data-retry @click="load">重试</button></p>
      <p>已读取本人全部 {{scanned}} 条可见预测（不再截取最近 50 条）；有效点 {{summary.count}} 个、不同目标日期 {{dates}} 个、待核验点 {{pending}} 个。按目标交易日筛选，仅统计已有实际价格的五日预测；模型与价格不变基线只比较同一批同时具备两种误差的有效日期。</p>
      <div class="filters">
        <select v-model="days" aria-label="统计期间"><option v-for="d in [30,90,180]" :key="d" :value="d">近 {{d}} 天</option></select>
        <select v-model="stock" aria-label="股票"><option value="">全部股票</option><option v-for="s in stocks" :key="s" :value="s">{{names?.get(s) || s}}</option></select>
        <select v-model="version" aria-label="模型版本"><option value="">全部模型版本</option><option v-for="v in versions" :key="v" :value="v">{{v}}</option></select>
        <select v-model="step" aria-label="预测天数"><option :value="0">全部预测天数</option><option v-for="i in 5" :key="i" :value="i">T+{{i}}</option></select>
      </div>
      <template v-if="summary.model!==null&&summary.base!==null">
        <p><strong>{{summary.count}} 个有效样本 · 模型平均误差{{percent(summary.model)===percent(summary.base)?'与不变价接近（按显示精度）':summary.model<summary.base?'低于不变价':'高于不变价'}}</strong></p>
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
