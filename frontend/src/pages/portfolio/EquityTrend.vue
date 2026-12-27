<script setup lang="ts">
import { computed } from 'vue'
import {formatFen} from './portfolioLedgerView'
const props=defineProps<{points:{date:string;equityFen:number;twrIndex:number}[]}>()
const path=computed(()=>{
 const v=props.points.map(x=>x.equityFen),lo=Math.min(...v),hi=Math.max(...v)
 return v.map((y,i)=>(6+588*i/Math.max(v.length-1,1))+','+(hi===lo?70:130-120*(y-lo)/(hi-lo))).join(' ')
})
const recent=computed(()=>props.points.slice(-6))
</script>
<template>
<figure v-if="points.length>1"><figcaption>账户净资产（元） · 含现金和资金进出</figcaption>
<svg viewBox="0 0 600 140" role="img" aria-label="各估值日账户净资产，明细见下表">
<path d="M6 10H594M6 70H594M6 130H594" stroke="currentColor" opacity=".15"/>
<polyline :points="path" stroke="#4b86ed" stroke-width="3" fill="none" stroke-linejoin="round"/>
</svg>
<div><span>{{points[0].date}} · {{formatFen(points[0].equityFen)}}</span><span>{{points[points.length-1].date}} · {{formatFen(points[points.length-1].equityFen)}}</span></div>
<p v-if="recent.length===6&&recent[0].twrIndex>0">最近 5 个有效估值区间的资金调整后收益率 {{((recent[5].twrIndex/recent[0].twrIndex-1)*100).toFixed(2)}}%（{{recent[0].date}} 至 {{recent[5].date}}，估值日可能不连续）</p>
<p v-else>需至少 6 个有效估值日才能计算最近 5 个区间的收益。</p>
</figure>
</template>
<style scoped>figure{margin:18px 0;padding:16px;border:1px solid var(--border);border-radius:12px;font-size:14px}svg{display:block;width:100%;max-height:210px}div{display:flex;justify-content:space-between;flex-wrap:wrap;gap:8px}</style>
