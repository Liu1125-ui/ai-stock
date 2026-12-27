<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref} from 'vue'
import {request} from '../../api/auth'
import ComparisonChart from './ComparisonChart.vue'
import {fetchStockNames,formatStockName} from '../../components/stockNames'
import {savedTime} from '../../components/savedTime'
type RecordItem={
 created:string;state:string;model:string;answer?:{kind:string;text:string}[]
 snapshot:{ticket:string;period:string;days:string[];stocks:{id:string;provider:string;version:string;prices:number[]}[]}
}
const list=ref<RecordItem[]>([]),id=ref(''),enabled=ref(false),busy=ref(false),error=ref('')
const stockNames=ref(new Map<string,string>())
const panel=ref<HTMLElement>()
let alive=true,nameSeq=0
async function hydrateNames(items:RecordItem[]){
 const ids=[...new Set(items.flatMap(r=>r.snapshot.stocks.map(s=>s.id)))].filter(code=>!stockNames.value.has(code))
 if(!ids.length)return
 const turn=++nameSeq
 const loaded=await fetchStockNames(ids)
 if(!alive||turn!==nameSeq||!loaded.size)return
 const next=new Map(stockNames.value)
 for(const [code,name] of loaded)next.set(code,name)
 stockNames.value=next
}
const item=computed(()=>list.value.find(x=>x.snapshot.ticket===id.value))
const stocks=computed(()=>item.value?.snapshot.stocks.map(s=>({
 instrumentId:s.id,change:((s.prices[s.prices.length-1]/s.prices[0]-1)*100).toFixed(2),
 chart:item.value!.snapshot.days.map((date,i)=>({date,normalizedClose:(100*s.prices[i]/s.prices[0]).toFixed(4)}))
}))??[])
let seq=0
async function load(ticket?:string){
 const current=++seq
 error.value=''
 try{
  const result=await request<{items:RecordItem[];enabled:boolean}>('/comparisons/quick')
  if(current!==seq)return
  list.value=result.items
  enabled.value=result.enabled
  void hydrateNames(result.items)
  if(ticket){
   id.value=ticket
   await nextTick()
   panel.value?.focus()
  }
 }catch{if(current===seq)error.value='快速对比历史暂不可用，请刷新记录。'}
}
async function explain(){
 if(!item.value||busy.value||!enabled.value)return
 const ticket=id.value
 busy.value=true
 try{
  await request('/comparison-explanations/quick','POST',{ticket})
  await load()
 }catch{
  await load()
  if(item.value?.state!=='DONE')error.value='解释未确认完成，已保存的对比仍在。请先刷新记录。'
 }finally{busy.value=false}
}
onMounted(()=>void load())
onUnmounted(()=>{alive=false;nameSeq++})
defineExpose({load})
</script>
<template>
<section class="quick-history" tabindex="-1" ref="panel">
 <h2>快速对比历史</h2>
 <p>最近 30 份未复权快照 · 按保存时间排序</p>
 <el-button @click="load()" :disabled="busy">刷新记录</el-button>
 <p role="alert" v-if="error">{{error}}</p>
 <p v-else-if="!list.length">暂无已保存的快速对比。</p>
 <div class="records">
  <button v-for="r in list" :key="r.snapshot.ticket" :aria-pressed="id===r.snapshot.ticket" :disabled="busy" @click="id=r.snapshot.ticket">
   {{r.snapshot.stocks.map(s=>formatStockName(s.id,stockNames)).join(' / ')}} · {{savedTime(r.created)}} {{r.answer?'· 已有解释':''}}
  </button>
 </div>
 <article v-if="item">
  <h3>{{item.snapshot.days[0]}} 至 {{item.snapshot.days.at(-1)}} · {{item.snapshot.days.length}} 个共同交易日</h3>
  <p>历史快照 · 本币未复权收盘价，不调整分红、拆股及汇率。记录编号 {{id}}</p>
  <p v-for="(s,i) in stocks" :key="s.instrumentId">{{formatStockName(s.instrumentId,stockNames)}} · {{item.snapshot.stocks[i].provider}} · 区间涨跌幅 {{s.change}}%</p>
  <ComparisonChart :stocks="stocks"/>
  <h3>AI 解释</h3>
  <template v-if="item.answer">
   <p v-for="part in item.answer" :key="part.kind">{{part.text}}</p>
   <small>{{item.model}}</small>
  </template>
  <p v-else-if="busy||item.state==='RUNNING'" role="status">正在生成，稍后可刷新记录。</p>
  <p v-else-if="item.state==='UNKNOWN'">原请求结果未知，请刷新记录，不会自动重复调用。</p>
  <p v-else-if="!enabled">AI 解释服务未开启。</p>
  <template v-else>
   <p>仅解释这份快照。点击后向模型发送股票代码、区间和统计结果，可能产生费用。</p>
   <el-button type="primary" @click="explain">{{item.state==='FAILED'?'重新生成 AI 解释':'生成 AI 解释'}}</el-button>
  </template>
 </article>
</section>
</template>
<style scoped>
.quick-history{margin:20px 0;padding:20px;border:1px solid var(--border);border-radius:14px;background:var(--surface);overflow-wrap:anywhere}
.records{display:grid;max-height:220px;overflow:auto;margin-top:10px}
.records button{background:transparent;text-align:left;color:var(--ink);padding:12px;border:0;border-bottom:1px solid var(--border);cursor:pointer}
.records button[aria-pressed=true]{color:var(--accent);background:var(--canvas)}
</style>
