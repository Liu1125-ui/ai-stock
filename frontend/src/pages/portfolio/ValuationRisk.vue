<script setup lang="ts">
import {onBeforeUnmount,ref} from 'vue'
import {daily,type DailyResponse} from '../../api/market'
import type {PortfolioAnalysis} from '../../api/portfolioAnalyses'
import {evaluateRisk,type EvaluatedRisk} from './valuationRisk'
const props=defineProps<{snapshot:PortfolioAnalysis}>()
const busy=ref(false),message=ref(''),result=ref<EvaluatedRisk|null>(null)
let active=true
onBeforeUnmount(()=>{active=false})
async function calculate(){
 if(busy.value)return
 busy.value=true;message.value='';result.value=null
 const lines=props.snapshot.lines
 const data:DailyResponse[]=[]
 try{
   for(let i=0;i<lines.length&&active;i+=3){
     const batch=await Promise.all(lines.slice(i,i+3).map(line=>{
       const {versionId,priceDate}=line.quote
       if(!versionId||!priceDate)throw new Error()
       return daily(line.instrumentId,{basis:'RAW',versionId,to:priceDate})
     }))
     data.push(...batch)
   }
   if(!active)return
   result.value=evaluateRisk(lines,data)
 }catch{message.value='未能读取原版日线，可稍后重试。'}
 finally{busy.value=false}
}
</script>
<template>
 <div class="valuation-risk">
  <button type="button" :disabled="busy" @click="calculate">{{busy?'正在核对日线…':'查看组合波动、回撤与相关性'}}</button>
  <div v-if="result" class="risk-result">
   <template v-if="result.state==='AVAILABLE'">
    <p data-test="risk-result">截至 {{props.snapshot.lines[0]?.quote.priceDate}}（21 日固定数量口径）：近 20 日模拟日收益率总体标准差（波动）为 {{result.volatilityPercent!.toFixed(2)}}%；区间最大回撤为 {{result.maxDrawdownPercent!.toFixed(2)}}%。<template v-if="result.correlationState==='AVAILABLE'">平均相关系数（{{result.pairs.length}} 对）为 {{result.averageCorrelation!.toFixed(4)}}。</template><template v-else>{{result.correlationReason}}。</template></p>
    <ul v-if="result.pairs.length" class="plain-list small">
     <li v-for="pair in result.pairs" :key="pair.a+pair.b">{{pair.a}} / {{pair.b}}：{{pair.value===null?'无法计算（零方差，未计入均值）':pair.value.toFixed(4)}}</li>
    </ul>
   </template>
   <div v-else data-test="risk-insufficient">
    <p>数据不足，未输出波动、回撤或相关性数字：</p>
    <ul><li v-for="reason in result.reasons" :key="reason">{{reason}}</li></ul>
   </div>
   <p class="hint" data-test="industry-risk-unavailable">行业风险暂不可用：{{result.industryRisk.reason}}</p>
   <ul class="plain-list small"><li v-for="note in result.notes" :key="note">{{note}}</li></ul>
  </div>
  <p v-else-if="message" role="status">{{message}}</p>
  <p class="hint">假设本次持仓数量在过去 21 个交易日保持不变，按各股原版本未复权收盘价计算 20 个日收益率的总体标准差、固定数量组合市值峰谷最大回撤与日收益率相关性；样本较短仅作参考，不构成确定结论，除权除息可能影响模拟结果，实际交易未计入。</p>
 </div>
</template>
