<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {listPortfolioAnalyses,type PortfolioAnalysisSummary} from '../api/portfolioAnalyses'
import {predictionHistory} from '../api/predictions'
import {verificationHistory} from '../api/verifications'
const saved=ref<PortfolioAnalysisSummary>(),status=ref('正在读取最近估值…'),visible=ref(false)
const rows=ref<{id:string;stock:string;date:string;count:number;model:string;mae:string;baseline:string}[]>([])
const note=ref(''),loading=ref(false)
onMounted(async()=>{
 try{saved.value=(await listPortfolioAnalyses()).items[0];status.value=saved.value?'':'暂无历史估值'}
 catch{status.value='估值暂时无法读取'}
})
async function review(){
 if(loading.value)return
 loading.value=true;rows.value=[];note.value='正在读取核验记录…'
 try{
 const items=(await predictionHistory()).items.filter(p=>p.state==='SUCCEEDED'&&p.snapshot&&!p.hidden).slice(0,5)
 const checks=await Promise.allSettled(items.map(p=>verificationHistory(p.predictionId)))
 let errors=0
 checks.forEach((entry,i)=>{
  if(entry.status==='rejected'){errors++;return}
  const r=entry.value.current?.result,p=items[i]!
  if(!r||!r.verifiedCount)return
  rows.value.push({id:p.predictionId,stock:p.instrumentId,date:p.snapshot!.input.originDate,count:r.verifiedCount,model:p.modelId,mae:r.metrics.ratioMae??'—',baseline:r.metrics.baselineRatioMae??'—'})
 })
 note.value='历史首页最近 '+items.length+' 条成功预测，仅列已核验记录。误差按各自已核验交易日计算，数值越小偏差越小。'+(errors?errors+' 条读取失败。':'')+(!rows.value.length?'暂无可展示结果。':'')
 }catch{note.value='读取失败，请稍后重试。'}finally{loading.value=false}
}
</script>
<template><section class="review">
<div><strong>最近保存的估值</strong> {{status}} <span v-if="saved">截至 {{saved.asOfDate}} · 已估 {{saved.valuedCount}}/{{saved.positionCount}} 只
<template v-if="saved.state==='COMPLETE'&&saved.totals"><button @click="visible=!visible">{{visible?'隐藏金额':'显示金额'}}</button>
<span v-if="visible"> 市值 {{saved.totals.marketValue??'—'}} 元 · 浮盈亏 {{saved.totals.floatingProfit??'—'}} 元</span></template>
<template v-else> · 报价不全或日期不一致，查看明细</template></span>
<router-link to="/portfolio">查看持仓</router-link> <button :disabled="loading" @click="review">复盘最近预测</button></div>
<p v-if="note" role="status">{{note}}</p>
<div v-for="r in rows" :key="r.id"><router-link :to="{path:'/predictions',query:{predictionId:r.id}}">{{r.stock}} · 原点 {{r.date}}</router-link> 已核验 {{r.count}}/5 · 比率平均绝对误差 {{r.mae}} · 基线 {{r.baseline}} <small>{{r.model}}</small></div>
</section></template>
<style scoped>.review{padding:14px 0;overflow-wrap:anywhere}.review div{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin:6px 0}button{background:transparent;color:var(--accent);border:1px solid currentColor;border-radius:6px;padding:7px;cursor:pointer}</style>
