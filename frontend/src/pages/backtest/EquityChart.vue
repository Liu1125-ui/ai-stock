<script setup lang="ts">
import {computed} from 'vue'
import type {BenchmarkPoint,BacktestTrade,EquityPoint} from '../../api/backtest'
import {buildEquityChart} from './equityChart'

const props=defineProps<{points:EquityPoint[];benchmark?:BenchmarkPoint[]|null;trades?:BacktestTrade[];label?:string}>()
const benchValues=computed(()=>{
  if(!props.benchmark?.length||!props.points.length)return null
  const byDate=new Map(props.benchmark.map(b=>[b.date,Number(b.nav)]))
  const vals=props.points.map(p=>byDate.get(p.date)??null)
  const valid=vals.filter((v):v is number=>v!==null&&Number.isFinite(v))
  return valid.length>=2?{vals,valid}:null
})
const geometry=computed(()=>buildEquityChart(props.points,benchValues.value?.valid))
const benchmarkPath=computed(()=>{
  const bench=benchValues.value
  if(!bench||!props.points.length)return ''
  const min=Math.min(...props.points.map(p=>Number(p.nav)),...bench.valid)
  const max=Math.max(...props.points.map(p=>Number(p.nav)),...bench.valid)
  const span=max-min||1
  const pad=12,innerW=geometry.value.width-pad*2,innerH=geometry.value.height-pad*2
  let d=''
  bench.vals.forEach((v,i)=>{
    if(v===null)return
    const x=props.points.length===1?geometry.value.width/2:pad+(i/(props.points.length-1))*innerW
    const y=pad+innerH-((v-min)/span)*innerH
    d+=(d?' L':'M')+x.toFixed(2)+' '+y.toFixed(2)
  })
  return d
})
const markers=computed(()=>{
  if(!props.trades?.length||!geometry.value.points.length)return []
  const byDate=new Map(geometry.value.points.map(p=>[p.date,p]))
  return props.trades.map(t=>{
    const pt=byDate.get(t.executedDate)
    if(!pt)return null
    return {x:pt.x,y:pt.y,side:t.side,date:t.executedDate}
  }).filter((m):m is {x:number;y:number;side:'BUY'|'SELL';date:string}=>m!==null)
})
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
      <path v-if="benchmarkPath" :d="benchmarkPath" class="bench-line" fill="none" />
      <path :d="geometry.drawdownPath" class="drawdown-line" fill="none" />
      <g v-for="(m,idx) in markers" :key="idx">
        <circle :cx="m.x" :cy="m.y" r="4" :class="m.side==='BUY'?'mark-buy':'mark-sell'"/>
      </g>
    </svg>
    <p v-if="geometry.hasPoints" class="chart-legend">
      <span class="legend-nav">实线：单位净值（最低 {{geometry.minNav}}，最高 {{geometry.maxNav}}）</span>
      <span v-if="benchmarkPath" class="legend-bench">点划线：沪深300 基准</span>
      <span v-if="markers.length" class="legend-mark">圆点：买（红）/ 卖（绿）</span>
      <span class="legend-drawdown">虚线：回撤（最大 {{geometry.maxDrawdownPercent}}%）</span>
    </p>
  </figure>
</template>

<style scoped>
.equity-chart{margin:0 0 12px}
.chart-canvas{display:block;width:100%;height:200px;border:1px solid var(--border);border-radius:6px;background:light-dark(#fff,#16202e)}
.nav-line{stroke:var(--accent);stroke-width:2;vector-effect:non-scaling-stroke}
.bench-line{stroke:var(--flat-color,#64748b);stroke-width:1.5;stroke-dasharray:6 3;vector-effect:non-scaling-stroke}
.mark-buy{fill:var(--rise-color,#d92d20)}
.mark-sell{fill:var(--fall-color,#039855)}
.drawdown-line{stroke:var(--muted);stroke-width:1.5;stroke-dasharray:4 4;vector-effect:non-scaling-stroke}
.chart-legend{display:flex;flex-wrap:wrap;gap:8px 16px;margin:8px 0 0;color:var(--muted);font-size:.9em}
.chart-empty{margin:0;color:var(--muted)}
</style>
