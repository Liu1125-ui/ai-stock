<script setup lang="ts">
import PageState from '../../components/PageState.vue'
import {onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {searchQuery,stockRoute} from '../../router/listContext'
import {useListScroll} from '../../router/listScroll'
import {searchInstruments,summaries,type Instrument,type Summary} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
import {provideHomePredictionCatalog,quoteAvailability} from '../../components/market/predictionCatalog'
import MarketOverview from '../../components/market/MarketOverview.vue'
import WatchlistCards from '../../components/market/WatchlistCards.vue'
import RecentPredictions from '../../components/market/RecentPredictions.vue'
import RecentMessages from '../messages/RecentMessages.vue'
const route=useRoute(),router=useRouter(),restoreListScroll=useListScroll()
const watchlist=useWatchlistStore(),query=ref(searchQuery(route.query.q)),results=ref<Instrument[]>([]),quotes=ref<Record<string,Summary>>({}),searchError=ref(''),marketError=ref(''),listError=ref(''),searching=ref(false),busyId=ref('')
const catalog=provideHomePredictionCatalog()
let timer:ReturnType<typeof setTimeout>|undefined,sequence=0
async function loadSearch(value:string){const turn=++sequence;searching.value=true;searchError.value='';try{const page=await searchInstruments(value);if(turn===sequence)results.value=page.items}catch(e){if(turn===sequence)searchError.value=(e as Error).message}finally{if(turn===sequence)searching.value=false}}
async function search(){
 clearTimeout(timer)
 const value=searchQuery(query.value)
 if(value!==searchQuery(route.query.q)){
  await router.replace({path:'/',query:value?{q:value}:{}})
 }else await loadSearch(value)
}
watch(()=>searchQuery(route.query.q),value=>{query.value=value;void loadSearch(value)})
function clearSearch(){query.value='';void search()}
function queueSearch(){clearTimeout(timer);timer=setTimeout(()=>void search(),250)}
async function loadWatchlist(){listError.value='';marketError.value='';try{await watchlist.load(1)}catch(e){listError.value=(e as Error).message;return}if(!watchlist.items.length){quotes.value={};return}try{const data=await summaries(watchlist.items.map(x=>x.instrumentId));quotes.value=Object.fromEntries(data.map(x=>[x.instrumentId,x]))}catch{marketError.value='行情暂不可用'}}
async function add(id:string){busyId.value=id;listError.value='';try{await watchlist.add(id);await loadWatchlist()}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
async function remove(id:string){busyId.value=id;listError.value='';try{await watchlist.remove(id);delete quotes.value[id]}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
onMounted(()=>{
 const path=route.fullPath
 void Promise.all([loadSearch(query.value),loadWatchlist()]).then(()=>restoreListScroll(path))
});onUnmounted(()=>{clearTimeout(timer);sequence++})
</script>
<template><main class="market-page"><div class="market-layout"><section><p class="eyebrow">股票时序分析</p><h1>先看行情，再做判断</h1><p class="hint">查询已有的A股历史日线，按日期查看未复权价格与技术指标。</p><MarketOverview/><div class="market-panel"><div class="section-head"><h2>搜索股票</h2><span>A 股日线 · 五个交易日预测</span></div><label class="search-label" for="stock-query">代码或名称</label><el-input id="stock-query" v-model="query" clearable placeholder="例如 SH600030" @input="queueSearch" @clear="queueSearch" @keyup.enter="search"/><PageState v-if="searchError" kind="error" :message="'股票搜索失败。'+searchError" action-label="重试搜索" @action="search"/><PageState v-else-if="searching" kind="loading" message="正在搜索…"/><div v-else-if="results.length" class="result-list"><article v-for="item in results" :key="item.instrumentId" class="result-row"><div><strong>{{item.displayName}}</strong><span>{{item.ticker}} · {{item.displayNameVerified?'名称已核验':'名称待核验'}}</span><small>{{quoteAvailability(item.summary)}}<template v-if="item.summary.lastTradeDate"> · {{item.summary.lastTradeDate}}</template></small><small>{{catalog.reason(item.instrumentId,item.summary)}}</small></div><div class="row-actions"><router-link :to="stockRoute('/market/'+item.instrumentId,route.fullPath)">查看分析</router-link><router-link v-if="catalog.supports(item.instrumentId)&&item.summary.state==='AVAILABLE'" :to="stockRoute('/market/'+item.instrumentId+'/predict',route.fullPath)">发起预测</router-link><el-button type="primary" plain :loading="busyId===item.instrumentId" :disabled="!!busyId||watchlist.items.some(x=>x.instrumentId===item.instrumentId)" @click="add(item.instrumentId)">{{watchlist.items.some(x=>x.instrumentId===item.instrumentId)?'已在自选':'加入自选'}}</el-button></div></article></div><PageState v-else kind="empty" message="没有找到匹配的股票，可换一个名称或代码。" :action-label="query?'清空搜索':undefined" @action="clearSearch"/></div><div class="market-panel"><div class="section-head"><h2>我的自选股</h2><router-link to="/watchlist">查看全部</router-link></div><PageState v-if="listError" kind="error" :message="'自选股操作未完成。'+listError" action-label="重新读取自选股" @action="loadWatchlist"/><WatchlistCards :items="watchlist.items.slice(0,5)" :return-to="route.fullPath" :list-loading="watchlist.loading" :list-loaded="!listError" :summaries="quotes" :market-error="marketError" :busy-id="busyId" @remove="remove"/></div><RecentPredictions/><RecentMessages/></section><aside class="market-panel guide"><p class="eyebrow">阅读提示</p><h2>数据说明</h2><p>图表标注来源、行情截止日和更新状态。近期价格不代表已经更新到今天。</p><p>MA、MACD、RSI按完整历史版本计算；区间切换不会重新播种指标。</p><p>当前价格为未复权口径，历史跳变可能受到公司行为影响。</p><router-link to="/diagnostics">查看工程诊断</router-link></aside></div></main></template>
<style scoped>.market-page{max-width:1230px;margin:auto;padding:36px 24px 80px}.market-layout{display:grid;grid-template-columns:minmax(0,1fr) 280px;gap:24px}.market-page h1{font-size:34px;margin:0 0 8px}.market-panel{background:#fff;border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px;box-shadow:0 8px 28px rgba(35,60,110,.04)}.section-head{display:flex;justify-content:space-between;align-items:center;gap:12px}.section-head h2{font-size:20px;margin:0 0 16px}.section-head span{font-size:13px;color:var(--muted)}.search-label{display:block;font-weight:600;margin:4px 0 8px}.result-list{margin-top:18px}.result-row{display:flex;align-items:center;justify-content:space-between;gap:18px;border-top:1px solid var(--border);padding:16px 0}.result-row strong,.result-row span,.result-row small{display:block}.result-row span,.result-row small{color:var(--muted)}.row-actions{display:flex;align-items:center;gap:12px;white-space:nowrap;flex-wrap:wrap}.guide{align-self:start;margin-top:72px;color:var(--muted)}.guide h2{color:var(--ink)}.guide p{border-bottom:1px solid var(--border);padding-bottom:12px}.inline-warning{color:#a0481b}.empty-note{color:var(--muted);padding:16px}@media(max-width:900px){.market-layout{grid-template-columns:1fr}.guide{margin-top:0}}@media(max-width:620px){.market-page{padding:24px 16px}.result-row{align-items:flex-start;flex-direction:column}.row-actions{flex-wrap:wrap}.market-panel{padding:18px}}</style>
