<script setup lang="ts">
import {computed} from 'vue'
import type {HoldingWindow,VerificationPointLike} from '../../components/predictionReview'

const props=defineProps<{
 points:VerificationPointLike[]
 holding?:HoldingWindow|null
}>()

const chart=computed(()=>{
 const rows=props.points.filter(p=>p.targetDate&&p.referencePrice!=null)
 if(!rows.length)return null
 const actual=rows.map(p=>p.state==='VERIFIED'&&p.actualPrice!=null&&Number.isFinite(Number(p.actualPrice))?Number(p.actualPrice):null)
 const refs=rows.map(p=>Number(p.referencePrice)).filter(v=>Number.isFinite(v))
 const vals=[...refs,...actual.filter((x):x is number=>x!==null)]
 if(!vals.length)return null
 const low=Math.min(...vals),high=Math.max(...vals),span=high-low||1
 const stepX=rows.length>1?440/(rows.length-1):0
 const xAt=(i:number)=>rows.length>1?50+i*stepX:270
 const yAt=(v:number)=>168-(v-low)/span*116

 const forecast=rows.map((p,i)=>`${xAt(i)},${yAt(Number(p.referencePrice))}`).join(' ')
 const dots=rows.flatMap((p,i)=>actual[i]===null?[]:[{x:xAt(i),y:yAt(actual[i]!),date:p.targetDate!,price:p.actualPrice!}])
 const segments=actual.flatMap((v,i)=>i>0&&v!==null&&actual[i-1]!==null?[{a:{x:xAt(i-1),y:yAt(actual[i-1]!)},b:{x:xAt(i),y:yAt(v)},key:i}]:[])
 const statusMarkers=rows.flatMap((p,i)=>{
  if(p.state==='VERIFIED')return []
  const kind=p.state==='WAITING'||p.state==='PENDING'?'waiting':p.state==='SUSPENDED'?'suspended':'failed'
  return [{x:xAt(i),y:yAt(Number(p.referencePrice)),date:p.targetDate!,kind,key:p.targetDate!+'-'+i}]
 })

 // Actual holding band inside the 5-day target window
 let band:{x:number;width:number;label:string}|null=null
 const h=props.holding
 if(h?.startDate&&h?.endDate){
  const dates=rows.map(p=>p.targetDate!)
  const firstWindow=dates[0]!
  const lastWindow=dates[dates.length-1]!
  if(h.endDate>=firstWindow&&h.startDate<=lastWindow){
   let startIdx=dates.findIndex(d=>d>=h.startDate!)
   if(startIdx<0)startIdx=0
   let endIdx=-1
   for(let i=dates.length-1;i>=0;i--)if(dates[i]!<=h.endDate!){endIdx=i;break}
   if(endIdx<startIdx)endIdx=startIdx
   const pad=rows.length>1?Math.min(18,stepX*0.22):28
   const x1=Math.max(24,xAt(startIdx)-pad)
   const x2=Math.min(516,xAt(endIdx)+pad)
   const label=h.isHolding?'持有中区间':'实际持有区间'
   band={x:x1,width:Math.max(12,x2-x1),label}
  }
 }

 const tradeDots=rows.flatMap((p,i)=>props.holding?.tradeDates.includes(p.targetDate!)?[{x:xAt(i),date:p.targetDate!}]:[])

 return {
  rows,forecast,dots,segments,statusMarkers,band,tradeDots,
  xAt,low:low.toFixed(2),high:high.toFixed(2),
  holdingOutside:!!(h?.startDate&&h?.endDate&&rows.length&&(h.endDate<rows[0]!.targetDate!||h.startDate>rows[rows.length-1]!.targetDate!)),
 }
})
</script>

<template>
 <div v-if="chart" class="review-chart" data-test="review-comparison-chart">
  <p class="legend">
   <span class="lg-item"><i class="sw forecast"></i>预测参考价（完整 5 日窗口）</span>
   <span class="lg-item"><i class="sw actual"></i>已核验实际收盘价</span>
   <span class="lg-item"><i class="sw waiting"></i>待核验/待发布</span>
   <span class="lg-item"><i class="sw failed"></i>缺失/失败/停牌（不连线）</span>
   <span v-if="chart.band" class="lg-item"><i class="sw band"></i>{{chart.band.label}}</span>
  </p>
  <svg viewBox="0 0 540 214" role="img" aria-label="五日预测参考价与已核验实际收盘价对照图">
   <rect v-if="chart.band" :x="chart.band.x" y="24" :width="chart.band.width" height="154" rx="6" class="holding-band" data-test="holding-band"/>
   <path d="M40 24 V178 H505" fill="none" stroke="var(--border,#dbe3ed)"/>
   <text x="36" y="38" text-anchor="end" fill="var(--muted,#526179)" font-size="10">{{chart.high}}</text>
   <text x="36" y="172" text-anchor="end" fill="var(--muted,#526179)" font-size="10">{{chart.low}}</text>
   <polyline :points="chart.forecast" fill="none" stroke="var(--accent,#315ed0)" stroke-width="2" stroke-dasharray="6 4"/>
   <line v-for="s in chart.segments" :key="'seg-'+s.key" data-actual-segment :x1="s.a.x" :y1="s.a.y" :x2="s.b.x" :y2="s.b.y" stroke="var(--ink,#17253d)" stroke-width="2.2"/>
   <circle v-for="d in chart.dots" :key="'dot-'+d.date" data-actual-point :cx="d.x" :cy="d.y" r="4.5" fill="var(--ink,#17253d)">
    <title>{{d.date}} 实际收盘 {{d.price}} 元</title>
   </circle>
   <template v-for="m in chart.statusMarkers" :key="m.key">
    <circle v-if="m.kind==='waiting'" :cx="m.x" :cy="178" r="4" fill="var(--surface,#fff)" stroke="var(--muted,#526179)" stroke-width="1.5">
     <title>{{m.date}} 待发布或待核验</title>
    </circle>
    <g v-else-if="m.kind==='suspended'">
     <rect :x="m.x-4" y="174" width="8" height="8" fill="light-dark(#f3e8ff,#36254a)" stroke="light-dark(#7e22ce,#d8b4fe)" stroke-width="1.2"/>
     <title>{{m.date}} 停牌</title>
    </g>
    <g v-else>
     <path :d="`M${m.x-4} 174 L${m.x+4} 182 M${m.x+4} 174 L${m.x-4} 182`" stroke="light-dark(#b42318,#ff8a80)" stroke-width="1.8"/>
     <title>{{m.date}} 行情缺失或核验失败</title>
    </g>
   </template>
   <text v-for="td in chart.tradeDots" :key="'tr-'+td.date" :x="td.x" y="20" text-anchor="middle" fill="light-dark(#8a5300,#ffd28a)" font-size="10" font-weight="600">成交</text>
   <text v-for="(p,i) in chart.rows" :key="'lbl-'+p.targetDate" :x="chart.xAt(i)" y="200" text-anchor="middle" fill="var(--muted,#526179)" font-size="11">{{p.targetDate!.slice(5)}}</text>
  </svg>
  <p v-if="holding?.startDate&&holding?.endDate" class="holding-note">
   实际持有区间：{{holding.startDate}} 至 {{holding.endDate}}<span v-if="holding.heldDays!=null">（约 {{holding.heldDays}} 个自然日<span v-if="holding.isHolding">，当前持有中</span>）</span>
   <span v-if="chart.holdingOutside"> · 持有日期在五日预测窗口之外，图中仍保留完整五日窗口。</span>
  </p>
 </div>
</template>

<style scoped>
.review-chart{margin-top:8px}
.legend{display:flex;flex-wrap:wrap;gap:6px 14px;margin:0 0 6px;font-size:12px;color:var(--muted,#526179)}
.lg-item{display:inline-flex;align-items:center;gap:5px}
.sw{display:inline-block;width:14px;height:3px;border-radius:2px}
.sw.forecast{border-top:2px dashed var(--accent,#315ed0);height:0}
.sw.actual{background:var(--ink,#17253d)}
.sw.waiting{width:8px;height:8px;border-radius:50%;border:1.5px solid var(--muted,#526179);background:var(--surface,#fff)}
.sw.failed{background:light-dark(#b42318,#ff8a80);width:10px;height:2px;transform:rotate(45deg)}
.sw.band{width:12px;height:10px;background:color-mix(in srgb,var(--accent,#315ed0) 16%,transparent);border:1px solid color-mix(in srgb,var(--accent,#315ed0) 40%,transparent)}
svg{display:block;width:100%;max-width:720px;height:auto}
.holding-band{fill:color-mix(in srgb,var(--accent,#315ed0) 12%,transparent);stroke:color-mix(in srgb,var(--accent,#315ed0) 28%,transparent);stroke-dasharray:3 2}
.holding-note{margin:4px 0 0;font-size:12px;color:var(--muted,#526179);line-height:1.5}
</style>
