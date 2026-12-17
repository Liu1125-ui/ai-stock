<script setup lang="ts">
import {computed} from 'vue'
import type {VerificationPoint} from '../../api/verifications'
const props=defineProps<{points:VerificationPoint[]}>()
const chart=computed(()=>{const rows=props.points;const actual=rows.map(p=>p.state==='VERIFIED'&&p.actualPrice!==null&&p.actualPrice!==undefined?Number(p.actualPrice):null);const vals=[...rows.map(p=>Number(p.referencePrice)),...actual.filter((x):x is number=>x!==null)];const low=Math.min(...vals),span=Math.max(...vals)-low||1;const xy=(v:number,i:number)=>({x:40+i*110,y:170-(v-low)/span*120});const dots=actual.flatMap((v,i)=>v===null?[]:[{...xy(v,i),step:i}]);const segments=actual.flatMap((v,i)=>i>0&&v!==null&&actual[i-1]!==null?[{a:xy(actual[i-1]!,i-1),b:xy(v,i),step:i}]:[]);return {forecast:rows.map((p,i)=>{const t=xy(Number(p.referencePrice),i);return `${t.x},${t.y}`}).join(' '),dots,segments}})
</script>
<template><p class="legend">虚线：预测参考价格；圆点与实线：已核验实际价格。缺失点不连线。</p><svg viewBox="0 0 540 210" role="img" aria-label="预测与真实价格对照；准确数值和状态见下方表格"><path d="M40 20 V180 H500" fill="none" stroke="var(--border)"/><polyline :points="chart.forecast" fill="none" stroke="var(--accent)" stroke-width="2" stroke-dasharray="6 4"/><line v-for="s in chart.segments" :key="s.step" data-actual-segment :x1="s.a.x" :y1="s.a.y" :x2="s.b.x" :y2="s.b.y" stroke="var(--ink)" stroke-width="2"/><circle v-for="p in chart.dots" :key="p.step" data-actual-point :cx="p.x" :cy="p.y" r="4" fill="var(--ink)"/><text v-for="(p,i) in points" :key="p.step" :x="40+i*110" y="204" text-anchor="middle" fill="var(--muted)" font-size="12">{{p.targetDate.slice(5)}}</text></svg></template>
<style scoped>
svg{display:block;width:100%;max-width:700px;height:auto}
.legend{font-size:14px;color:var(--muted)}
</style>
