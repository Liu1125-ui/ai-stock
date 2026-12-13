<script setup lang="ts">
import {ref} from 'vue'
import {daily} from '../../api/market'
import ComparisonChart from './ComparisonChart.vue'
import type {ChartPoint} from '../../api/comparisons'
const props=defineProps<{ids:string[];period:string;choices:{instrumentId:string;displayName:string}[]}>()
import {request} from '../../api/auth'
const emit=defineEmits<{saved:[ticket:string]}>()
const snapshot=ref<{ticket:string;period:string;days:string[];stocks:unknown[]}>()
const saving=ref(false),saved=ref(false)
async function save(){
 if(!snapshot.value||saving.value||saved.value)return
 saving.value=true
 error.value=''
 try{
  const ticket=await request<string>('/comparisons/quick','POST',snapshot.value)
  saved.value=true
  emit('saved',ticket)
 }catch{error.value='保存结果未确认，请刷新快速对比历史。可用原记录重试。'}
 finally{saving.value=false}
}
const loading=ref(false),error=ref('')
const rows=ref<{instrumentId:string;chart:ChartPoint[];change:string;source:string|null}[]>([])
function start(end:string){
 const d=new Date(end+'T00:00:00Z'),day=d.getUTCDate()
 d.setUTCDate(1)
 d.setUTCMonth(d.getUTCMonth()-({'3M':3,'6M':6}[props.period]??12))
 const last=new Date(Date.UTC(d.getUTCFullYear(),d.getUTCMonth()+1,0)).getUTCDate()
 d.setUTCDate(Math.min(day,last))
 return d.toISOString().slice(0,10)
}
async function run(){
 if(loading.value||saving.value)return
 saved.value=false
 snapshot.value=undefined
 loading.value=true
 error.value=''
 rows.value=[]
 try{
  const to=new Date(Date.now()+8*3600000).toISOString().slice(0,10)
  const from=start(to)
  const series=await Promise.all(props.ids.map(async id=>{
   const data=await daily(id,{from,to,basis:'RAW'})
   if(data.instrumentId!==id||data.priceBasis!=='RAW'||data.state!=='AVAILABLE')throw new Error()
   const prices=new Map(data.bars.filter(b=>b.tradeStatus===1&&b.date>=from&&b.date<=to&&Number.isFinite(+b.close)&&+b.close>0).map(b=>[b.date,+b.close]))
   return {id,prices,source:data.provider,version:data.versionId}
  }))
  const days=[...series[0].prices.keys()].filter(d=>series.every(s=>s.prices.has(d))).sort()
  if(days.length<2){error.value='共同交易日不足两天，请延长周期或更换股票。';return}
  snapshot.value={ticket:crypto.randomUUID(),period:props.period,days,stocks:series.map(s=>({
   id:s.id,provider:s.source,version:s.version,prices:days.map(d=>s.prices.get(d))
  }))}
  rows.value=series.map(({id,prices,source})=>{
   const base=prices.get(days[0])!
   const chart=days.map(date=>({date,normalizedClose:(100*prices.get(date)!/base).toFixed(4)}))
   return {instrumentId:id,chart,source,change:(Number(chart[chart.length-1].normalizedClose)-100).toFixed(2)+'%'}
  })
 }catch{error.value='部分股票的日线暂不可用，请在行情分析页检查数据后重试。'}
 finally{loading.value=false}
}
defineExpose({run,loading})
</script>
<template>
<p v-if="error" role="alert">{{error}}</p>
<section v-if="rows.length" aria-label="日线快速对比">
 <h3>日线快速对比 · {{rows[0].chart.length}} 个共同交易日</h3>
 <p>{{rows[0].chart[0].date}} 至 {{rows[0].chart.at(-1)?.date}}，仅比较共同交易日的未复权收盘价，起点为 100。未计入分红、拆股和汇率变化。保存后可在快速对比历史中生成 AI 解释。</p>
 <p v-for="r in rows" :key="r.instrumentId">{{choices.find(c=>c.instrumentId===r.instrumentId)?.displayName}} · {{r.instrumentId}}　区间涨跌幅 <strong>{{r.change}}</strong> · {{r.source}}</p>
 <ComparisonChart :stocks="rows"/>
 <el-button type="primary" :disabled="saving||saved" @click="save">{{saved?'已保存到快速对比历史':saving?'保存中…':'保存快速对比'}}</el-button>
</section>
</template>
