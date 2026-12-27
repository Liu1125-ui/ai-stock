<script setup lang="ts">
import {computed} from 'vue'
import type {PortfolioAnalysis} from '../../api/portfolioAnalyses'
const props=defineProps<{snapshot:PortfolioAnalysis;names?:ReadonlyMap<string,string>}>()
const colors=['#356be2','#0d9488','#d68919','#9862cf','#ca5273','#8895aa']
const weights=computed(()=>{
 if(props.snapshot.state!=='COMPLETE'||!props.snapshot.totals||Number(props.snapshot.totals.marketValue)<=0)return []
 const list=props.snapshot.lines.map(l=>({name:props.names?.get(l.instrumentId)||l.instrumentId,value:Number(l.marketValue)})).sort((a,b)=>b.value-a.value)
 if(list.length>6)list.push({name:'其他',value:list.splice(5).reduce((s,x)=>s+x.value,0)})
 const total=list.reduce((s,l)=>s+l.value,0)
 let end=0
 return list.map((l,i)=>{const start=end,share=100*l.value/total;end+=share;return {...l,share,color:colors[i],stop:colors[i]+' '+start+'% '+end+'%'}})
})
const ranking=computed(()=>props.snapshot.lines.filter(l=>l.floatingProfit!=null).sort((a,b)=>Number(b.floatingProfit)-Number(a.floatingProfit)))
const max=computed(()=>Math.max(1,...ranking.value.map(l=>Math.abs(Number(l.floatingProfit)))))
</script>
<template>
<div class="visuals">
<section><h3>持仓市值分布</h3>
<template v-if="weights.length">
<div class="ring" aria-hidden="true" :style="{background:'conic-gradient('+weights.map(w=>w.stop).join(',')+')'}"><strong>{{snapshot.positionCount}} 只</strong></div>
<div v-for="w in weights" :key="w.name" class="legend"><i :style="{background:w.color}"></i>{{w.name}}<b>{{w.share.toFixed(2)}}%</b></div>
</template><p v-else>需全部持仓在同日有报价，且总市值大于零。</p></section>
<section><h3>浮动盈亏贡献（元）</h3><p v-if="!ranking.length">暂无可计算的盈亏</p>
<div class="rank" v-for="l in ranking" :key="l.instrumentId"><div class="legend">{{names?.get(l.instrumentId)||l.instrumentId}}<b>{{Number(l.floatingProfit)>0?'+':''}}{{l.floatingProfit}}</b></div>
<div class="track"><div :class="{negative:Number(l.floatingProfit)<0}" :style="{width:Math.abs(Number(l.floatingProfit))*50/max+'%'}"></div></div></div>
<p class="hint small">按浮动盈亏从高到低排列，左侧为亏损，右侧为盈利。缺价持仓不参与排名。</p></section></div>
</template>
<style scoped>
.visuals{display:grid;grid-template-columns:1fr 1.25fr;gap:16px;margin:20px 0}.visuals section{padding:18px;border:1px solid var(--border);border-radius:14px;max-height:440px;overflow:auto;min-width:0}h3{margin:0 0 15px}.ring,.ring strong{display:grid;place-items:center;border-radius:50%;margin:auto}.ring{width:132px;height:132px;margin-bottom:16px}.ring strong{width:96px;height:96px;background:light-dark(white,#172231)}.legend{display:flex;align-items:center;gap:8px;margin:7px 0;font-size:14px}.legend i{width:10px;height:10px;border-radius:50%}b{margin-left:auto;font-variant-numeric:tabular-nums}.track{background:light-dark(#eaf0f7,#314054);height:9px;border-radius:6px;position:relative;margin-bottom:16px}.track div{position:absolute;left:50%;height:100%;background:#db505a;border-radius:4px}.track .negative{left:auto;right:50%;background:#0c9873}@media(max-width:680px){.visuals{grid-template-columns:minmax(0,1fr)}}
</style>
