<script setup lang="ts">
import PageState from '../../components/PageState.vue'
import {onMounted,watch,ref,computed} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {analysisReturn,contextPath,listReturn,stockRoute} from '../../router/listContext'
import {daily,instrument,type DailyResponse,type Instrument} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
import StockValuationPanel from '../../components/market/StockValuationPanel.vue'
import MarketChart from '../../components/market/MarketChart.vue'
import StockAiAnalysisPanel from './StockAiAnalysisPanel.vue'
import {formatDecimal} from '../../components/market/format'
const route=useRoute(),router=useRouter(),stock=ref<Instrument|null>(null),history=ref<DailyResponse|null>(null),error=ref(''),actionError=ref(''),busy=ref(false),actionBusy=ref(false),watchlist=useWatchlistStore()
const id=computed(()=>String(route.params.id||''))
const returnList=computed(()=>listReturn(route.query.from))
const analysisContext=computed(()=>{
 const target=analysisReturn(route.fullPath.split('#')[0],id.value)
 return target?contextPath(target):'/market/'+id.value
})
const period=computed<'3m'|'6m'|'1y'>({
 get(){return route.query.period==='6m'||route.query.period==='1y'?route.query.period:'3m'},
 set(value){
  const query:Record<string,string>={}
  if(value!=='3m')query.period=value
  if(returnList.value)query.from=contextPath(returnList.value)
  void router.replace({path:route.path,query})
 }
})
let sequence=0
function range(){if(period.value==='3m')return {};const now=new Date();const to=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(now);const start=new Date(`${to}T00:00:00Z`);start.setUTCMonth(start.getUTCMonth()-(period.value==='6m'?6:12));return {from:start.toISOString().slice(0,10),to}}
async function load(){const turn=++sequence;if(stock.value?.instrumentId!==id.value){stock.value=null;history.value=null}busy.value=true;error.value='';try{const [info,prices]=await Promise.all([instrument(id.value),daily(id.value,range())]);if(turn===sequence){stock.value=info;history.value=prices}}catch(e){if(turn===sequence){error.value=(e as Error).message;history.value=null}}finally{if(turn===sequence)busy.value=false}}
async function toggle(){const target=id.value;actionBusy.value=true;actionError.value='';try{if(watchlist.items.some(x=>x.instrumentId===id.value))await watchlist.remove(id.value);else await watchlist.add(id.value)}catch(e){if(id.value===target)actionError.value=(e as Error).message}finally{actionBusy.value=false}}
onMounted(()=>{void load();void watchlist.load(1).catch(()=>{})});watch(id,()=>{actionError.value=''})
watch([id,period],()=>void load())
</script>
<template><main class="analysis-page"><div class="analysis-head"><div><router-link :to="returnList || '/'">{{returnList?.path==='/watchlist'?'← 返回自选股':'← 返回行情'}}</router-link><p class="eyebrow">历史行情分析</p><h1>{{stock?.displayName||id}}</h1><p class="hint">{{id}} · {{stock?.displayNameVerified?'名称已核验':'名称待核验'}} · {{stock?.listingStatus==='UNKNOWN'?'状态待核验':stock?.listingStatus||'状态待核验'}}</p></div><div class="head-actions"><router-link :to="{path:'/comparisons',query:{ids:id}}"><el-button>加入对比</el-button></router-link><router-link :to="stockRoute('/alerts',analysisContext,{instrumentId:id})"><el-button>设置预警</el-button></router-link><el-button :loading="actionBusy" @click="toggle">{{watchlist.items.some(x=>x.instrumentId===id)?'移除自选':'加入自选'}}</el-button><router-link :to="stockRoute('/market/'+id+'/predict',analysisContext)"><el-button type="primary">发起预测</el-button></router-link></div></div><PageState v-if="error" kind="error" :message="'读取股票资料或日线失败。'+error" action-label="重新读取行情" :busy="busy" @action="load"/><PageState v-if="actionError" kind="error" :message="'未能确认自选股操作。'+actionError"/><section class="analysis-panel"><div class="section-head"><div><h2 id="stock-daily-heading" tabindex="-1">日线与技术指标</h2><p>未复权价格 · MA 5/10/20 · MACD 12/26/9 · RSI 14</p></div><el-segmented v-model="period" :options="[{label:'近三个月',value:'3m'},{label:'近半年',value:'6m'},{label:'近一年',value:'1y'}]" aria-label="行情查询范围"/></div><PageState v-if="busy" kind="loading" message="正在加载已发布行情…"/><template v-else-if="history"><div class="meta-line"><span>来源：{{history.provider||'暂无'}}</span><span>行情截至：{{history.lastTradeDate||'暂无'}}</span><span>更新核验：{{history.freshness==='FRESH'?'已核验近期覆盖':history.freshness==='STALE'?'缺少预期交易日':'日历不足，无法确认'}}</span><span>版本：{{history.versionId?.slice(0,8)||'暂无'}}</span></div><el-alert v-if="history.lastUpdateError" :title="`最近更新未完成：${history.lastUpdateError}`" type="warning" :closable="false"/><p class="data-note">{{history.explanation}}。当前为未复权口径，公司行为可能造成历史价格跳变。</p><MarketChart v-if="history.bars.length" :response="history"/><PageState v-else kind="empty" message="此范围没有已发布的日线。可切换时间范围再试。"/><div v-if="history.bars.length" class="table-wrap"><table><caption>可核对的日线明细（最近10条）</caption><thead><tr><th>日期</th><th>开</th><th>高</th><th>低</th><th>收</th><th>MA5</th><th>MACD</th><th>RSI14</th></tr></thead><tbody><tr v-for="bar in history.bars.slice(-10).reverse()" :key="bar.date"><td>{{bar.date}}</td><td>{{formatDecimal(bar.open,2)}}</td><td>{{formatDecimal(bar.high,2)}}</td><td>{{formatDecimal(bar.low,2)}}</td><td>{{formatDecimal(bar.close,2)}}</td><td>{{formatDecimal(bar.ma5,4)}}</td><td>{{formatDecimal(bar.macd,4)}}</td><td>{{formatDecimal(bar.rsi14,2)}}</td></tr></tbody></table></div></template></section><StockValuationPanel v-if="history?.versionId" :key="history.versionId" :instrument-id="id" :version-id="history.versionId"/><StockAiAnalysisPanel v-if="history&&!busy" :instrument-id="id" :range-from="history.requestedRange.from" :range-to="history.requestedRange.to" :market-version-id="history.versionId" :has-bars="history.bars.some(x=>x.tradeStatus===1)"/></main></template>
<style scoped>.analysis-page{max-width:1180px;margin:auto;padding:30px 24px 80px}.analysis-head,.head-actions,.section-head,.meta-line{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap}.analysis-head h1{font-size:32px;margin:6px 0}.analysis-panel{background:white;border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px}.section-head h2{font-size:20px;margin:0}.section-head p,.data-note,.meta-line{color:var(--muted);font-size:14px}.meta-line{justify-content:flex-start;gap:18px;margin:18px 0}.empty-note{padding:50px;text-align:center;color:var(--muted)}.table-wrap{overflow:auto}table{border-collapse:collapse;width:100%;font-variant-numeric:tabular-nums}caption{text-align:left;font-weight:600;padding:12px 0}th,td{text-align:right;border-bottom:1px solid var(--border);padding:8px}th:first-child,td:first-child{text-align:left}@media(max-width:680px){.analysis-page{padding:22px 16px}.analysis-panel{padding:18px}.head-actions{width:100%}}</style>
