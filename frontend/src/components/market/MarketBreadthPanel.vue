<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from 'vue'
import InfoTip from '../InfoTip.vue'
import {marketSentiment,marketRanking,type MarketSentiment,type MarketRanking,type RankingType} from '../../api/market'
import {formatChangePercent,formatCompactAmount,formatQuotePrice,quoteDirection} from './format'

const typeLabels:Record<RankingType,string>={
 GAIN:'涨幅榜',LOSS:'跌幅榜',TURNOVER:'成交额榜',RETURN5:'5 日涨幅榜',RETURN20:'20 日涨幅榜'
}
const types=Object.keys(typeLabels) as RankingType[]
const type=ref<RankingType>('GAIN'),page=ref(1),size=20
const sentiment=ref<MarketSentiment|null>(null),ranking=ref<MarketRanking|null>(null)
const loading=ref(false),error=ref('')
let timer:ReturnType<typeof setTimeout>|undefined,turn=0
function clear(){clearTimeout(timer);timer=undefined}
onUnmounted(()=>{turn++;clear()})
async function load(){
 clear()
 const id=++turn
 loading.value=true
 error.value=''
 try{
  const [s,r]=await Promise.all([marketSentiment(),marketRanking(type.value,page.value,size)])
  if(id!==turn)return
  sentiment.value=s
  ranking.value=r
  if(s.state==='RUNNING'||r.state==='RUNNING')timer=setTimeout(()=>void load(),2500)
 }catch(e){
  if(id===turn)error.value=(e as Error).message||'市场情绪暂不可用'
 }finally{
  if(id===turn)loading.value=false
 }
}
function changeType(){page.value=1;ranking.value=null;void load()}
function changePage(next:number){if(next<1)return;page.value=next;ranking.value=null;void load()}
onMounted(()=>void load())

const state=computed(()=>{
 if(sentiment.value?.state==='DONE')return 'DONE'
 if(sentiment.value?.state==='FAILED')return 'FAILED'
 if(sentiment.value?.state==='RUNNING'||ranking.value?.state==='RUNNING')return 'RUNNING'
 return loading.value?'RUNNING':''
})
const rankingFailed=computed(()=>ranking.value?.state==='FAILED')
const excludedText=computed(()=>{
 const reasons=sentiment.value?.excludedReasons
 if(!reasons)return ''
 const labels:[keyof typeof reasons,string][]=[['noData','无行情'],['staleDate','日期落后'],['suspended','停牌'],['invalid','数据异常'],['noPrevious','无前收盘']]
 return labels.map(([key,label])=>label+' '+reasons[key]).join('，')
})
const rankingState=computed(()=>ranking.value?.state||(loading.value?'RUNNING':''))
const temperature=computed(()=>{
 const s=sentiment.value
 if(!s||s.up==null||s.down==null||s.flat==null)return null
 const total=Math.max(1,s.up+s.down+s.flat)
 return {up:s.up/total*100,flat:s.flat/total*100,down:s.down/total*100,total:s.up+s.down+s.flat}
})
const hasExtendedMetrics=computed(()=>{
 const s=sentiment.value
 return !!s&&(s.totalAmountYuan!=null||s.limitUpApprox!=null||s.limitDownApprox!=null)
})
const maxBucket=computed(()=>Math.max(1,...(sentiment.value?.distribution??[]).map(b=>b.count)))
function directionClass(value:string|null|undefined){
 const direction=quoteDirection(value)
 return {up:direction==='up',down:direction==='down',flat:direction==='flat'||direction==='unknown'}
}
</script>
<template>
 <section class="market-panel breadth" aria-labelledby="market-breadth-heading">
  <div class="breadth-head">
   <div class="breadth-title">
    <h2 id="market-breadth-heading">市场情绪与排行</h2>
    <InfoTip label="市场情绪口径说明">
     <p>按同一交易日、同一证券目录口径计算；仅展示当日有完整行情的股票，缺数参与排除统计但不参与排序，也不归为平盘。</p>
     <p>平盘仅指涨跌幅精确为 0；无前收盘、无数据、停牌、日期落后和异常不计为平盘。</p>
     <p v-if="excludedText">本日排除原因：{{excludedText}}。</p>
     <p v-if="sentiment?.limitRuleNote">{{sentiment.limitRuleNote}}</p>
    </InfoTip>
   </div>
   <button type="button" :disabled="loading" @click="load">{{loading?'刷新中…':'刷新'}}</button>
  </div>
  <p v-if="error" role="alert" class="error">市场情绪与排行暂不可用：{{error}} <button type="button" @click="load">重试</button></p>
  <template v-if="state==='RUNNING'">
   <p role="status" class="hint">正在计算全市场快照… 页面将自动刷新。</p>
  </template>
  <p v-else-if="state==='FAILED'" role="alert" class="error">市场快照计算失败，请稍后重试（30 秒内不会重复计算）。 <button type="button" @click="load">重试</button></p>
  <template v-else-if="sentiment?.state==='DONE'">
   <p class="breadth-compact" role="status">
    行情日期 <strong>{{sentiment.tradeDate||'—'}}</strong> · 目录 <strong>{{sentiment.directoryTotal}}</strong> 只 · 参与 <strong>{{sentiment.participated}}</strong> 只 · 排除 <strong>{{sentiment.excluded}}</strong> 只（点开标题旁 ⓘ 看口径）
   </p>
   <div class="counts">
    <div class="count up" data-direction="up"><span>上涨</span><strong>{{sentiment.up}}</strong></div>
    <div class="count down" data-direction="down"><span>下跌</span><strong>{{sentiment.down}}</strong></div>
    <div class="count flat"><span>平盘</span><strong>{{sentiment.flat}}</strong></div>
   </div>
   <div v-if="temperature" class="temperature-bar" role="img"
     :aria-label="`涨跌温度：上涨 ${sentiment.up} 只，平盘 ${sentiment.flat} 只，下跌 ${sentiment.down} 只`"
     :title="`上涨 ${sentiment.up} · 平盘 ${sentiment.flat} · 下跌 ${sentiment.down}`">
    <span class="temp-up" :style="{flexBasis:temperature.up+'%'}"></span>
    <span class="temp-flat" :style="{flexBasis:temperature.flat+'%'}"></span>
    <span class="temp-down" :style="{flexBasis:temperature.down+'%'}"></span>
   </div>
   <div v-if="hasExtendedMetrics" class="metrics-strip" data-test="breadth-extended">
    <span v-if="sentiment.totalAmountYuan!=null" class="metric-chip">
     两市成交额 <strong>{{formatCompactAmount(sentiment.totalAmountYuan)}}</strong>
     <small v-if="sentiment.amountMissing">（缺 {{sentiment.amountMissing}} 只）</small>
    </span>
    <span v-if="sentiment.limitUpApprox!=null" class="metric-chip up">近似涨停 <strong>{{sentiment.limitUpApprox}}</strong></span>
    <span v-if="sentiment.strongUp!=null" class="metric-chip up">≥+5% <strong>{{sentiment.strongUp}}</strong></span>
    <span v-if="sentiment.strongDown!=null" class="metric-chip down">≤-5% <strong>{{sentiment.strongDown}}</strong></span>
    <span v-if="sentiment.limitDownApprox!=null" class="metric-chip down">近似跌停 <strong>{{sentiment.limitDownApprox}}</strong></span>
   </div>
   <div v-if="sentiment.distribution?.length" class="dist-chart" role="img" data-test="breadth-distribution"
     :aria-label="'涨跌分布：'+sentiment.distribution.map(b=>b.label+' '+b.count+'只').join('，')">
    <div v-for="b in sentiment.distribution" :key="b.key" class="dist-col" :data-tone="b.tone" :title="`${b.label}：${b.count} 只`">
     <span class="dist-count">{{b.count}}</span>
     <div class="dist-bar-wrap"><span class="dist-bar" :style="{height:(b.count/maxBucket*100)+'%'}"/></div>
     <span class="dist-label">{{b.label}}</span>
    </div>
   </div>
  </template>

  <div class="ranking-head">
   <label>排行类型
    <select v-model="type" aria-label="排行类型" @change="changeType">
     <option v-for="item in types" :key="item" :value="item">{{typeLabels[item]}}</option>
    </select>
   </label>
   <span v-if="ranking?.state==='DONE'&&ranking.total!=null">共 {{ranking.total}} 条</span>
  </div>
  <p v-if="rankingState==='RUNNING'" role="status" class="hint">排行计算中…</p>
  <template v-else-if="ranking?.state==='DONE'">
   <p v-if="!ranking.items.length" class="hint">该排行暂无符合完整行情条件的股票。</p>
   <div v-else class="table-wrap">
    <table>
     <caption class="sr-only">市场排行</caption>
     <thead><tr><th scope="col">排名</th><th scope="col">股票</th><th scope="col">收盘</th><th scope="col">涨跌幅</th><th scope="col">成交额</th><th scope="col">5 日</th><th scope="col">20 日</th></tr></thead>
     <tbody>
      <tr v-for="item in ranking.items" :key="item.instrumentId">
       <td>{{item.rank}}</td>
       <td><router-link :to="'/market/'+item.instrumentId">{{item.name}} · {{item.instrumentId}}</router-link></td>
       <td class="num" :title="`精确收盘 ${item.close}`">{{formatQuotePrice(item.close,'STOCK')}}</td>
       <td class="num quote-change" :class="directionClass(item.changePercent)" :data-direction="quoteDirection(item.changePercent)" :title="`精确涨跌幅 ${item.changePercent}%`">{{formatChangePercent(item.changePercent)}}</td>
       <td class="num" :title="`精确成交额 ${item.amountYuan??'—'} 元`">{{formatCompactAmount(item.amountYuan)}}</td>
       <td class="num quote-change" :class="directionClass(item.return5)" :data-direction="quoteDirection(item.return5)">{{formatChangePercent(item.return5)}}</td>
       <td class="num quote-change" :class="directionClass(item.return20)" :data-direction="quoteDirection(item.return20)">{{formatChangePercent(item.return20)}}</td>
      </tr>
     </tbody>
    </table>
   </div>
   <InfoTip variant="details" summary="排行口径与缺失说明">
    <p>排行仅展示当日有完整行情的股票，缺数不参与排序；成交额缺失或阶段涨幅历史不足的股票不计入对应排行<span v-if="ranking.metricMissing">（本排行指标缺失 {{ranking.metricMissing}} 只）</span>。并列时按股票代码升序排列。</p>
   </InfoTip>
   <div class="pager" v-if="(ranking.totalPages||0)>1">
    <button type="button" :disabled="page<=1||loading" @click="changePage(page-1)">上一页</button>
    <span>第 {{ranking.page}} / {{ranking.totalPages}} 页</span>
    <button type="button" :disabled="page>=(ranking.totalPages||1)||loading" @click="changePage(page+1)">下一页</button>
   </div>
  </template>
  <p v-else-if="rankingFailed" role="alert" class="notice">市场排行读取失败，请点击刷新重试。</p>
 </section>
</template>
<style scoped>
.breadth{margin-top:16px;line-height:1.6}
.breadth-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.breadth-title{display:flex;align-items:center;gap:2px;flex-wrap:wrap}
.breadth-head h2{font-size:20px;margin:0}
.breadth-compact{margin:2px 0 8px;color:var(--muted);font-size:.9rem}
.breadth-compact strong{color:var(--ink)}
.hint{color:var(--muted);font-size:.9rem}
.error{color:light-dark(#b42318,#ffb4ab)}
button{min-height:42px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;color:inherit;background:var(--surface);cursor:pointer}
button:disabled{opacity:.6;cursor:not-allowed}
select{min-height:40px;padding:4px 8px;border:1px solid var(--border);border-radius:8px;color:inherit;background:var(--surface)}
.counts{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:10px 0 8px}
.count{border:1px solid var(--border);border-radius:10px;padding:10px;display:flex;flex-direction:column;gap:2px;background:var(--surface)}
.count span{color:var(--muted);font-size:.85rem}
.count strong{font-size:1.4rem;font-variant-numeric:tabular-nums}
.count.up strong{color:var(--rise-color)}
.count.down strong{color:var(--fall-color)}
.count.flat strong{color:var(--flat-color)}
.temperature-bar{display:flex;height:8px;width:100%;overflow:hidden;border-radius:999px;background:var(--canvas);margin:2px 0 10px}
.temperature-bar span{display:block;min-width:0;transition:flex-basis .2s ease}
.temp-up{background:var(--rise-color)}.temp-flat{background:var(--flat-color)}.temp-down{background:var(--fall-color)}
.metrics-strip{display:flex;flex-wrap:wrap;gap:6px 8px;margin:4px 0 8px;font-size:.82rem}
.metric-chip{display:inline-flex;align-items:baseline;gap:4px;padding:2px 8px;border:1px solid var(--border);border-radius:999px;background:var(--canvas);color:var(--muted);font-variant-numeric:tabular-nums}
.metric-chip strong{color:var(--ink)}
.metric-chip.up strong{color:var(--rise-color)}.metric-chip.down strong{color:var(--fall-color)}
.dist-chart{display:grid;grid-template-columns:repeat(9,minmax(36px,1fr));gap:4px;align-items:end;margin:6px 0 10px;padding:8px 6px 6px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);font-variant-numeric:tabular-nums;overflow-x:auto;max-width:100%}
.dist-col{display:flex;flex-direction:column;align-items:center;gap:2px;min-width:0}
.dist-count{font-size:11px;color:var(--muted);line-height:1.1}
.dist-bar-wrap{width:100%;height:38px;display:flex;align-items:flex-end;justify-content:center}
.dist-bar{display:block;width:min(24px,80%);min-height:2px;border-radius:3px 3px 0 0;background:var(--flat-color)}
.dist-col[data-tone="up"] .dist-bar{background:var(--rise-color)}
.dist-col[data-tone="down"] .dist-bar{background:var(--fall-color)}
.dist-label{font-size:10px;color:var(--muted);white-space:nowrap;line-height:1.2}
.ranking-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;margin-top:10px}
.table-wrap{overflow-x:auto;max-width:100%;margin:8px 0}
table{border-collapse:collapse;width:100%;min-width:640px;font-size:.9rem;font-variant-numeric:tabular-nums}
th,td{padding:6px 8px;border-bottom:1px solid var(--border);text-align:left;white-space:nowrap}
td.num{text-align:right}
td a{color:inherit}
.up{color:var(--rise-color)}
.down{color:var(--fall-color)}
.flat{color:var(--flat-color)}
.pager{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:8px}
.sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
@media(prefers-reduced-motion:reduce){.temperature-bar span{transition:none}}
@media(max-width:480px){.counts{gap:6px}.count{padding:8px}.table-wrap{margin-inline:-8px}}
</style>