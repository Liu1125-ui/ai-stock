<script setup lang="ts">
import {computed} from 'vue'
import type {EquityPoint} from '../../api/backtest'
import {buildEquityChart} from './equityChart'

const props=defineProps<{points:EquityPoint[];label?:string}>()
const geometry=computed(()=>buildEquityChart(props.points))
const description=computed(()=>{
  if(!geometry.value.hasPoints)return '暂无净值曲线数据。'
  const first=props.points[0]!,last=props.points[props.points.length-1]!
  return `净值曲线，${props.points.length} 个交易日：${first.date} 净值 ${first.nav}，${last.date} 净值 ${last.nav}；最大回撤 ${geometry.value.maxDrawdownPercent}%。下方提供逐日数值表。`
})
</script>

<template>
  <figure class="equity-chart">
    <figcaption>{{label??'净值与回撤'}}</figcaption>
    <p v-if="!geometry.hasPoints" class="chart-empty">暂无净值曲线数据。</p>
    <svg v-else :viewBox="`0 0 ${geometry.width} ${geometry.height}`" role="img" :aria-label="description"
      preserveAspectRatio="none" class="chart-canvas">
      <path :d="geometry.navPath" class="nav-line" fill="none" />
      <path :d="geometry.drawdownPath" class="drawdown-line" fill="none" />
    </svg>
    <p v-if="geometry.hasPoints" class="chart-legend">
      <span class="legend-nav">实线：单位净值（最低 {{geometry.minNav}}，最高 {{geometry.maxNav}}）</span>
      <span class="legend-drawdown">虚线：回撤（最大 {{geometry.maxDrawdownPercent}}%）</span>
    </p>
  </figure>
</template>

<style scoped>
.equity-chart{margin:0 0 12px}
.chart-canvas{display:block;width:100%;height:200px;border:1px solid var(--border);border-radius:6px;background:light-dark(#fff,#16202e)}
.nav-line{stroke:var(--accent);stroke-width:2;vector-effect:non-scaling-stroke}
.drawdown-line{stroke:var(--muted);stroke-width:1.5;stroke-dasharray:4 4;vector-effect:non-scaling-stroke}
.chart-legend{display:flex;flex-wrap:wrap;gap:8px 16px;margin:8px 0 0;color:var(--muted);font-size:.9em}
.chart-empty{margin:0;color:var(--muted)}
</style>
