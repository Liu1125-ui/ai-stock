<script setup lang="ts">
import {dailyReview} from './dailyReview'
import PageState from '../../components/PageState.vue'
import {onMounted,onBeforeUnmount,watch,ref,computed} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {analysisReturn,contextPath,listReturn,stockRoute} from '../../router/listContext'
import {daily,instrument,type DailyResponse,type Instrument} from '../../api/market'
import {prepareViewedDaily} from '../../api/watchlist'
import {useWatchlistStore} from '../../stores/watchlist'
import StockValuationPanel from '../../components/market/StockValuationPanel.vue'
import MarketChart from '../../components/market/MarketChart.vue'
import ChartToolbar,{type ChartPeriod} from '../../components/market/ChartToolbar.vue'
import type {MarketChartSettings} from '../../components/market/chartOptions'
import PilotLiveQuote from '../../components/market/PilotLiveQuote.vue'
import StockContext from './StockContext.vue'
import StockAiAnalysisPanel from './StockAiAnalysisPanel.vue'
import {formatDecimal} from '../../components/market/format'
import {indicatorTexts,type ExplanationStyle} from './indicatorExplanation'
import {useAuthStore} from '../../stores/auth'
import {usePreferencesStore} from '../../stores/preferences'
import {openQuickAlert,openQuickOrder} from '../../components/quickActions'
import {useCompareTray} from '../../stores/compareTray'
const compareTray=useCompareTray()
const route=useRoute(),router=useRouter(),stock=ref<Instrument|null>(null),history=ref<DailyResponse|null>(null),error=ref(''),actionError=ref(''),busy=ref(false),actionBusy=ref(false),watchlist=useWatchlistStore()
const id=computed(()=>String(route.params.id||''))
const aShare=computed(()=>/^(SH|SZ)[0-9]{6}$/.test(id.value))
import {usePredictionCatalog} from '../../components/market/predictionCatalog'
const catalog=usePredictionCatalog()
const eligible=computed(()=>(aShare.value||id.value.startsWith("HK")) && stock.value && stock.value.forecastCapability!=='UNAVAILABLE')
const ready=computed(()=>eligible.value && !busy.value && history.value?.state==='AVAILABLE' && catalog.canSubmit(id.value,stock.value?.summary))
const reason=computed(()=>{
 if(busy.value)return '正在读取行情…'
 if(error.value||!stock.value)return '行情未确认，暂无法判断能否预测'
 if(id.value.startsWith("HK"))return catalog.reason(id.value,stock.value.summary)
 if(!eligible.value)return stock.value.forecastReason||'该标的暂不支持五日预测'
 if(history.value?.state!=='AVAILABLE')return '暂缺已发布日线，等待行情更新'
 if(catalog.loading.value)return '正在确认能否预测'
 if(catalog.failed.value)return '暂无法确认能否预测'
 return catalog.reason(id.value,stock.value.summary)
})
const priceUnit=computed(()=>stock.value?.priceUnit==='HKD'?'港元':stock.value?.priceUnit==='POINTS'?'点':stock.value?.priceUnit==='CNY'?'人民币':'')
const returnList=computed(()=>listReturn(route.query.from))
const analysisContext=computed(()=>{
 const target=analysisReturn(route.fullPath.split('#')[0],id.value)
 return target?contextPath(target):'/market/'+id.value
})
const fullscreen=typeof document!=='undefined'&&document.fullscreenEnabled
async function toggleChart(e:MouseEvent){
 const box=(e.currentTarget as HTMLElement).parentElement
 if(document.fullscreenElement)await document.exitFullscreen()
 else await box?.requestFullscreen()
 window.dispatchEvent(new Event('resize'))
}
const period=computed<ChartPeriod>({
 get(){return route.query.period==='1m'||route.query.period==='6m'||route.query.period==='1y'||route.query.period==='all'?route.query.period:'3m'},
 set(value){
  const query:Record<string,string>={}
  if(value!=='3m')query.period=value
  if(returnList.value)query.from=contextPath(returnList.value)
  void router.replace({path:route.path,query})
 }
})
function changePeriod(value:ChartPeriod){period.value=value}
const chartSettings=ref<Required<Pick<MarketChartSettings,'showMa'|'showVolume'|'showMacd'|'showRsi'|'showMarkPoint'>>&Pick<MarketChartSettings,'showMa60'|'showMaExt'|'showBoll'|'showKdj'>>({showMa:true,showMa60:true,showMaExt:false,showBoll:false,showVolume:true,showMacd:true,showRsi:true,showKdj:false,showMarkPoint:false})
const chartHover=ref<number|null>(null)
watch([history,period],()=>{chartHover.value=null})
const marketStatus=computed(()=>{
 const data=history.value
 if(!data)return ''
 if(data.state==='NO_DATA'&&id.value.startsWith('HK'))return watchlist.items.some(x=>x.instrumentId===id.value)?'等待富途补采日线，可稍后刷新':'加入自选后自动获取历史日线'
 if(data.state==='NO_DATA')return '暂无已发布日线'
 if(!data.bars.length)return '所选期间没有日线'
 if(!data.bars.some(bar=>bar.tradeStatus===1))return '所选期间无有效成交'
 if(data.freshness==='FRESH')return '已核验近期覆盖'
 if(data.freshness==='STALE')return '缺少预期交易日'
 return '已显示可用日线，暂未确认是否覆盖最近交易日'
})
function indicatorValue(value:string|null,places:number,tradeStatus:number){
 return value===null?(tradeStatus===0?'停牌':'样本不足'):formatDecimal(value,places)
}
const auth=useAuthStore(),prefs=usePreferencesStore()
const styleOverride=ref<ExplanationStyle|null>(null)
const activeStyle=computed<ExplanationStyle>(()=>styleOverride.value??prefs.value?.explanationStyle??'PLAIN')
const explanationTexts=computed(()=>indicatorTexts(activeStyle.value))
const latestBar=computed(()=>history.value?.bars.length?history.value.bars[history.value.bars.length-1]:null)
const indicatorRows=computed(()=>{
 const bar=latestBar.value
 if(!bar)return [
  {id:'ma',label:'MA5',value:'—'},
  {id:'macd',label:'MACD',value:'—'},
  {id:'rsi',label:'RSI14',value:'—'},
 ]
 return [
  {id:'ma',label:'MA5',value:indicatorValue(bar.ma5,4,bar.tradeStatus)},
  {id:'macd',label:'MACD',value:indicatorValue(bar.macd,4,bar.tradeStatus)},
  {id:'rsi',label:'RSI14',value:indicatorValue(bar.rsi14,2,bar.tradeStatus)},
 ]
})
const indicatorUnavailable=computed(()=>{
 if(busy.value)return '数据日期：正在读取行情…'
 if(error.value)return '数据日期：暂不可用（行情读取失败）'
 if(!history.value)return '数据日期：暂不可用（暂无行情数据）'
 if(history.value.state==='NO_DATA')return '数据日期：暂不可用（暂无已发布日线）'
 if(!history.value.bars.length)return '数据日期：暂不可用（所选期间没有日线）'
 return ''
})
const explanationOrigin=computed(()=>(route.fullPath.split('#')[0]||route.path)+'#indicator-guide')
function chooseExplanationStyle(style:ExplanationStyle){styleOverride.value=style}
function learningLink(articleId:string){return {path:'/learn',query:{article:articleId,from:explanationOrigin.value}}}
watch(()=>auth.profile?.userId,userId=>{if(userId)void prefs.ensure(userId).catch(()=>{})},{immediate:true})
let sequence=0
function range(){if(period.value==='3m')return {indicators:'ext'};const now=new Date();const to=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(now);const start=new Date(`${to}T00:00:00Z`);const months=period.value==='1m'?1:period.value==='6m'?6:12;start.setUTCMonth(start.getUTCMonth()-months);return {from:start.toISOString().slice(0,10),to,indicators:'ext'}}
const preparationNote=ref('')
let requestedStock=''
let pollTimer:ReturnType<typeof setTimeout>|undefined
let view=0

function resetPreparation(){
 view++
 if(pollTimer!==undefined)clearTimeout(pollTimer)
 pollTimer=undefined
 requestedStock=''
 preparationNote.value=''
}

function pollDaily(target:string, currentView:number, attempts=5){
 pollTimer=setTimeout(async()=>{
  if(id.value!==target||view!==currentView)return
  const currentPeriod=period.value
  const currentLoad=sequence
  try{
   const updated=await daily(target,range())
   if(id.value!==target||view!==currentView)return
   if(sequence===currentLoad&&period.value===currentPeriod&&updated.instrumentId===target&&updated.bars.length){
    history.value=updated
    preparationNote.value=''
    const refreshed=await instrument(target)
    if(sequence===currentLoad&&id.value===target&&view===currentView)stock.value=refreshed
    return
   }
  }catch{
   if(id.value!==target||view!==currentView)return
  }
  if(attempts>1)pollDaily(target,currentView,attempts-1)
  else preparationNote.value='后台任务仍可能在处理，可稍后刷新查看。'
 },4000)
}

async function prepareMissingDaily(info:Instrument,prices:DailyResponse){
 const target=info.instrumentId
 if(!aShare.value||target!==id.value||prices.instrumentId!==target||
   info.listingStatus!=='ACTIVE'||!info.displayNameVerified||
   prices.state!=='NO_DATA'||requestedStock===target)return
 requestedStock=target
 const currentView=view
 try{
  const reply=await prepareViewedDaily(target)
  if(id.value!==target||view!==currentView)return
  if(reply.state==='PREPARING'||reply.state==='RETRYING'||reply.state==='COMPLETED'){
   preparationNote.value='后台正在准备日线，行情发布后页面会自动刷新。'
   pollDaily(target,currentView)
  }else{
   preparationNote.value='暂未补齐日线，可稍后刷新查看。'
  }
 }catch(e){
  if(id.value===target&&view===currentView)preparationNote.value=(e as Error).message||'日线准备暂不可用'
 }
}

async function load(){
 const turn=++sequence
 const target=id.value
 if(stock.value?.instrumentId!==target){stock.value=null;history.value=null}
 busy.value=true
 error.value=''
 try{
  const [info,prices]=await Promise.all([instrument(target),daily(target,range())])
  if(turn===sequence){
   stock.value=info
   history.value=prices
   if(prices.bars.length)preparationNote.value=''
   void prepareMissingDaily(info,prices)
  }
 }catch(e){
  if(turn===sequence){error.value=(e as Error).message;history.value=null}
 }finally{
  if(turn===sequence)busy.value=false
 }
}
async function toggle(){const target=id.value;actionBusy.value=true;actionError.value='';try{if(watchlist.items.some(x=>x.instrumentId===id.value))await watchlist.remove(id.value);else await watchlist.add(id.value)}catch(e){if(id.value===target)actionError.value=(e as Error).message}finally{actionBusy.value=false}}
onMounted(()=>{void load();void watchlist.load(1).catch(()=>{})});watch(id,()=>{actionError.value='';resetPreparation()})
onBeforeUnmount(()=>{sequence++;resetPreparation()})
watch([id,period],()=>void load())
const review=computed(()=>history.value?.state==='AVAILABLE'&&!history.value.missingTradingDates?.length
  ? dailyReview(history.value.bars) : null)
</script>
<template>
  <main class="analysis-page">
    <header class="analysis-head">
      <div>
        <router-link :to="returnList || '/'">{{ returnList?.path==='/watchlist'?'← 返回自选股':'← 返回行情' }}</router-link>
        <h1>{{ stock?.displayName || id }}</h1>
        <p class="stock-meta">{{ stock?.code || id }}<template v-if="priceUnit"> · {{ priceUnit }}</template><template v-if="history?.lastTradeDate"> · 行情截至 {{history.lastTradeDate}}</template></p>
      </div>
      <div class="forecast-status" aria-live="polite">
        <router-link v-if="ready" class="stock-action primary" :to="stockRoute('/market/'+id+'/predict',analysisContext)">发起五日预测</router-link>
        <template v-else>{{reason}}
          <button v-if="eligible && catalog.failed.value && history?.state==='AVAILABLE'" @click="catalog.reload()">重试</button>
        </template>
      </div>
    </header>
    <PageState v-if="actionError" kind="error" :message="'未能确认自选股操作。'+actionError"/>

    <section class="analysis-panel status-panel" aria-labelledby="market-status-heading">
      <h2 id="market-status-heading">行情状态</h2><PilotLiveQuote v-if="id==='HK00700'"/>
      <PageState v-if="busy" kind="loading" message="正在加载已发布行情…"/>
      <PageState v-else-if="error" kind="error" :message="'读取股票资料或日线失败。'+error" action-label="重新读取行情" @action="load"/>
      <template v-else-if="history">
        <dl class="market-meta">
          <div><dt>更新核验</dt><dd>{{ marketStatus }}</dd></div>

          <div><dt>数据来源</dt><dd>{{ history.provider==='akshare-sina'?'新浪行情（AKShare）':history.provider || '暂无' }}</dd></div>
        </dl>
        <p v-if="preparationNote" role="status" class="data-note">{{ preparationNote }}</p>
        <el-button v-if="preparationNote" size="small" @click="load">查看最新日线</el-button>
        <el-alert v-if="history.lastUpdateError" :title="'最近更新未完成。'+history.lastUpdateError" type="warning" :closable="false"/>
      </template>
      <div class="head-actions">
        <router-link v-if="aShare" class="stock-action" :to="{path:'/comparisons',query:{ids:id}}">加入对比</router-link>
        <button v-if="aShare||id==='HK00700'" type="button" class="stock-action" @click="compareTray.toggle(id,stock?.displayName||undefined)">{{ compareTray.has(id)?'移出对比篮':'+ 对比篮' }}</button>
        <router-link v-if="aShare" class="stock-action" :to="stockRoute('/alerts',analysisContext,{instrumentId:id})">设置预警</router-link>
        <button v-if="aShare&&auth.profile" type="button" class="stock-action" @click="openQuickAlert({instrumentId:id,name:stock?.displayName||undefined,close:latestBar?.close??stock?.summary?.close??null,ma20:latestBar?.ma20??null})">快捷预警</button>
        <button v-if="aShare&&auth.profile" type="button" class="stock-action" @click="openQuickOrder({instrumentId:id,name:stock?.displayName||undefined,close:latestBar?.close??stock?.summary?.close??null})">快捷模拟下单</button>
        <el-button v-if="aShare||id.startsWith('HK')" :loading="actionBusy" @click="toggle">{{ watchlist.items.some(x=>x.instrumentId===id)?'移除自选':'加入自选' }}</el-button>

      </div>
    </section>

    <section class="analysis-panel" aria-labelledby="stock-daily-heading">
      <div class="section-head">
        <h2 id="stock-daily-heading" tabindex="-1">日线与技术指标</h2>
      </div>
      <template v-if="!busy&&history">
        <ChartToolbar :period="period" :settings="chartSettings" :bars="history.bars" :instrument-id="history.instrumentId" :active-index="chartHover" :last-trade-date="history.lastTradeDate" :actual-range="history.actualRange" :intraday-note="id==='HK00700'?undefined:'暂无盘中报价'" @update:period="changePeriod" @update:settings="chartSettings=$event"/>
        <section v-if="history.bars.length" class="chart-focus">
<button v-if="fullscreen" @click="toggleChart">切换全屏</button>
<MarketChart :response="history" :settings="chartSettings" @hover="chartHover=$event"/></section>
        <PageState v-else kind="empty" :message="history.state==='NO_DATA'?'暂无已发布日线。':'所选期间没有日线，可切换时间范围。'"/>
      </template>
      <details v-if="review" class="daily-review">
        <summary>量价诊断与价格区间 · {{review.last.date}}</summary>
        <p>MA5 {{review.last.ma5 ?? '—'}} · MA20 {{review.last.ma20 ?? '—'}} · MACD {{review.last.macd ?? '—'}} · RSI14 {{review.last.rsi14 ?? '—'}}</p>
        <p v-if="review.volume!==null">当日成交量为前 5 个成交日均量的 {{review.volume.toFixed(2)}} 倍。</p>
        <p v-else>成交量数据不足或前 5 日均量为零。</p>
        <p>日收益率波动（总体标准差） · 20 日 {{review.short===null?'—':review.short.toFixed(2)+'%'}} · 60 日 {{review.long===null?'—':review.long.toFixed(2)+'%'}}</p>
        <p v-for="(range,index) in review.ranges" :key="index">
          <template v-if="range">{{range.n}} 日区间 {{range.low}} 至 {{range.high}} · {{range.position===null?'区间内无振幅':'收盘价位于区间的 '+range.position.toFixed(1)+'%（低至高）'}}</template>
          <template v-else>{{index===0?20:60}} 日区间数据不足，可尝试扩大时间范围。</template>
        </p>
        <small>仅使用所选期间有成交的未复权日线，除权除息可能影响结果。区间仅描述历史高低点。缺少数据用 — 表示。</small>
      </details>
      <p v-else-if="history?.missingTradingDates?.length" class="hint">日线有缺口，暂不计算量价诊断和价格区间。</p>
      <section id="indicator-guide" class="indicator-panel" aria-label="技术指标说明" data-test="indicator-guide">
        <div class="indicator-head">
          <div>
            <h3>指标通俗解读</h3>
            <p v-if="latestBar" class="data-note" data-test="indicator-date">数据日期：{{ latestBar.date }}</p>
            <p v-else class="data-note" data-test="indicator-date">{{ indicatorUnavailable }}</p>
          </div>
          <div class="style-switch" role="group" aria-label="解读口径">
            <button type="button" data-test="indicator-style-plain" :aria-pressed="activeStyle==='PLAIN'" @click="chooseExplanationStyle('PLAIN')">通俗</button>
            <button type="button" data-test="indicator-style-pro" :aria-pressed="activeStyle==='PRO'" @click="chooseExplanationStyle('PRO')">专业</button>
          </div>
        </div>
        <dl class="indicator-values" data-test="indicator-values">
          <div v-for="row in indicatorRows" :key="row.id">
            <dt>{{ row.label }}</dt>
            <dd :data-test="'indicator-value-'+row.id">{{ row.value }}</dd>
          </div>
        </dl>
        <dl class="indicator-guide" data-test="indicator-explanations">
          <div v-for="item in explanationTexts" :key="item.id" :data-test="'indicator-guide-'+item.id">
            <dt>{{ item.name }}</dt>
            <dd>{{ item.text }}</dd>
            <dd class="guide-link"><router-link :to="learningLink(item.articleId)">查看条目</router-link></dd>
          </div>
        </dl>
        <p class="data-note">基础释义来自本地固定说明，不调用模型、不计费；数值沿用日线口径，停牌或样本不足时不显示推算值。</p>
      </section>
    </section>

    <StockContext v-if="aShare&&stock&&!busy" :id="id"/>
    <StockAiAnalysisPanel v-if="aShare&&history&&!busy" :instrument-id="id" :stock-name="stock?.displayName||''" :range-from="history.requestedRange.from" :range-to="history.requestedRange.to" :market-version-id="history.versionId" :has-bars="history.bars.some(x=>x.tradeStatus===1)"/>

    <section v-if="history&&!busy" class="analysis-panel" aria-labelledby="market-basis-heading">
      <h2 id="market-basis-heading">行情数据依据</h2>
      <p v-if="history.explanation" class="data-note">{{ history.explanation }}</p>
      <details>
        <summary>查看数据版本与日线明细</summary>
        <dl class="data-basis">
          <dt>行情版本</dt><dd>{{ history.versionId || '暂无' }}</dd>
          <dt>价格口径</dt><dd>未复权。公司行为可能造成历史价格跳变。</dd>
          <dt>请求期间</dt><dd>{{ history.requestedRange.from }} 至 {{ history.requestedRange.to }}</dd>
          <dt>实际覆盖</dt><dd>{{ history.actualRange ? history.actualRange.from+' 至 '+history.actualRange.to : '暂无' }}</dd>
          <dt>日历核验截至</dt><dd>{{ history.checkedThrough || '暂无' }}</dd>
          <dt>指标口径版本</dt><dd>{{ history.formulaVersion }}</dd>
          <template v-if="history.missingTradingDates.length">
            <dt>缺少的预期交易日</dt><dd>{{ history.missingTradingDates.join('、') }}</dd>
          </template>
        </dl>
        <p class="data-note">指标按完整行情版本计算，停牌日跳过，切换显示期间会保留同一行情版本内的指标口径。</p>
        <div v-if="history.bars.length" class="table-wrap" tabindex="0" role="region" aria-label="最近10条日线明细">
          <table>
            <caption>最近 10 条日线</caption>
            <thead><tr><th scope="col">日期</th><th scope="col">开</th><th scope="col">高</th><th scope="col">低</th><th scope="col">收</th><th scope="col">MA5</th><th scope="col">MACD</th><th scope="col">RSI14</th></tr></thead>
            <tbody>
              <tr v-for="bar in history.bars.slice(-10).reverse()" :key="bar.date">
                <th scope="row">{{ bar.date }}</th>
                <td>{{ formatDecimal(bar.open,2) }}</td>
                <td>{{ formatDecimal(bar.high,2) }}</td>
                <td>{{ formatDecimal(bar.low,2) }}</td>
                <td>{{ formatDecimal(bar.close,2) }}</td>
                <td>{{ indicatorValue(bar.ma5,4,bar.tradeStatus) }}</td>
                <td>{{ indicatorValue(bar.macd,4,bar.tradeStatus) }}</td>
                <td>{{ indicatorValue(bar.rsi14,2,bar.tradeStatus) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </details>
    </section>

    <StockValuationPanel v-if="aShare&&history?.versionId" :key="history.versionId" :instrument-id="id" :version-id="history.versionId"/>
  </main>
</template>
<style scoped>
.analysis-page{max-width:1180px;margin:auto;padding:30px 24px 80px}
.analysis-head,.head-actions,.section-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.analysis-head h1{font-size:clamp(24px,4vw,30px);margin:4px 0}
.head-actions{justify-content:flex-start;margin-top:8px;gap:8px}
.forecast-status{font-weight:600;overflow-wrap:anywhere}
.forecast-status button{color:var(--accent);background:transparent;border:none;cursor:pointer;padding:10px}
.stock-meta,.data-note,dt{color:var(--muted);font-size:14px}
.stock-meta{margin:0}
.stock-action{display:inline-flex;align-items:center;min-height:44px;padding:4px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface)}
.stock-action.primary{background:var(--action-bg,var(--accent));border-color:var(--accent);color:#fff}
.analysis-panel{background:var(--surface);border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:20px}
.analysis-panel h2{font-size:20px;margin:0}
.status-panel{padding-block:16px}
.market-meta{display:flex;gap:8px 36px;flex-wrap:wrap;margin:10px 0 0}
.market-meta dd{margin:0;font-weight:600}
.status-panel .el-alert{margin-top:12px}
.indicator-panel{margin-top:16px;border-top:1px solid var(--border);padding-top:14px;min-width:0}
.indicator-head{display:flex;justify-content:space-between;align-items:flex-start;gap:10px;flex-wrap:wrap}
.indicator-head h3{font-size:17px;margin:0 0 4px}
.style-switch{display:flex;gap:6px;flex-wrap:wrap}
.style-switch button{font:inherit;min-height:40px;padding:4px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
.style-switch button[aria-pressed="true"]{border-color:var(--accent);color:var(--accent);font-weight:700;background:color-mix(in srgb,var(--accent) 8%,var(--surface))}
.style-switch button:focus-visible,.guide-link a:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.indicator-values{display:flex;gap:8px 20px;flex-wrap:wrap;margin:10px 0 0}
.indicator-values>div{display:flex;gap:6px;align-items:baseline}
.indicator-values dt{font-weight:600}
.indicator-values dd{margin:0;font-variant-numeric:tabular-nums}
.indicator-guide{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin:12px 0 0}
.indicator-guide>div{border:1px solid var(--border);border-radius:8px;padding:10px 12px;min-width:0}
.indicator-guide dt{color:var(--ink);font-weight:700}
.indicator-guide dd{margin:4px 0 0;color:var(--muted);font-size:14px;overflow-wrap:anywhere}
.guide-link a{display:inline-flex;min-height:44px;align-items:center;color:var(--accent)}
details summary{cursor:pointer;min-height:44px;align-content:center;font-weight:600}
.data-basis{display:grid;grid-template-columns:max-content minmax(0,1fr);gap:6px 12px}
.data-basis dd{margin:0;overflow-wrap:anywhere}
.table-wrap{overflow:auto}
table{border-collapse:collapse;width:100%;font-variant-numeric:tabular-nums}
caption{text-align:left;font-weight:600;padding:12px 0}
th,td{text-align:right;border-bottom:1px solid var(--border);padding:8px;white-space:nowrap}
th:first-child,td:first-child{text-align:left}
@media(max-width:680px){
  .analysis-page{padding:22px 16px}
  .section-head :deep(.el-segmented){max-width:100%;min-width:0}
  .section-head :deep(.el-segmented__item){padding-inline:4px;min-height:40px}
  .section-head :deep(.el-segmented__item-label){font-size:13px}
  .analysis-panel{padding:16px}
  .head-actions{justify-content:flex-start}
  .indicator-guide{grid-template-columns:1fr}
}
</style>

<style scoped>.daily-review{margin:1rem 0;padding:1rem;border:1px solid var(--border);border-radius:12px;overflow-wrap:anywhere;line-height:1.6}.daily-review summary{cursor:pointer;font-weight:600}.chart-focus:fullscreen{background:light-dark(white,#172231);padding:3vw;overflow:auto}</style>