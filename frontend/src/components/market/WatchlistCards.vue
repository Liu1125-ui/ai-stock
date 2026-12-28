<script setup lang="ts">
import PageState from '../PageState.vue'
import PilotLiveQuote from './PilotLiveQuote.vue'
import {stockRoute} from '../../router/listContext'
import {quoteAvailability,usePredictionCatalog} from './predictionCatalog'
import type {WatchlistItem} from '../../api/watchlist'
import type {Summary} from '../../api/market'
import {formatChangePercent,formatQuotePrice,quoteDirection} from './format'
import {onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {useRouter} from 'vue-router'
import {latestStockPredictions,type LatestStockPrediction} from '../../api/predictions'
import {openQuickAlert,openQuickOrder} from '../quickActions'
import {useCompareTray} from '../../stores/compareTray'
const compareTray=useCompareTray()
const props=defineProps<{items:WatchlistItem[];summaries:Record<string,Summary>;marketError?:string;busyId?:string;returnTo?:string;listLoading?:boolean;listLoaded?:boolean}>()
defineEmits<{remove:[id:string]}>()
const catalog=usePredictionCatalog()
const auth=useAuthStore()
const router=useRouter()
function openDetail(event:MouseEvent,item:WatchlistItem){
 const target=event.target as HTMLElement|null
 if(target?.closest('a,button,summary,details,input,select,label'))return
 void router.push(stockRoute('/market/'+item.instrumentId,props.returnTo||undefined))
}
const recent=ref<Record<string,LatestStockPrediction>>({})
const recentState=ref<'ready'|'loading'|'error'>('ready')
const stateLabel={RUNNING:'处理中',SUCCEEDED:'已生成',FAILED:'未完成'}
const shanghaiDate=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',dateStyle:'medium'})
const viewMode=ref<'compact'|'card'>('compact')
const viewKey=()=>auth.profile?.userId?'stock:watchlist-view:'+auth.profile.userId:''
function readView(){
 let value='compact'
 try{const saved=localStorage.getItem(viewKey());if(saved==='card'||saved==='compact')value=saved}catch{}
 viewMode.value=value as 'compact'|'card'
}
watch(()=>auth.profile?.userId,readView,{immediate:true})
function setView(mode:'compact'|'card'){
 viewMode.value=mode
 try{if(viewKey())localStorage.setItem(viewKey(),mode)}catch{}
}
let generation=0

async function loadRecent() {
 const turn=++generation
 const ids=[...new Set(props.items.map(item=>item.instrumentId).filter(id=>!id.startsWith('HK')))]
 const owner=auth.profile?.userId
 recent.value={}
 recentState.value='ready'
 if(!owner||!ids.length)return
 recentState.value='loading'
 try{
  const rows=await latestStockPredictions(ids)
  if(turn!==generation||auth.profile?.userId!==owner)return
  recent.value=Object.fromEntries(rows.filter(row=>ids.includes(row.instrumentId)).map(row=>[row.instrumentId,row]))
  recentState.value='ready'
 } catch {
  if(turn===generation&&auth.profile?.userId===owner)recentState.value='error'
 }
}

function stockName(instrumentId:string) {
 const name=props.summaries[instrumentId]?.displayName?.trim()
 return name?.toUpperCase()===instrumentId.toUpperCase()?'':name
}
function priceText(instrumentId:string){
 const raw=props.summaries[instrumentId]?.close
 return formatQuotePrice(raw??null,instrumentId.startsWith('HK')?'HK':'STOCK')
}
function directionClass(value?:string|null){
 const direction=quoteDirection(value??null)
 return {up:direction==='up',down:direction==='down',flat:direction==='flat'||direction==='unknown'}
}
function changeLabel(value?:string|null) {
 return value==null?'—':formatChangePercent(value)
}
function isStale(id:string){return props.summaries[id]?.state==='AVAILABLE'&&props.summaries[id]?.freshness==='STALE'}
function predictionText(id:string){
 if(recentState.value==='loading')return '正在读取最近预测…'
 if(recentState.value==='error')return '最近预测暂不可用'
 return recent.value[id]?'': '暂无本人预测'
}
watch([()=>auth.profile?.userId,()=>props.items.map(item=>item.instrumentId).join(',')],loadRecent,{immediate:true,flush:'sync'})
const watchRoot=ref<HTMLElement|null>(null)
function closeRowMenus(except?:HTMLElement|null){
 watchRoot.value?.querySelectorAll<HTMLDetailsElement>('details.row-more[open]').forEach(menu=>{if(menu!==except)menu.open=false})
}
function onRowMenuToggle(event:Event){
 const target=event.target as HTMLDetailsElement
 if(target.open)closeRowMenus(target)
}
function onRowDocumentPointer(event:Event){
 if(watchRoot.value&&!watchRoot.value.contains(event.target as Node))closeRowMenus()
}
function onRowDocumentKeydown(event:KeyboardEvent){
 if(event.key==='Escape')closeRowMenus()
}
onMounted(()=>{
 document.addEventListener('pointerdown',onRowDocumentPointer,true)
 document.addEventListener('keydown',onRowDocumentKeydown)
})
onBeforeUnmount(()=>{
 generation++
 document.removeEventListener('pointerdown',onRowDocumentPointer,true)
 document.removeEventListener('keydown',onRowDocumentKeydown)
})

</script>
<template>
<div v-if="items.length" ref="watchRoot" class="watchlist-wrap">
 <div class="view-toolbar" role="group" aria-label="自选视图切换">
  <span class="view-count">共 {{items.length}} 只</span>
  <div class="view-switch">
   <button type="button" data-test="view-compact" :aria-pressed="viewMode==='compact'" @click="setView('compact')">紧凑</button>
   <button type="button" data-test="view-card" :aria-pressed="viewMode==='card'" @click="setView('card')">卡片</button>
  </div>
 </div>
 <div class="watch-cards" :data-view="viewMode" :data-auth="auth.profile?'true':'false'">
  <article v-for="item in items" :key="item.instrumentId" class="watch-card" :class="{clickable:viewMode==='compact'}" @click="openDetail($event,item)">
   <div class="watch-identity">
    <h3 class="stock-title" :title="stockName(item.instrumentId) || item.instrumentId">{{stockName(item.instrumentId) || item.instrumentId}}</h3>
    <div class="stock-meta">
     <p v-if="stockName(item.instrumentId)" class="stock-code">{{item.instrumentId}}</p>
     <p class="stock-date" :title="`日线截至 ${summaries[item.instrumentId]?.lastTradeDate||'暂不可用'}`">
      <template v-if="summaries[item.instrumentId]?.state==='AVAILABLE'"><span class="date-full">日线截至 {{summaries[item.instrumentId]?.lastTradeDate}}</span><span class="date-short" aria-hidden="true">日线 {{summaries[item.instrumentId]?.lastTradeDate?.slice(5)}}</span></template>
      <template v-else>暂无已发布行情</template>
      <span v-if="isStale(item.instrumentId)" class="fresh-badge" title="行情日期落后于预期交易日">滞后</span>
     </p>
    </div>
    <p class="stock-date sr-only">{{quoteAvailability(summaries[item.instrumentId])}}</p>
   </div>
   <div v-if="item.instrumentId==='HK00700'" class="watch-price"><PilotLiveQuote :daily="summaries[item.instrumentId]" :compact="viewMode==='compact'"/></div>
   <div v-else class="watch-price">
    <strong v-if="summaries[item.instrumentId]?.close" :title="`精确收盘 ${summaries[item.instrumentId]?.close} ${item.instrumentId.startsWith('HK')?'港元':'元'}`">{{priceText(item.instrumentId)}}{{item.instrumentId.startsWith('HK')?' 港元':''}}</strong>
    <span v-else>—</span>
    <small v-if="item.instrumentId.startsWith('HK')&&!summaries[item.instrumentId]?.close">等待富途日线</small>
    <small v-else>未复权收盘价</small>
   </div>
   <div class="watch-change quote-change" :class="directionClass(summaries[item.instrumentId]?.dailyChangePercent)" :data-direction="quoteDirection(summaries[item.instrumentId]?.dailyChangePercent)" :title="summaries[item.instrumentId]?.dailyChangePercent!=null?`精确涨跌幅 ${summaries[item.instrumentId]?.dailyChangePercent}%`:undefined">
    <span class="change-pill">{{changeLabel(summaries[item.instrumentId]?.dailyChangePercent)}}</span>
    <small v-if="summaries[item.instrumentId]?.dailyChangePercent==null" class="sr-only">暂无涨跌幅</small>
   </div>
   <div v-if="auth.profile" class="latest-prediction">
    <template v-if="!item.instrumentId.startsWith('HK')">
     <router-link v-if="recent[item.instrumentId]" class="pred-badge" :data-state="recent[item.instrumentId]!.state" :to="{path:'/predictions',query:{predictionId:recent[item.instrumentId]?.predictionId}}" :title="`最近预测 · ${stateLabel[recent[item.instrumentId]!.state]} · ${shanghaiDate.format(new Date(recent[item.instrumentId]!.createdAt))}`">
       {{stateLabel[recent[item.instrumentId]!.state]}}<span class="sr-only"> · {{shanghaiDate.format(new Date(recent[item.instrumentId]!.createdAt))}}</span>
     </router-link>
     <span v-else class="pred-badge" data-state="none" title="暂无本人预测">—</span>
     <span class="sr-only">{{predictionText(item.instrumentId)}}</span>
    </template>
    <span v-else class="pred-badge" data-state="none" title="港股暂无最近预测状态">—</span>
   </div>
   <div class="watch-actions">
    <span class="prediction-entry">
      <router-link v-if="catalog.canSubmit(item.instrumentId,summaries[item.instrumentId])" class="action-link" :to="stockRoute('/market/'+item.instrumentId+'/predict',returnTo)">发起预测</router-link>
      <el-button v-else text disabled :title="catalog.reason(item.instrumentId,summaries[item.instrumentId],item.marketPreparation)">预测</el-button>
      <small class="sr-only" role="status">{{catalog.reason(item.instrumentId,summaries[item.instrumentId],item.marketPreparation)}}</small>
    </span>
    <router-link class="action-link" :to="stockRoute('/market/'+item.instrumentId,returnTo)">查看分析</router-link>
    <details class="row-more" @toggle="onRowMenuToggle">
      <summary aria-label="更多操作" title="更多操作">···</summary>
      <div class="row-more-list" role="menu">
        <router-link :to="stockRoute('/market/'+item.instrumentId,returnTo)">查看分析</router-link>
        <router-link v-if="catalog.canSubmit(item.instrumentId,summaries[item.instrumentId])" :to="stockRoute('/market/'+item.instrumentId+'/predict',returnTo)">发起预测</router-link>
        <router-link v-if="!item.instrumentId.startsWith('HK')" :to="stockRoute('/alerts',returnTo,{instrumentId:item.instrumentId})">设预警</router-link>
        <router-link :to="{path:'/comparisons',query:{ids:item.instrumentId}}">加入对比</router-link>
        <button type="button" @click="compareTray.toggle(item.instrumentId,stockName(item.instrumentId)||undefined);closeRowMenus()">{{compareTray.has(item.instrumentId)?'移出对比篮':'+ 对比篮'}}</button>
        <button v-if="!item.instrumentId.startsWith('HK')" type="button" @click="openQuickAlert({instrumentId:item.instrumentId,name:stockName(item.instrumentId)||undefined,close:summaries[item.instrumentId]?.close});closeRowMenus()">快捷设预警</button>
        <button v-if="!item.instrumentId.startsWith('HK')" type="button" @click="openQuickOrder({instrumentId:item.instrumentId,name:stockName(item.instrumentId)||undefined,close:summaries[item.instrumentId]?.close});closeRowMenus()">快捷模拟下单</button>
        <router-link v-if="!item.instrumentId.startsWith('HK')" :to="{path:'/simulation',query:{instrumentId:item.instrumentId}}">模拟下单</router-link>
        <el-button text type="danger" :loading="busyId===item.instrumentId" :disabled="!!busyId" @click="$emit('remove',item.instrumentId)">移除自选</el-button>
      </div>
    </details>
   </div>
  </article>
 </div>
</div>
<PageState v-else-if="listLoading" kind="loading" message="正在读取自选股…"/>
<PageState v-else-if="listLoaded!==false" kind="empty" message="还没有自选股。先搜索股票，再加入自己的列表。"/>
<p v-if="marketError" class="inline-warning" role="status">{{marketError}}；自选记录仍可查看和移除。</p>
<p v-if="recentState==='error'" class="inline-warning" role="status"><el-button text @click="loadRecent">重试最近预测</el-button></p>
<p v-if="catalog.failed.value" class="inline-warning" role="status">暂无法确认预测模型，行情和自选记录仍可使用。<el-button text @click="catalog.reload">重新检查预测入口</el-button></p>
</template>
<style scoped>
.watchlist-wrap{min-width:0;container-type:inline-size}
.view-toolbar{display:flex;justify-content:space-between;align-items:center;gap:8px;margin:0 0 6px;font-size:12px;color:var(--muted)}
.view-switch{display:inline-flex;border:1px solid var(--border);border-radius:8px;overflow:hidden}
.view-switch button{min-height:32px;padding:2px 10px;border:0;background:transparent;color:var(--muted);font:inherit;cursor:pointer}
.view-switch button[aria-pressed="true"]{background:color-mix(in srgb,var(--accent) 14%,var(--surface));color:var(--accent);font-weight:700}
.view-switch button:focus-visible{outline:2px solid var(--accent);outline-offset:-2px}
.watch-cards{display:grid;gap:8px}
.watch-card{min-width:0;background:light-dark(#fff,#172231);border:1px solid var(--border);border-radius:12px;padding:10px 12px}
.watch-cards[data-view="compact"] .watch-card{display:grid;grid-template-columns:minmax(100px,1fr) minmax(82px,auto) minmax(60px,auto) auto;align-items:center;gap:3px 6px;padding:7px 8px}
.watch-cards[data-view="compact"][data-auth="true"] .watch-card{grid-template-columns:minmax(100px,1fr) minmax(82px,auto) minmax(60px,auto) minmax(46px,auto) auto}
.watch-cards[data-view="card"]{grid-template-columns:repeat(auto-fill,minmax(260px,1fr))}
.watch-cards[data-view="card"] .watch-card{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px 12px;padding:16px}
.watch-identity{min-width:0}
.stock-title{font-weight:700;font-size:15px;margin:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.stock-meta{display:flex;align-items:center;gap:5px;min-width:0;line-height:1.35}
.stock-date{display:flex;align-items:center;gap:5px;min-width:0}
.date-short{display:none}
.watch-cards[data-view="compact"] .date-full{display:none}
.watch-cards[data-view="compact"] .date-short{display:inline}
.stock-code{flex:none}
.stock-code,.stock-date,.watch-price small{display:block;color:var(--muted);font-size:12px;margin:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.stock-code{font-variant-numeric:tabular-nums}
.watch-cards[data-view="compact"] .stock-title{font-size:14px;line-height:1.35}
.watch-cards[data-view="compact"] .stock-code,.watch-cards[data-view="compact"] .stock-date{font-size:11px}
.watch-cards[data-view="compact"] .watch-price>small{display:none}
.watch-cards[data-view="compact"] .watch-price strong{font-size:15px;line-height:1.3}
.watch-cards[data-view="compact"] .pred-badge{min-height:26px;padding:0 3px}
.watch-cards[data-view="compact"] .action-link{font-size:12px;padding:4px 3px;min-height:44px}
.watch-cards[data-view="compact"] .prediction-entry :deep(.el-button){font-size:12px;padding:4px 4px;min-height:36px;height:auto}
.watch-cards[data-view="compact"] .row-more summary{min-width:32px;min-height:44px}
.fresh-badge{display:inline-block;margin-left:5px;padding:0 5px;border-radius:4px;background:light-dark(#fff2dd,#42331d);color:light-dark(#8a5300,#ffcf89);font-size:11px;line-height:17px;font-weight:600}
.watch-price{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}
.watch-price strong{display:block;font-size:16px}
.watch-change{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}
.change-pill{display:inline-block;padding:2px 6px;border-radius:7px;font-weight:700;font-size:12px;line-height:1.4}
:root[data-quote-palette="cvd"] .watch-change::before{content:none}
:root[data-quote-palette="cvd"] .watch-change[data-direction="up"] .change-pill::before{content:"▲ "}
:root[data-quote-palette="cvd"] .watch-change[data-direction="down"] .change-pill::before{content:"▼ "}
.quote-change.up .change-pill{color:var(--rise-color);background:var(--rise-bg)}
.quote-change.down .change-pill{color:var(--fall-color);background:var(--fall-bg)}
.quote-change.flat .change-pill{color:var(--flat-color);background:var(--canvas)}
.latest-prediction{margin:0;font-size:12px;color:var(--muted);text-align:center;white-space:nowrap}
.pred-badge{display:inline-flex;align-items:center;min-height:32px;padding:0 6px;border-radius:6px;color:var(--muted);font-size:12px}
.pred-badge[data-state="SUCCEEDED"]{color:var(--accent);background:color-mix(in srgb,var(--accent) 10%,transparent)}
.watch-actions{display:flex;align-items:center;justify-content:flex-end;gap:2px;white-space:nowrap}
.prediction-entry{display:inline-flex;align-items:center}
.action-link{font-weight:600;padding:8px 5px;font-size:13px;min-height:36px;display:inline-flex;align-items:center}
.row-more{position:relative}
.row-more summary{list-style:none;display:inline-grid;place-items:center;min-width:36px;min-height:36px;border-radius:7px;cursor:pointer;color:var(--muted);font-weight:700;user-select:none}
.row-more summary::-webkit-details-marker{display:none}
.row-more[open] summary{background:var(--canvas);color:var(--ink)}
.row-more summary:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.row-more-list{position:absolute;right:0;top:calc(100% + 2px);z-index:20;display:grid;min-width:120px;padding:4px;border:1px solid var(--border);border-radius:9px;background:var(--surface);box-shadow:0 8px 20px rgba(20,40,80,.18)}
.row-more-list a,.row-more-list button{display:flex;align-items:center;justify-content:flex-start;min-height:40px;padding:4px 9px;border:0;border-radius:6px;background:transparent;color:var(--ink);font:inherit;font-size:13px;text-align:left;cursor:pointer;width:100%}
.row-more-list :is(a,button):hover{background:var(--canvas)}
.watch-cards[data-view="compact"] .watch-card>.latest-prediction{grid-column:auto}
.watch-cards[data-view="card"] .latest-prediction{grid-column:1/-1;text-align:left}
.watch-cards[data-view="card"] .watch-actions{grid-column:1/-1;justify-content:flex-start;flex-wrap:wrap}
.inline-warning{color:light-dark(#a0481b,#ffabab);font-size:14px}
.sr-only{position:absolute!important;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
@container (max-width:480px){
 .watch-cards[data-view="compact"][data-auth="true"] .watch-card{grid-template-columns:minmax(0,1fr) minmax(74px,auto) minmax(56px,auto) auto;gap:3px 5px}
 .watch-cards[data-view="compact"] .latest-prediction{display:none}
 .watch-cards[data-view="compact"] .action-link{padding:4px 2px}
}
@media(max-width:600px){
 .watch-cards[data-view="compact"] .watch-card{grid-template-columns:minmax(0,1fr) auto auto auto;gap:4px 6px;padding:6px 8px}
 .watch-cards[data-view="compact"] .watch-identity{grid-column:1;grid-row:1}
 .watch-cards[data-view="compact"] .watch-price{grid-column:2;grid-row:1}
 .watch-cards[data-view="compact"] .watch-change{grid-column:3;grid-row:1}
 .watch-cards[data-view="compact"] .latest-prediction{display:none}
 .watch-cards[data-view="compact"] .watch-actions{grid-column:4;grid-row:1}
 .watch-cards[data-view="compact"] .watch-actions .prediction-entry,.watch-cards[data-view="compact"] .watch-actions>.action-link{display:none}
 .stock-title{font-size:14px}
}
@container (max-width:430px){
 .watch-cards[data-view="compact"] .watch-card{gap:2px 2px;padding:6px 5px}
 .watch-cards[data-view="compact"] .stock-title{font-size:13px}
 .watch-cards[data-view="compact"] .action-link{font-size:11px;padding:4px 2px}
 .watch-cards[data-view="compact"] .row-more summary{min-width:28px}
 .view-toolbar{display:none}
}
</style>