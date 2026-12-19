<script setup lang="ts">
import {computed,ref,watch,onBeforeUnmount} from 'vue'
import {daily,type Instrument,type DailyPoint} from '../../api/market'
import {match,rules,type Rule} from './screen'

const props=defineProps<{items:Instrument[]}>()
const emit=defineEmits<{filter:[ids:string[]|null]}>()
const rule=ref<Rule>('ma'),busy=ref(false),message=ref(''),detail=ref(''),hasFailure=ref(false)
const stocks=computed(()=>props.items.filter(s=>s.category==='STOCK'&&/^(SH|SZ)\d{6}$/.test(s.instrumentId)))
let revision=0
function reset(){
 revision++
 busy.value=false
 message.value=''
 detail.value=''
 hasFailure.value=false
 emit('filter',null)
}
watch([()=>props.items,rule],reset)
onBeforeUnmount(()=>{revision++})

interface Checked{id:string;bars?:readonly DailyPoint[];date?:string;state:'ok'|'noData'|'suspended'|'invalid'|'failed'}

async function run(){
 reset()
 const id=revision
 busy.value=true
 const queue=stocks.value.slice(0,20)
 const checked:Checked[]=[]
 async function worker(){
  while(id===revision){
   const item=queue.shift()
   if(!item)return
   const versionId=item.summary.versionId
   if(!versionId||item.summary.state!=='AVAILABLE'){checked.push({id:item.instrumentId,state:'noData'});continue}
   try{
    const response=await daily(item.instrumentId,{versionId,basis:'RAW'})
    if(id!==revision)return
    if(response.instrumentId!==item.instrumentId||response.versionId!==versionId||
       response.state!=='AVAILABLE'||response.missingTradingDates?.length||response.priceBasis!=='RAW'){
     checked.push({id:item.instrumentId,state:'invalid'});continue
    }
    const bars=response.bars
    const last=bars.at(-1)
    if(!last){checked.push({id:item.instrumentId,state:'noData'});continue}
    if(last.tradeStatus!==1){checked.push({id:item.instrumentId,state:'suspended'});continue}
    checked.push({id:item.instrumentId,bars,date:last.date,state:'ok'})
   }catch{checked.push({id:item.instrumentId,state:'failed'})}
  }
 }
 await Promise.all([worker(),worker(),worker()])
 if(id!==revision)return
 busy.value=false
 const tradeDate=checked.filter(row=>row.state==='ok'&&row.date).map(row=>row.date!).sort().at(-1)||null
 const hits:string[]=[]
 let participated=0,stale=0,suspended=0,noData=0,invalid=0,failed=0,insufficient=0
 for(const row of checked){
  if(row.state==='failed'){failed++;continue}
  if(row.state==='noData'){noData++;continue}
  if(row.state==='suspended'){suspended++;continue}
  if(row.state==='invalid'||!row.date||!tradeDate){invalid++;continue}
  if(row.date!==tradeDate){stale++;continue}
  participated++
  const result=match(row.bars!,rule.value)
  if(result===null){insufficient++;participated--}
  else if(result)hits.push(row.id)
 }
 const missing=noData+suspended+stale+invalid+insufficient
 if(failed>0&&participated===0){
  hasFailure.value=true
  message.value='筛选未完成：'+failed+' 只股票行情读取失败，已保留原列表，请重试。'
  detail.value=''
  emit('filter',null)
  return
 }
 hasFailure.value=failed>0
 message.value=(tradeDate?'参考交易日 '+tradeDate+' · ':'')+(failed>0?'筛选未完成 · ':'')+'共 '+checked.length+' 只，匹配 '+hits.length+' 只，参与 '+participated+' 只，缺失 '+missing+' 只，读取失败 '+failed+' 只。'
 const parts=[noData?'无行情 '+noData:'',suspended?'停牌 '+suspended:'',stale?'日期落后 '+stale:'',invalid?'异常 '+invalid:'',insufficient?'数据不足 '+insufficient:''].filter(Boolean)
 detail.value=parts.length?'缺失原因：'+parts.join('，')+'。缺失股票不参与命中判断。':''
 emit('filter',failed>0&&hits.length===0?null:hits)
}
</script>
<template>
  <section v-if="stocks.length" class="screen">
    <details @toggle="!($event.target as HTMLDetailsElement).open && reset()">
      <summary>条件选股 · 本页沪深股票</summary>
      <p>最多检查本页前 20 只沪深股票。按本页最新交易日统一口径筛选，历史窗口不含当日；日期落后、停牌或数据不足计入缺失，不伪造命中。</p>
      <div>
        <select v-model="rule" aria-label="选股条件"><option v-for="(name,key) in rules" :key="key" :value="key">{{name}}</option></select>
        <button type="button" :disabled="busy" @click="run">{{busy?'筛选中…':'开始筛选'}}</button>
        <button v-if="busy||message" type="button" @click="reset">恢复全部</button>
      </div>
      <p role="status">{{message}}<button v-if="hasFailure&&!busy" type="button" data-test="stock-screen-retry" class="inline-retry" @click="run">重试</button></p>
      <p v-if="detail" class="notice">{{detail}}</p>
    </details>
  </section>
</template>
<style scoped>
.screen{margin:12px 0;font-size:.95rem;line-height:1.6}
summary{font-weight:600;cursor:pointer}
p{color:var(--muted)}
.notice{font-size:.88rem}
div{display:flex;flex-wrap:wrap;gap:8px}
select,button{min-height:42px;max-width:100%;padding:6px 10px;color:inherit;background:var(--surface);border-radius:8px;border:1px solid var(--border);cursor:pointer}
button:disabled{opacity:.6;cursor:not-allowed}
.inline-retry{margin-left:8px;min-height:32px;padding:2px 10px;color:var(--accent)}
</style>
