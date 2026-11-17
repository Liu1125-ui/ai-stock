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
const watchlist=useWatchlistStore(),query=ref(searchQuery(route.query.q)),results=ref<Instrument[]>([]),quotes=ref<Record<string,Summary>>({}),searchError=ref(''),marketError=ref(''),listError=ref(''),searching=ref(false),listLoaded=ref(false),busyId=ref('')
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
async function loadWatchlist(){listError.value='';marketError.value='';try{await watchlist.load(1)}catch(e){listError.value=(e as Error).message;return}listLoaded.value=true;if(!watchlist.items.length){quotes.value={};return}try{const data=await summaries(watchlist.items.map(x=>x.instrumentId));quotes.value=Object.fromEntries(data.map(x=>[x.instrumentId,x]))}catch{marketError.value='行情暂不可用'}}
async function add(id:string){busyId.value=id;listError.value='';try{await watchlist.add(id);await loadWatchlist()}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
async function remove(id:string){busyId.value=id;listError.value='';try{await watchlist.remove(id);delete quotes.value[id]}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
onMounted(()=>{
 const path=route.fullPath
 void Promise.all([loadSearch(query.value),loadWatchlist()]).then(()=>restoreListScroll(path))
});onUnmounted(()=>{clearTimeout(timer);sequence++})
</script>
<template>
  <main class="market-page">
    <h1>行情首页</h1>
    <div class="market-layout">
      <div class="market-main">
        <MarketOverview/>
        <section class="market-panel" aria-labelledby="home-search-heading"><div class="section-head"><h2 id="home-search-heading">搜索股票</h2><span>A 股日线 · 五个交易日预测</span></div><label class="search-label" for="stock-query">代码或名称</label><el-input id="stock-query" v-model="query" clearable placeholder="例如 SH600030" @input="queueSearch" @clear="queueSearch" @keyup.enter="search"/><PageState v-if="searchError" kind="error" :message="'股票搜索失败。'+searchError" action-label="重试搜索" @action="search"/><PageState v-else-if="searching" kind="loading" message="正在搜索…"/><div v-else-if="results.length" class="result-list"><article v-for="item in results" :key="item.instrumentId" class="result-row"><div><strong>{{item.displayName}}</strong><span>{{item.ticker}} · {{item.displayNameVerified?'名称已核验':'名称待核验'}}</span><small>{{quoteAvailability(item.summary)}}<template v-if="item.summary.lastTradeDate"> · {{item.summary.lastTradeDate}}</template></small><small>{{catalog.reason(item.instrumentId,item.summary)}}</small></div><div class="row-actions"><router-link :to="stockRoute('/market/'+item.instrumentId,route.fullPath)">查看分析</router-link><router-link v-if="catalog.supports(item.instrumentId)&&item.summary.state==='AVAILABLE'" :to="stockRoute('/market/'+item.instrumentId+'/predict',route.fullPath)">发起预测</router-link><el-button type="primary" plain :loading="busyId===item.instrumentId" :disabled="!!busyId||watchlist.items.some(x=>x.instrumentId===item.instrumentId)" @click="add(item.instrumentId)">{{watchlist.items.some(x=>x.instrumentId===item.instrumentId)?'已在自选':'加入自选'}}</el-button></div></article></div><PageState v-else kind="empty" message="没有找到匹配的股票，可换一个名称或代码。" :action-label="query?'清空搜索':undefined" @action="clearSearch"/></section>
        <section class="market-panel" aria-labelledby="home-watchlist-heading">
          <div class="section-head">
            <h2 id="home-watchlist-heading">我的自选股</h2>
            <router-link to="/watchlist">查看全部</router-link>
          </div>
          <PageState v-if="listError" kind="error" :message="'自选股操作未完成。'+listError" action-label="重新读取自选股" @action="loadWatchlist"/>
          <p v-if="listLoaded&&!listError&&!watchlist.loading&&!watchlist.items.length" class="empty-note">
            自选股还是空的。搜索股票后可加入自选。<a href="#stock-query">去搜索股票</a>
          </p>
          <WatchlistCards v-else :items="watchlist.items.slice(0,5)" :return-to="route.fullPath" :list-loading="watchlist.loading" :list-loaded="listLoaded&&!listError" :summaries="quotes" :market-error="marketError" :busy-id="busyId" @remove="remove"/>
        </section>
      </div>
      <div class="home-activity" role="group" aria-label="近期动态">
        <RecentPredictions/>
        <RecentMessages/>
      </div>
    </div>
    <details class="market-panel guide">
      <summary>行情数据说明</summary>
      <p>图表标注行情来源、截止日和更新状态。价格采用未复权口径，公司行为可能造成历史价格跳变。</p>
      <p>MA、MACD、RSI 按完整历史版本计算。</p>
      <router-link to="/diagnostics">查看工程诊断</router-link>
    </details>
  </main>
</template>
<style scoped>.market-page{max-width:1230px;margin:auto;padding:36px 24px 80px}.market-layout{display:grid;grid-template-columns:minmax(0,2fr) minmax(270px,1fr);gap:24px}.market-page h1{font-size:30px;margin:0 0 20px}.market-panel{background:#fff;border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px;box-shadow:0 8px 28px rgba(35,60,110,.04)}.section-head{display:flex;justify-content:space-between;align-items:center;gap:12px}.section-head h2{font-size:20px;margin:0 0 16px}.section-head span{font-size:13px;color:var(--muted)}.search-label{display:block;font-weight:600;margin:4px 0 8px}.result-list{margin-top:18px}.result-row{display:flex;align-items:center;justify-content:space-between;gap:18px;border-top:1px solid var(--border);padding:16px 0}.result-row strong,.result-row span,.result-row small{display:block}.result-row span,.result-row small{color:var(--muted)}.row-actions{display:flex;align-items:center;gap:12px;white-space:nowrap;flex-wrap:wrap}.market-main,.home-activity{min-width:0}.home-activity>:first-child{margin-top:0}.guide{color:var(--muted);padding-block:8px}.guide summary{color:var(--ink);cursor:pointer;min-height:44px;align-content:center;font-weight:600}.empty-note{color:var(--muted);margin-bottom:0}.empty-note a{display:inline-flex;align-items:center;min-height:44px;margin-inline-start:8px}@media(max-width:900px){.market-layout{grid-template-columns:minmax(0,1fr)}}@media(max-width:620px){.market-page{padding:24px 16px}.result-row{align-items:flex-start;flex-direction:column}.row-actions{flex-wrap:wrap}.market-panel{padding:18px}}</style>
