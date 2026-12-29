<script setup lang="ts">
import {chartTheme,watchChartTheme} from "../../chartTheme"
import {onMounted,onUnmounted,ref,watch} from 'vue'
import * as echarts from 'echarts/core'
import {CandlestickChart,BarChart,LineChart} from 'echarts/charts'
import {GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkPointComponent} from 'echarts/components'
import {CanvasRenderer} from 'echarts/renderers'
import type {ECharts} from 'echarts/core'
import type {DailyResponse} from '../../api/market'
import {buildMarketChartOption,type MarketChartSettings} from './chartOptions'
echarts.use([CandlestickChart,BarChart,LineChart,GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkPointComponent,CanvasRenderer])
const props=withDefaults(defineProps<{response:DailyResponse;settings?:MarketChartSettings}>(),{settings:()=>({})})
const emit=defineEmits<{hover:[index:number|null]}>()
const root=ref<HTMLElement|null>(null)
let chart:ECharts|undefined,observer:ResizeObserver|undefined,resizeTimer:ReturnType<typeof setTimeout>|undefined
function build(){return buildMarketChartOption(props.response,props.settings)}
function optionForSettings(){return build()}
function bindChartEvents(instance:ECharts){
 instance.on('updateAxisPointer',(event:any)=>{
  const info=event?.axesInfo?.[0]
  if(!info){emit('hover',null);return}
  if(typeof info.value==='number'&&Number.isFinite(info.value)){
   const index=Math.round(info.value)
   if(index>=0&&index<props.response.bars.length)emit('hover',index)
   return
  }
  if(typeof info.value==='string'){
   const index=props.response.bars.findIndex(bar=>bar.date===info.value)
   if(index>=0)emit('hover',index)
  }
 })
 instance.getZr().on('globalout',()=>emit('hover',null))
}
function initChart(){
 if(!root.value)return
 chart?.dispose()
 chart=echarts.init(root.value,chartTheme())
 chart.setOption(build())
 bindChartEvents(chart)
}
function scheduleResize(){
 if(resizeTimer!==undefined)clearTimeout(resizeTimer)
 resizeTimer=setTimeout(()=>{resizeTimer=undefined;chart?.resize()},120)
}
onMounted(()=>{
 if(!root.value)return
 initChart()
 observer=new ResizeObserver(scheduleResize)
 observer.observe(root.value)
})
watch(()=>props.response,()=>{chart?.setOption(optionForSettings(),true);emit('hover',null)})
watch(()=>props.settings,()=>{chart?.setOption(optionForSettings(),true)},{deep:true})
watchChartTheme(()=>{
 if(!root.value)return
 const previous=chart
 chart=echarts.init(root.value,chartTheme())
 chart.setOption(build())
 bindChartEvents(chart)
 previous?.dispose()
})
onUnmounted(()=>{
 if(resizeTimer!==undefined)clearTimeout(resizeTimer)
 observer?.disconnect()
 chart?.dispose()
 chart=undefined
})
</script>
<template><div ref="root" class="market-chart" role="img" :aria-label="`${response.instrumentId} 历史K线、成交量、MACD和RSI图；明细可在下方查看`"/></template>
<style scoped>.market-chart{width:100%;height:650px;min-height:500px;overflow:hidden}@media(max-width:700px){.market-chart{height:540px}}</style>