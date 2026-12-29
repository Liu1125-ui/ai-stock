<script setup lang="ts">
import {computed} from 'vue'
import type {DailyPoint} from '../../api/market'
import {chartPriceDigits,chartBarStats,formatVolumeLots,type MarketChartSettings} from './chartOptions'
import {formatChangePercent,formatCompactAmount,formatDecimal} from './format'

export type ChartPeriod='1m'|'3m'|'6m'|'1y'|'all'
type DisplaySettings=Required<Pick<MarketChartSettings,'showMa'|'showVolume'|'showMacd'|'showRsi'|'showMarkPoint'>>&Pick<MarketChartSettings,'showMa60'|'showMaExt'|'showBoll'|'showKdj'>
const props=defineProps<{instrumentId?:string;period:ChartPeriod;settings:DisplaySettings;bars:readonly DailyPoint[];activeIndex:number|null;lastTradeDate?:string|null;actualRange?:{from:string;to:string}|null;intradayNote?:string}>()
const cutoffLabel=computed(()=>{
 const date=props.lastTradeDate||props.actualRange?.to||props.bars.at(-1)?.date
 if(!date)return ''
 const m=/^\d{4}-(\d{2})-(\d{2})$/.exec(date)
 const shortDate=m?`${Number(m[1])} 月 ${Number(m[2])} 日`:date
 return `日线截至 ${shortDate} · 非实时`
})
const rangeLabel=computed(()=>props.actualRange?`覆盖 ${props.actualRange.from} 至 ${props.actualRange.to}`:'')
const digits=computed(()=>chartPriceDigits(props.instrumentId))
const emit=defineEmits<{ 'update:period':[value:ChartPeriod];'update:settings':[value:DisplaySettings] }>()
const periods:{value:ChartPeriod;label:string}[]=[
 {value:'1m',label:'近1月'},{value:'3m',label:'近3月'},{value:'6m',label:'近6月'},{value:'1y',label:'近1年'},{value:'all',label:'全部'},
]
const toggles:{key:keyof DisplaySettings;label:string}[]=[
 {key:'showMa',label:'MA'},{key:'showVolume',label:'成交量'},{key:'showMacd',label:'MACD'},{key:'showRsi',label:'RSI'},{key:'showMarkPoint',label:'窗口高低点'},
 {key:'showMa60',label:'MA60'},{key:'showMaExt',label:'MA30/120/250'},{key:'showBoll',label:'BOLL'},{key:'showKdj',label:'KDJ'},
]
function toggle(key:keyof DisplaySettings){
 emit('update:settings',{...props.settings,[key]:!props.settings[key]})
}
const effectiveIndex=computed(()=>{
 if(!props.bars.length)return -1
 if(props.activeIndex!==null&&props.activeIndex>=0&&props.activeIndex<props.bars.length)return props.activeIndex
 return props.bars.length-1
})
const stats=computed(()=>effectiveIndex.value>=0?chartBarStats(props.bars,effectiveIndex.value):null)
const isLatest=computed(()=>props.activeIndex===null||props.activeIndex===undefined)
const display=(raw:string|null|undefined,places=2,suspended=false,fail='样本不足')=>{
 if(suspended)return '停牌'
 return raw===null||raw===undefined?fail:formatDecimal(raw,places)
}
function direction(raw:string|null|undefined){
 const value=raw===null||raw===undefined?null:Number(raw)
 const prev=stats.value?.prev
 if(value===null||!Number.isFinite(value)||prev===null||prev===undefined)return 'flat'
 return value>prev?'up':value<prev?'down':'flat'
}
const changeClass=computed(()=>{
 const s=stats.value
 if(!s||s.changeAmount===null)return 'flat'
 return s.changeAmount>0?'up':s.changeAmount<0?'down':'flat'
})
const changeText=computed(()=>{
 const s=stats.value
 if(!s)return '—'
 if(s.suspended)return '停牌'
 if(s.prevClose===null)return '前收缺失'
 if(s.changeAmount===null)return '—'
 const absText=formatDecimal(Math.abs(s.changeAmount).toFixed(6),digits.value)
 const amount=Number(absText)===0?absText:(s.changeAmount>0?'+':'-')+absText
 const pct=s.changePercent===null?'—':formatChangePercent(s.changePercent.toFixed(6))
 return `${amount}（${pct}）`
})
const amplitudeText=computed(()=>{
 const s=stats.value
 if(!s)return '—'
 if(s.suspended)return '停牌'
 if(s.prevClose===null)return '前收缺失'
 if(s.amplitude===null)return '样本不足'
 return formatDecimal(s.amplitude.toFixed(6),2)+'%'
})
const maText=(field:'ma5'|'ma10'|'ma20')=>{
 const s=stats.value
 if(!s)return '—'
 return display(s.bar[field],digits.value,s.suspended)
}
</script>
<template>
 <div class="chart-toolbar" data-test="chart-toolbar">
  <div class="toolbar-row">
   <div class="period-meta">
    <div class="period-switch" role="group" aria-label="行情周期">
     <button v-for="item in periods" :key="item.value" type="button" :aria-pressed="period===item.value" @click="emit('update:period',item.value)">{{item.label}}</button>
    </div>
    <p v-if="cutoffLabel||intradayNote" class="cutoff-meta" data-test="chart-cutoff">
     <span v-if="cutoffLabel">{{cutoffLabel}}</span>
     <span v-if="rangeLabel" class="range-text">{{rangeLabel}}</span>
     <span v-if="intradayNote" class="intraday-sep">{{intradayNote}}</span>
    </p>
   </div>
   <div class="indicator-toggles" role="group" aria-label="图表叠加与副图">
    <label v-for="item in toggles" :key="item.key" :title="item.key==='showMarkPoint'?'仅基于已加载窗口计算':'显示或隐藏该图表层'">
     <input type="checkbox" :checked="settings[item.key]" @change="toggle(item.key)"/> {{item.label}}
    </label>
   </div>
  </div>
  <p v-if="period==='all'" class="window-note" role="note">日线接口单次最多返回近 12 个月（系统配置上限），已加载全部可查询窗口；更早历史请缩小区间或查看原始数据版本。</p>
  <div class="crosshair-readout" data-test="chart-readout" aria-live="off">
   <template v-if="stats">
    <div class="readout-head">
     <strong>{{ isLatest?'最新 K 线':'十字线' }} · {{ stats.bar.date }}</strong>
     <span v-if="stats.suspended" class="halt-badge">停牌</span>
     <span class="quote-change" :class="changeClass" :data-direction="changeClass==='up'?'up':changeClass==='down'?'down':'flat'">{{changeText}}</span>
    </div>
    <div class="readout-grid">
     <span>开 <b :class="direction(stats.bar.open)">{{display(stats.bar.open,digits,stats.suspended)}}</b></span>
     <span>高 <b :class="direction(stats.bar.high)">{{display(stats.bar.high,digits,stats.suspended)}}</b></span>
     <span>低 <b :class="direction(stats.bar.low)">{{display(stats.bar.low,digits,stats.suspended)}}</b></span>
     <span>收 <b :class="direction(stats.bar.close)">{{display(stats.bar.close,digits,stats.suspended)}}</b></span>
     <span>振幅 <b>{{amplitudeText}}</b></span>
     <span>量 <b>{{stats.suspended?'停牌':formatVolumeLots(stats.bar.volumeShares)}}</b></span>
     <span>额 <b>{{stats.suspended?'停牌':formatCompactAmount(stats.bar.amountYuan)}}</b></span>
     <span>MA5 <b>{{maText('ma5')}}</b></span>
     <span>MA10 <b>{{maText('ma10')}}</b></span>
     <span>MA20 <b>{{maText('ma20')}}</b></span>
     <span v-if="stats.bar.ma60!==undefined">MA60 <b>{{display(stats.bar.ma60,digits,stats.suspended)}}</b></span>
     <span v-if="stats.bar.bollUpper!==undefined">BOLL <b>{{display(stats.bar.bollUpper,digits,stats.suspended)}}/{{display(stats.bar.bollLower,digits,stats.suspended)}}</b></span>
     <span>MACD <b>{{display(stats.bar.macd,4,stats.suspended)}}</b></span>
     <span>RSI14 <b>{{display(stats.bar.rsi14,2,stats.suspended)}}</b></span>
     <span v-if="stats.bar.kdjK!==undefined">KDJ <b>{{display(stats.bar.kdjK,1,stats.suspended)}}/{{display(stats.bar.kdjD,1,stats.suspended)}}/{{display(stats.bar.kdjJ,1,stats.suspended)}}</b></span>
    </div>
   </template>
   <p v-else class="empty-readout">暂无可展示的 K 线读数</p>
  </div>
 </div>
</template>
<style scoped>
.chart-toolbar{display:grid;gap:6px;margin:0 0 8px;font-size:13px;color:var(--muted)}
.toolbar-row{display:flex;align-items:center;justify-content:space-between;gap:8px 14px;flex-wrap:wrap}
.period-meta{display:flex;align-items:center;flex-wrap:wrap;gap:6px 10px;min-width:0}
.cutoff-meta{margin:0;display:flex;flex-wrap:wrap;gap:2px 8px;font-size:12px;color:var(--muted)}
.cutoff-meta .range-text{color:var(--ink)}
.cutoff-meta .intraday-sep::before{content:"｜";margin-right:4px;color:var(--border)}
.period-switch{display:inline-flex;flex-wrap:wrap;border:1px solid var(--border);border-radius:8px;overflow:hidden}
.period-switch button{min-height:38px;padding:4px 10px;border:0;border-right:1px solid var(--border);background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.period-switch button:last-child{border-right:0}
.period-switch button[aria-pressed="true"]{background:color-mix(in srgb,var(--accent) 14%,var(--surface));color:var(--accent);font-weight:700}
.period-switch button:focus-visible,.indicator-toggles input:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.indicator-toggles{display:flex;flex-wrap:wrap;gap:0 10px}
.indicator-toggles label{display:inline-flex;align-items:center;gap:4px;min-height:38px;cursor:pointer;white-space:nowrap}
.window-note{margin:0;padding:5px 8px;border-radius:6px;background:color-mix(in srgb,var(--accent) 8%,var(--surface));font-size:12px;color:var(--muted)}
.crosshair-readout{border:1px solid var(--border);border-radius:8px;padding:6px 9px;background:var(--surface);font-variant-numeric:tabular-nums;min-width:0}
.readout-head{display:flex;align-items:center;flex-wrap:wrap;gap:4px 10px;color:var(--ink)}
.readout-head strong{font-size:13px}
.halt-badge{padding:0 6px;border-radius:4px;background:var(--canvas);color:var(--muted);font-size:12px}
.quote-change.up{color:var(--rise-color)}.quote-change.down{color:var(--fall-color)}.quote-change.flat{color:var(--flat-color)}
.readout-grid{display:flex;flex-wrap:wrap;gap:2px 12px;margin-top:2px;font-size:12px}
.readout-grid b{font-weight:600;color:var(--ink)}
.readout-grid b.up{color:var(--rise-color)}.readout-grid b.down{color:var(--fall-color)}.readout-grid b.flat{color:var(--ink)}
.empty-readout{margin:0}
@media(max-width:600px){.period-switch{width:100%}.period-switch button{flex:1}.readout-grid{gap:2px 8px}}
</style>