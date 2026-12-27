<script setup lang="ts">
import PageState from '../../components/PageState.vue'
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {contextPath,marketFilters,searchQuery,stockRoute} from '../../router/listContext'
import {useListScroll} from '../../router/listScroll'
import MarketScanner from './MarketScanner.vue'
import StockScreen from './StockScreen.vue'
import {searchInstruments,summaries,type Instrument,type Summary} from '../../api/market'
import {prepareViewedDaily} from '../../api/watchlist'
import {useWatchlistStore} from '../../stores/watchlist'
import {provideHomePredictionCatalog,quoteAvailability} from '../../components/market/predictionCatalog'
import MarketOverview from '../../components/market/MarketOverview.vue'
import MarketBreadthPanel from '../../components/market/MarketBreadthPanel.vue'
import WatchlistCards from '../../components/market/WatchlistCards.vue'
import RecentPredictions from '../../components/market/RecentPredictions.vue'
import PredictionExample from '../prediction/PredictionExample.vue'
import CloseReview from '../../components/market/CloseReview.vue'
import RecentMessages from '../messages/RecentMessages.vue'
import PreferenceOnboarding from '../../components/PreferenceOnboarding.vue'
import PinnedAnnouncementBanner from '../announcements/PinnedAnnouncementBanner.vue'
import {homeModeLabel} from '../../api/learning'
import {useAuthStore} from '../../stores/auth'
import {usePreferencesStore} from '../../stores/preferences'
const route=useRoute(),router=useRouter(),restoreListScroll=useListScroll()
const watchlist=useWatchlistStore(),auth=useAuthStore(),prefs=usePreferencesStore(),query=ref(searchQuery(route.query.q)),results=ref<Instrument[]>([]),quotes=ref<Record<string,Summary>>({}),searchError=ref(''),marketError=ref(''),listError=ref(''),searching=ref(false),listLoaded=ref(false),busyId=ref('')
const matches=ref<string[]|null>(null)
watch(results,()=>{matches.value=null})
const filteredResults=computed(()=>results.value.filter(item=>!matches.value||matches.value.includes(item.instrumentId)))
const catalog=provideHomePredictionCatalog()
const homeMode=computed(()=>prefs.value?.homeMode||'BEGINNER')
const mainSections=computed(()=>homeMode.value==='PRO'?['search','overview','breadth']:homeMode.value==='BEGINNER'?['learning','overview','breadth','search']:['overview','breadth','search'])
const activitySections=computed(()=>homeMode.value==='RESEARCH'?['predictions','watchlist','messages']:['watchlist','predictions','messages'])
watch(()=>auth.profile?.userId,id=>{if(id)void prefs.ensure(id).catch(()=>{})},{immediate:true})
watch(()=>catalog.loading.value,(loading,wasLoading)=>{
 if(wasLoading&&!loading&&onlyPredictable.value&&!catalog.failed.value){
  void loadSearch(searchQuery(query.value),true)
 }
})
const initialFilters=marketFilters(route.query.market,route.query.category)
const market=ref(initialFilters.market||''),category=ref(initialFilters.category||'')
const onlyPredictable=ref(false),scanLimited=ref(false)
const filters=()=>marketFilters(market.value,category.value)
const searchParams=(q:string)=>q?{q,...filters()}:filters()
const categoryLabel:Record<string,string>={STOCK:'股票',ETF:'ETF',INDEX:'指数'}
const popupRequested=ref(false),activeIndex=ref(-1),composing=ref(false)
const suggestions=computed(()=>!searching.value&&searchQuery(query.value)?results.value.slice(0,6):[])
const popupOpen=computed(()=>popupRequested.value&&!composing.value&&suggestions.value.length>0)
const optionId=(index:number)=>'stock-suggestion-'+index
let timer:ReturnType<typeof setTimeout>|undefined,sequence=0
let requestedValue:string|null=null
const pendingRoutes=new Set<string>()

const dailyPreparation=ref<{id:string;state:'WAITING'|'FAILED'|'UNCONFIRMED'}|null>(null)
let dailyTimer:ReturnType<typeof setTimeout>|undefined
let preparationTurn=0

function clearDailyPreparation(){
 clearTimeout(dailyTimer)
 preparationTurn++
 dailyPreparation.value=null
}

function exactMissingDaily(items:Instrument[],value:string){
 if(!value)return
 const key=value.toUpperCase()
 const exact=items.filter(item=>[item.instrumentId,item.code,item.displayName].some(field=>field?.toUpperCase()===key))
 const item=exact.length===1?exact[0]:undefined
 if(item&&/^(SH|SZ)[0-9]{6}$/.test(item.instrumentId)&&item.category==='STOCK'&&
   item.listingStatus==='ACTIVE'&&item.displayNameVerified&&item.summary.state==='NO_DATA')return item
}

function pollPublishedDaily(id:string,turn:number,remaining=15){
 dailyTimer=setTimeout(async()=>{
  if(turn!==preparationTurn)return
  try{
   const updated=(await summaries([id])).find(quote=>quote.instrumentId===id&&quote.state==='AVAILABLE'&&quote.lastTradeDate)
   if(turn!==preparationTurn)return
   if(updated){
    results.value=results.value.map(item=>item.instrumentId===id?{...item,summary:updated}:item)
    dailyPreparation.value=null
    return
   }
  }catch{
   if(turn!==preparationTurn)return
  }
  if(remaining>1)pollPublishedDaily(id,turn,remaining-1)
  else dailyPreparation.value={id,state:'UNCONFIRMED'}
 },4000)
}

async function prepareSearchDaily(item:Instrument){
 const id=item.instrumentId
 clearDailyPreparation()
 const turn=preparationTurn
 dailyPreparation.value={id,state:'WAITING'}
 try{
  const {state}=await prepareViewedDaily(id)
  if(turn!==preparationTurn)return
  if(state==='PREPARING'||state==='RETRYING'||state==='COMPLETED'){
   pollPublishedDaily(id,turn)
  }else{
   dailyPreparation.value={id,state:'FAILED'}
  }
 }catch{
  if(turn===preparationTurn)dailyPreparation.value={id,state:'UNCONFIRMED'}
 }
}

function capability(item:Instrument){
 if(item.instrumentId.startsWith("HK"))return catalog.canSubmit(item.instrumentId,item.summary)?"可预测":"等待补齐港股日线或交易日历"
 if(item.forecastCapability==='UNAVAILABLE')return '暂无已发布模型'
 if(catalog.loading.value)return '正在确认能否预测'
 if(catalog.failed.value)return '暂无法确认'
 if(catalog.canSubmit(item.instrumentId,item.summary))return '可预测'
 if(item.summary.state==='NO_DATA'&&dailyPreparation.value?.id===item.instrumentId&&dailyPreparation.value.state==='WAITING')return '日线准备中'
 return catalog.supports(item.instrumentId)?'日线未就绪':'暂无已发布模型'
}
function resultDailyLabel(item:Instrument){
 if(item.instrumentId.startsWith('HK')&&item.summary.state==='NO_DATA'&&item.instrumentId!=='HK00700')
  return watchlist.items.some(w=>w.instrumentId===item.instrumentId)?'已加入自选 · 等待富途日线，稍后刷新':'加入自选后自动获取历史日线'
 if(item.instrumentId==='HK00700'&&item.summary.state!=='AVAILABLE')return '盘中报价试点 · 可查看连接状态'
 if(dailyPreparation.value?.id===item.instrumentId&&item.summary.state==='NO_DATA'){
  if(dailyPreparation.value.state==='WAITING')return '日线准备中，发布后将自动显示'
  if(dailyPreparation.value.state==='FAILED')return '暂未获取到日线，可刷新行情状态'
  return '尚未确认日线已发布，可刷新行情状态'
 }
 return quoteAvailability(item.summary)
}
async function loadSearch(value:string,force=false){
 const key=contextPath({path:'/',query:{...searchParams(value),...(onlyPredictable.value?{predictable:'1'}:{})}})
 if(!force&&key===requestedValue)return
 clearDailyPreparation()
 requestedValue=key
 const turn=++sequence
 searching.value=true
 searchError.value=''
 scanLimited.value=false
 try{
  const selectedFilters=filters()
  if(onlyPredictable.value){
   // Scan beyond page 1 (bounded at 10 pages / 500 items) and filter by live submit eligibility.
   const collected:Instrument[]=[]
   const maxPages=10,pageSize=50
   for(let p=1;p<=maxPages;p++){
    const res=await searchInstruments(value,p,pageSize,selectedFilters)
    if(turn!==sequence)return
    collected.push(...res.items)
    if(!res.items.length||p*pageSize>=res.total){scanLimited.value=false;break}
    if(p===maxPages)scanLimited.value=true
   }
   if(turn===sequence){
    results.value=collected.filter(item=>catalog.canSubmit(item.instrumentId,item.summary))
   }
  }else{
   const page=await (Object.keys(selectedFilters).length?searchInstruments(value,1,20,selectedFilters):searchInstruments(value))
   if(turn===sequence){
    results.value=page.items
    const item=exactMissingDaily(page.items,value)
    if(item)void prepareSearchDaily(item)
   }
  }
 }catch(e){
  if(turn===sequence){results.value=[];searchError.value=(e as Error).message||'请稍后重试'}
 }finally{if(turn===sequence)searching.value=false}
}
function showAllResults(){
 onlyPredictable.value=false
 void loadSearch(searchQuery(query.value),true)
}
function invalidateSearch(){
 clearDailyPreparation()
 clearTimeout(timer)
 sequence++
 requestedValue=null
 results.value=[]
 searchError.value=''
 searching.value=true
 activeIndex.value=-1
}
function closeSuggestions(){popupRequested.value=false;activeIndex.value=-1}
function search(force=false){
 clearTimeout(timer)
 if(composing.value)return
 const value=searchQuery(query.value)
 const params=searchParams(value)
 const key=contextPath({path:'/',query:params})
 const routeFilters=marketFilters(route.query.market,route.query.category)
 if((value!==searchQuery(route.query.q)||market.value!==(routeFilters.market||'')||category.value!==(routeFilters.category||''))&&!pendingRoutes.has(key)){
  pendingRoutes.add(key)
  void router.replace({path:'/',query:params}).finally(()=>pendingRoutes.delete(key))
 }
 void loadSearch(value,force)
}
watch(()=>[route.query.q,route.query.market,route.query.category],([q,nextMarket,nextCategory])=>{
 const value=searchQuery(q)
 const selected=marketFilters(nextMarket,nextCategory)
 const key=contextPath({path:'/',query:value?{q:value,...selected}:selected})
 if(pendingRoutes.has(key))return
 if(value!==query.value||market.value!==(selected.market||'')||category.value!==(selected.category||'')){
  query.value=value;market.value=selected.market||'';category.value=selected.category||''
  invalidateSearch();closeSuggestions()
 }
 void loadSearch(value)
})
function changeFilters(){invalidateSearch();closeSuggestions();search()}
function clearSearch(){query.value='';invalidateSearch();closeSuggestions();search()}
function queueSearch(){
 if(composing.value)return
 invalidateSearch()
 popupRequested.value=true
 timer=setTimeout(()=>search(),250)
}
function startComposition(){composing.value=true;invalidateSearch();closeSuggestions()}
function endComposition(event:CompositionEvent){
 composing.value=false
 query.value=(event.target as HTMLInputElement).value
 queueSearch()
}
function openSuggestion(item:Instrument){
 if(!popupOpen.value||!suggestions.value.includes(item))return
 closeSuggestions()
 const from=contextPath({path:'/',query:searchParams(searchQuery(query.value))})
 void router.push(stockRoute('/market/'+item.instrumentId,from))
}
function searchKey(event:KeyboardEvent){
 if(composing.value||event.isComposing||event.keyCode===229)return
 if(event.key==='Escape'){
  if(popupRequested.value){event.preventDefault();closeSuggestions()}
  return
 }
 if(event.key==='Enter'){
  event.preventDefault()
  const selected=popupOpen.value?suggestions.value[activeIndex.value]:undefined
  if(selected)openSuggestion(selected)
  else{closeSuggestions();search()}
  return
 }
 if((event.key!=='ArrowDown'&&event.key!=='ArrowUp')||!suggestions.value.length)return
 event.preventDefault()
 popupRequested.value=true
 const last=suggestions.value.length-1
 activeIndex.value=event.key==='ArrowDown'
  ?(activeIndex.value>=last?0:activeIndex.value+1)
  :(activeIndex.value<=0?last:activeIndex.value-1)
 void nextTick(()=>document.getElementById(optionId(activeIndex.value))?.scrollIntoView?.({block:'nearest'}))
}
function marketName(id:string){return id.startsWith('SH')?'沪市':id.startsWith('SZ')?'深市':id.startsWith('HK')?'港股':id.slice(0,2)}
async function loadWatchlist(){listError.value='';marketError.value='';try{await watchlist.load(1)}catch(e){listError.value=(e as Error).message;return}listLoaded.value=true;if(!watchlist.items.length){quotes.value={};return}try{const data=await summaries(watchlist.items.map(x=>x.instrumentId));quotes.value=Object.fromEntries(data.map(x=>[x.instrumentId,x]))}catch{marketError.value='行情暂不可用'}}
async function add(id:string){busyId.value=id;listError.value='';try{await watchlist.add(id);await loadWatchlist()}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
async function remove(id:string){busyId.value=id;listError.value='';try{await watchlist.remove(id);delete quotes.value[id]}catch(e){listError.value=(e as Error).message}finally{busyId.value=''}}
let scannerScrollTimer:ReturnType<typeof setTimeout>|undefined
function scrollToScanner(){
 if(route.hash!=='#scanner')return
 clearTimeout(scannerScrollTimer)
 scannerScrollTimer=setTimeout(()=>{
  const target=document.getElementById('scanner')
  if(!target)return
  const reduced=typeof window.matchMedia==='function'&&window.matchMedia('(prefers-reduced-motion: reduce)').matches
  target.scrollIntoView?.({behavior:reduced?'auto':'smooth',block:'start'})
 },60)
}
watch(()=>route.hash,scrollToScanner)
onMounted(()=>{
 const path=route.fullPath
 void Promise.all([loadSearch(query.value),loadWatchlist()]).then(()=>{restoreListScroll(path);scrollToScanner()})
});onUnmounted(()=>{clearTimeout(timer);clearTimeout(scannerScrollTimer);clearDailyPreparation();sequence++})
</script>
<template>
  <main class="market-page">
    <div class="home-head">
      <div class="home-title">
        <h1>行情首页</h1>
        <nav aria-label="首页快速定位"><a href="#stock-query">搜索证券</a><a href="#home-watchlist-heading">我的自选股</a></nav>
      </div>
      <section v-if="prefs.value" class="home-mode-hint" data-test="home-mode-hint" aria-label="当前首页优先设置">
        <span>当前首页优先：<strong>{{ homeModeLabel(homeMode) }}</strong></span>
        <router-link to="/profile">修改偏好</router-link>
      </section>
    </div>
    <PinnedAnnouncementBanner/>
    <PreferenceOnboarding/>
    <div class="market-layout" :data-home-mode="homeMode">
      <div class="market-main">
        <section v-if="mainSections.includes('learning')" class="market-panel home-learning" :class="{'main-leading': mainSections[0]==='learning'}" :style="{order: mainSections.indexOf('learning')}" data-test="home-learning-entry" aria-labelledby="home-learning-heading">
          <div class="section-head"><h2 id="home-learning-heading">学习中心</h2><router-link to="/learn">进入学习中心</router-link></div>
          <p>新手优先：先理解指标、行情与模拟规则，再开始搜索与练习。</p>
          <ul>
            <li>搜索知识条目并收藏常用概念</li>
            <li>用知识测验检查理解，错题可复查解析</li>
            <li>完成风险自测可调整学习推荐（仅影响学习内容）</li>
          </ul>
          <router-link class="learning-action" to="/learn">开始学习</router-link>
        </section>
        <MarketOverview v-if="mainSections.includes('overview')" :style="{order: mainSections.indexOf('overview')}"/>
        <MarketBreadthPanel v-if="mainSections.includes('breadth')" :style="{order: mainSections.indexOf('breadth')}"/>
        <section v-if="mainSections.includes('search')" class="market-panel" :class="{'main-leading': mainSections[0]==='search'}" :style="{order: mainSections.indexOf('search')}" aria-labelledby="home-search-heading"><MarketScanner :saved="watchlist.items.map(i=>i.instrumentId)" :busy="!!busyId||watchlist.loading" :ready="!catalog.loading.value&&!catalog.failed.value" :predictable="id=>catalog.supports(id)" @add="add"/><div class="section-head"><h2 id="home-search-heading">搜索证券</h2><span>股票、ETF 与指数</span></div><label class="search-label" for="stock-query">代码或名称</label><div class="catalogue-filters"><label>市场 <select v-model="market" @change="changeFilters"><option value="">全部市场</option><option value="SH">沪市</option><option value="SZ">深市</option><option value="HK">港股</option></select></label><label>品类 <select v-model="category" @change="changeFilters"><option value="">全部品类</option><option value="STOCK">股票</option><option value="ETF">ETF</option><option value="INDEX">指数</option></select></label><label class="predictable-toggle"><input v-model="onlyPredictable" type="checkbox" data-test="only-predictable" @change="changeFilters"/> 只看可预测</label></div><div class="search-controls">
          <div class="search-field">
            <input id="stock-query" v-model="query" type="text" placeholder="例如 茅台或 600519"
              role="combobox" aria-autocomplete="list" autocomplete="off" :aria-expanded="popupOpen"
              :aria-controls="popupOpen?'stock-suggestions':undefined"
              :aria-activedescendant="popupOpen&&activeIndex>=0?optionId(activeIndex):undefined"
              @input="queueSearch" @focus="popupRequested=true" @blur="closeSuggestions"
              @compositionstart="startComposition" @compositionend="endComposition" @keydown="searchKey"/>
            <ul v-if="popupOpen" id="stock-suggestions" class="stock-suggestions" role="listbox" aria-label="股票联想">
              <li v-for="(item,index) in suggestions" :key="item.instrumentId" role="presentation">
                <button :id="optionId(index)" type="button" role="option" tabindex="-1"
                  :aria-selected="index===activeIndex" @mousedown.prevent @click="openSuggestion(item)">
                  <strong>{{item.displayName}}</strong><span> · {{item.instrumentId.slice(2)}} · {{marketName(item.instrumentId)}}<template v-if="item.category"> · {{categoryLabel[item.category]}}</template></span>
                </button>
              </li>
            </ul>
          </div>
          <button v-if="query" type="button" class="search-action" @click="clearSearch">清空</button>
          <button type="button" class="search-action" @click="closeSuggestions();search()">搜索</button>
          <PredictionExample button-label="看一个五日预测示例" compact />
        </div>
        <p v-if="onlyPredictable&&catalog.failed.value" class="predictable-note" role="alert">模型列表读取失败，暂无法确认可预测范围。<button type="button" class="retry-models" @click="catalog.reload();loadSearch(searchQuery(query),true)">重试</button></p>
        <p v-else-if="onlyPredictable&&scanLimited" class="predictable-note" role="status">已扫描前 500 条匹配记录并按当前提交资格筛选；如需更精准结果请输入股票名称或代码。</p>
        <PageState v-if="searchError" kind="error" :message="'股票搜索暂不可用。'+searchError" action-label="重试搜索" @action="search(true)"/><PageState v-else-if="searching" kind="loading" message="正在搜索…"/><div v-else-if="results.length && (homeMode!=='PRO' || searchQuery(query)||market||category||onlyPredictable)" class="result-list"><StockScreen :items="results" @filter="matches=$event"/><article v-for="item in filteredResults" :key="item.instrumentId" class="result-row"><div><strong>{{item.displayName}} <em class="capability" :data-state="capability(item)">{{capability(item)}}</em></strong><button type="button" class="retry-models" v-if="capability(item)==='暂无法确认'" @click="catalog.reload()">重试</button><span>{{item.code||item.ticker}}<template v-if="item.category"> · {{marketName(item.instrumentId)}} · {{categoryLabel[item.category]}}</template></span><small aria-live="polite">{{resultDailyLabel(item)}}<template v-if="item.summary.lastTradeDate"> · {{item.summary.lastTradeDate}}</template></small><small v-if="capability(item)==='暂无法确认'">模型列表加载失败，仍可查看行情。</small><small v-else-if="capability(item)==='日线准备中'">请等待行情发布，页面将自动更新。</small><small v-else-if="!catalog.loading.value||item.forecastCapability==='UNAVAILABLE'">{{item.forecastCapability==="UNAVAILABLE"?item.forecastReason:catalog.reason(item.instrumentId,item.summary)}}<template v-if="capability(item)==='暂无已发布模型'"> · {{item.summary.state==='AVAILABLE'?'可直接查看日线':'进入分析页查看数据状态'}}</template></small></div><div class="row-actions"><button v-if="dailyPreparation?.id===item.instrumentId&&dailyPreparation.state!=='WAITING'" type="button" class="search-action" @click="search(true)">刷新行情状态</button><router-link :to="stockRoute('/market/'+item.instrumentId,route.fullPath)">{{item.instrumentId==='HK00700'?'查看盘中报价':item.summary.state==='AVAILABLE'?'查看日线':'查看分析'}}</router-link><router-link v-if="capability(item)==='可预测'" :to="stockRoute('/market/'+item.instrumentId+'/predict',route.fullPath)">发起预测</router-link><el-button v-if="item.instrumentId.startsWith('HK')||item.forecastCapability!=='UNAVAILABLE'" type="primary" plain :loading="busyId===item.instrumentId" :disabled="!!busyId||watchlist.items.some(x=>x.instrumentId===item.instrumentId)" @click="add(item.instrumentId)">{{watchlist.items.some(x=>x.instrumentId===item.instrumentId)?'已在自选':'加入自选'}}</el-button></div></article></div><p v-else-if="homeMode==='PRO'&&!searchQuery(query)&&!market&&!category&&!onlyPredictable" class="search-idle">输入证券代码或名称开始搜索；也可使用上方“沪深全市场条件选股”。</p><PageState v-else-if="onlyPredictable" kind="empty" message="当前筛选下没有可立即发起五日预测的股票（已区分暂无已发布模型、日线未就绪与暂无法确认）。" action-label="查看全部结果" @action="showAllResults"/><PageState v-else kind="empty" message="没有找到匹配的证券，可换一个名称或代码。" :action-label="query?'清空搜索':undefined" @action="clearSearch"/></section>
      </div>
      <div class="home-activity" role="group" aria-label="近期动态">
        <section v-if="activitySections.includes('watchlist')" class="market-panel home-watchlist" :style="{order: activitySections.indexOf('watchlist')}" aria-labelledby="home-watchlist-heading">
          <div class="section-head">
            <h2 id="home-watchlist-heading">我的自选股</h2>
            <router-link to="/watchlist">查看全部</router-link>
          </div>
          <PageState v-if="listError" kind="error" :message="'自选股操作未完成。'+listError" action-label="重新读取自选股" @action="loadWatchlist"/>
          <p v-if="listLoaded&&!listError&&!watchlist.loading&&!watchlist.items.length" class="empty-note">
            自选股还是空的。搜索股票后可加入自选。<a href="#stock-query">去搜索股票</a>
          </p>
          <WatchlistCards v-else :items="watchlist.items.slice(0,12)" :return-to="route.fullPath" :list-loading="watchlist.loading" :list-loaded="listLoaded&&!listError" :summaries="quotes" :market-error="marketError" :busy-id="busyId" @remove="remove"/>
        <CloseReview v-if="listLoaded&&!listError&&!marketError&&!watchlist.loading" :quotes="watchlist.items.map(i=>quotes[i.instrumentId]).filter((q):q is Summary=>!!q)"/>
        </section>
        <RecentPredictions v-if="activitySections.includes('predictions')" :style="{order: activitySections.indexOf('predictions')}"/>
        <RecentMessages v-if="activitySections.includes('messages')" :style="{order: activitySections.indexOf('messages')}"/>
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
<style scoped>
.result-row strong:has(+ .retry-models){display:inline}
.retry-models{color:var(--accent);background:transparent;border:0;padding:6px 8px;cursor:pointer;font:inherit;text-decoration:underline}
.capability{display:inline-block;line-height:1.7;font-family:inherit;font-style:normal;font-size:13px;vertical-align:middle;margin-left:6px;padding:1px 8px;border-radius:6px;background:var(--canvas);color:var(--muted)}
.capability[data-state="可预测"]{color:var(--accent);background:color-mix(in srgb,var(--accent) 11%,var(--surface))}
.capability[data-state="日线准备中"]{color:light-dark(#875310,#ffcf89);background:light-dark(#fff2dd,#42331d)}

.home-watchlist{min-width:0}
.home-watchlist :deep(.watch-cards){grid-template-columns:minmax(0,1fr)}
.home-watchlist :deep(.watch-card > *){min-width:0}
.market-page{max-width:1360px;margin:auto;padding:36px 24px 80px}.market-layout{display:grid;grid-template-columns:minmax(0,1.35fr) minmax(400px,.95fr);gap:24px}.market-page h1{font-size:30px;margin:0 0 20px}.market-panel{background:light-dark(#fff,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px;box-shadow:0 8px 28px rgba(35,60,110,.04)}.section-head{display:flex;justify-content:space-between;align-items:center;gap:12px}.section-head h2{font-size:20px;margin:0 0 16px}.section-head span{font-size:13px;color:var(--muted)}.search-label{display:block;font-weight:600;margin:4px 0 8px}.result-list{margin-top:18px}.result-row{display:flex;align-items:center;justify-content:space-between;gap:18px;border-top:1px solid var(--border);padding:16px 0}.result-row strong,.result-row span,.result-row small{display:block}.result-row span,.result-row small{color:var(--muted)}.row-actions{display:flex;align-items:center;gap:12px;white-space:nowrap;flex-wrap:wrap}.market-main,.home-activity{min-width:0}.home-activity>:first-child{margin-top:0}.guide{color:var(--muted);padding-block:8px}.guide summary{color:var(--ink);cursor:pointer;min-height:44px;align-content:center;font-weight:600}.empty-note{color:var(--muted);margin-bottom:0}.empty-note a{display:inline-flex;align-items:center;min-height:44px;margin-inline-start:8px}@media(max-width:900px){.market-layout{grid-template-columns:minmax(0,1fr)}}@media(max-width:620px){.market-page{padding:24px 16px}.result-row{align-items:flex-start;flex-direction:column}.row-actions{flex-wrap:wrap}.market-panel{padding:18px}}
.home-title,.home-title nav{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.home-title{justify-content:space-between;margin-bottom:18px}
.home-title h1{margin:0;font-size:26px}
.home-title a{font-size:14px;padding:9px 4px}
.home-title a:hover{text-decoration:underline}
.market-page{padding-top:18px;max-width:1360px;font-variant-numeric:tabular-nums}
.market-layout{gap:20px;align-items:start}
.home-activity{display:grid;grid-template-columns:minmax(0,1fr);gap:18px}
.home-activity>section,.market-main :deep(.index-overview),.market-main>.market-panel{
 margin:0;padding:20px;border:1px solid var(--border);border-radius:16px;
 background:var(--surface);box-shadow:0 4px 16px rgb(24 45 80 / 4%)
}
.market-main>.market-panel{margin-top:18px}
.market-main :deep(.index-overview){display:flex;flex-wrap:wrap;align-items:baseline;gap:12px;justify-content:space-between}
.market-main :deep(.index-grid){flex:1 0 100%;min-width:0}
.market-main :deep(.overview-status){margin:0;font-size:13px;color:var(--muted)}
.market-main :deep(.index-card){background:linear-gradient(120deg,color-mix(in srgb,var(--accent) 8%,var(--surface)),var(--surface));padding:14px 16px}
.market-layout :deep(h2){font-size:18px;line-height:1.5;margin:0}
.market-layout :deep(h2)::before{content:"";display:inline-block;width:4px;height:16px;margin-right:9px;border-radius:4px;background:var(--accent);vertical-align:-1px}
.section-head{margin-bottom:14px;flex-wrap:wrap}
.search-label{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%)}
.catalogue-filters{font-size:14px;color:var(--muted)}
.search-controls>button{background:var(--action-bg,var(--accent));color:white;border:0;border-radius:10px;padding-inline:20px;font-weight:600}
.search-controls>button:hover{filter:brightness(.92)}
#stock-query{border-radius:10px;background:var(--canvas);scroll-margin-top:90px}
#home-watchlist-heading{scroll-margin-top:90px}
.home-watchlist :deep(.watch-card){border:0;border-top:1px solid var(--border);border-radius:0;padding:9px 0}
.home-watchlist :deep(.watch-card:first-child){border-top:0;padding-top:2px}
.home-watchlist :deep(.view-toolbar){display:none}
@media(max-width:900px){.market-layout{grid-template-columns:minmax(0,1fr)}}
.result-row:hover{background:var(--canvas)}
.market-page{padding-top:8px}
.home-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;margin-bottom:8px}
.home-title{margin-bottom:0}
.home-title h1{font-size:24px}
.home-mode-hint{padding:2px 10px;margin:0;font-size:12px;border-radius:8px}
.home-mode-hint a{min-height:28px}
@media(max-width:620px){.home-head{align-items:flex-start}.home-mode-hint{width:100%}}
@media(min-width:901px){
 .market-layout[data-home-mode="PRO"] .market-main{gap:12px}
 .market-layout[data-home-mode="PRO"] .market-main>.market-panel{margin-top:0}
 .market-layout[data-home-mode="PRO"] .market-main>.main-leading{padding:10px 16px}
 .market-layout[data-home-mode="PRO"] .market-main>.main-leading>.section-head{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);margin:-1px;padding:0;border:0}
 .market-layout[data-home-mode="PRO"] .market-main>.main-leading .catalogue-filters{margin-bottom:6px}
 .market-layout[data-home-mode="PRO"] .market-main>.main-leading .search-idle{margin:6px 0 0}
 .market-layout[data-home-mode="PRO"] .market-main>.market-panel.breadth{padding:12px 18px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.breadth-head h2){font-size:16px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.breadth-head button){min-height:30px;padding:2px 10px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.breadth-compact){margin:0 0 4px;font-size:12px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.counts){margin:6px 0}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.count){padding:6px 8px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.count strong){font-size:1.25rem;line-height:1.25}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.temperature-bar){margin:2px 0 8px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-overview){padding:10px 16px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-overview h2){font-size:16px;margin-bottom:0}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-overview .overview-status){margin-bottom:4px;font-size:12px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-grid){gap:10px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-card){padding:6px 12px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-card h3){font-size:13px;margin-bottom:1px}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-card .points){font-size:21px;line-height:1.25}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-card .change){margin:1px 0}
 .market-layout[data-home-mode="PRO"] .market-main :deep(.index-card .meta){line-height:1.3}
}
.search-idle{margin:12px 0 0;color:var(--muted);font-size:13px}
@media(max-width:600px){
 .home-activity>section,.market-main :deep(.index-overview),.market-main>.market-panel{padding:14px}
 .home-title h1{font-size:22px}
 .home-title nav{gap:6px}
 .search-controls>button{padding-inline:12px}
}
</style>
<style scoped>

.catalogue-filters{display:flex;flex-wrap:wrap;gap:8px 16px;margin:0 0 12px}.catalogue-filters select{min-height:36px;margin-left:4px;padding:4px 8px;border:1px solid var(--border);border-radius:6px;background:light-dark(white,#172231);color:inherit;font:inherit}
.search-controls{display:flex;flex-wrap:wrap;gap:8px;align-items:flex-start}
.search-field{position:relative;flex:1 1 220px;min-width:200px}
.search-field input,.search-action{box-sizing:border-box;min-height:44px;border:1px solid var(--border);border-radius:8px;background:light-dark(#fff,#172231);color:var(--ink);font:inherit;padding:8px 12px}
.search-field input{width:100%}
.search-action{cursor:pointer;white-space:nowrap}
.search-field input:focus-visible,.search-action:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.stock-suggestions{position:absolute;inset-inline:0;top:calc(100% + 4px);z-index:5;margin:0;padding:4px;list-style:none;border:1px solid var(--border);border-radius:8px;background:light-dark(#fff,#172231);box-shadow:0 6px 16px rgba(35,60,110,.14);max-height:min(19rem,45vh);overflow:auto}
.stock-suggestions button{display:block;width:100%;min-height:44px;border:0;border-radius:5px;background:transparent;color:var(--ink);font:inherit;text-align:left;padding:8px;overflow-wrap:anywhere;cursor:pointer}
.stock-suggestions button:hover,.stock-suggestions button[aria-selected=true]{background:light-dark(#edf3fe,#22334b);color:light-dark(#2148ae,#a8cfff)}
.stock-suggestions span{font-size:.875rem}
@media(max-width:480px){.search-field input,.search-action{padding-inline:8px}}
</style>

<style scoped>
.market-main{display:flex;flex-direction:column;min-width:0}
.market-main>.market-panel.main-leading{margin-top:0}
.home-mode-hint{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap;border:1px solid var(--border);border-radius:10px;padding:8px 14px;margin:0 0 14px;background:var(--surface);font-size:14px;color:var(--muted)}
.home-mode-hint strong{color:var(--ink)}
.home-mode-hint a{display:inline-flex;align-items:center;min-height:40px;font-weight:600}
.home-learning p{font-size:14px;line-height:1.7;color:var(--muted);margin:0 0 8px;overflow-wrap:anywhere}
.home-learning ul{margin:0 0 10px;padding-inline-start:20px;font-size:14px;line-height:1.8;color:var(--ink)}
.home-learning .section-head a{font-size:14px;font-weight:600;display:inline-flex;align-items:center;min-height:40px}
.learning-action{display:inline-flex;align-items:center;min-height:44px;padding:6px 14px;border-radius:8px;background:var(--action-bg,var(--accent));color:#fff;font-weight:600;font-size:14px}
@media(max-width:620px){.home-mode-hint{padding:8px 12px}}
</style>
