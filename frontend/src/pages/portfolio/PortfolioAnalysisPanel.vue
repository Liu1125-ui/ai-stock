<script setup lang="ts">
import {valuationCutoffShanghai} from './portfolioLedgerView'
import AllocationChart from './AllocationChart.vue'
import ValuationRisk from './ValuationRisk.vue'
import TechnicalDetails from '../../components/TechnicalDetails.vue'
import {concentration} from './concentration'
import {priceBasisLabel} from '../../components/priceBasisLabel'
import ExportSavedResult from '../../components/ExportSavedResult.vue'
import SavedResultChanges from '../../components/SavedResultChanges.vue'
import {portfolioChanges} from '../../components/savedResultChanges'
import SavedResultNotice from '../../components/SavedResultNotice.vue'
import {savedTime} from '../../components/savedTime'
import {computed,onUnmounted,ref,watch} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {ApiError} from '../../api/auth'
import * as api from '../../api/portfolioAnalyses'
import PortfolioQuestionPanel from './PortfolioQuestionPanel.vue'
const props=defineProps<{currentBookRevision:string|null;auto?:boolean;view?:string;stockNames?:ReadonlyMap<string,string>}>()
const auth=useAuthStore(),owner=computed(()=>auth.profile?.userId||'')
const emit=defineEmits<{current:[value:api.PortfolioAnalysis|null]}>()
const viewed=ref<api.PortfolioAnalysis|null>(null),latest=ref<api.PortfolioAnalysis|null>(null)
const historyMode=computed(()=>props.view==='history')
const current=computed(()=>latest.value?.bookRevision===props.currentBookRevision?latest.value:null)
const selected=computed(()=>(!props.view&&!props.auto)||historyMode.value?viewed.value:current.value)
watch(current,v=>emit('current',v))
const history=ref<api.PortfolioAnalysisSummary[]>([])
const operation=ref<api.PortfolioAnalysisOperation|null>(null),requestId=ref<string|null>(null)
const busy=ref(false),initializing=ref(false),historyLoading=ref(false),resultLoading=ref(false)
const error=ref(''),storageNotice=ref(''),missingOperation=ref(false),upper=ref<string|null>(null),nextBefore=ref<string|null>(null)
let epoch=0,historySequence=0,resultSequence=0,operationSequence=0
const pending=computed(()=>!!requestId.value&&!missingOperation.value&&(!operation.value||operation.value.state==='RUNNING'))
const showRecoveryRow=computed(()=>!!requestId.value&&(pending.value||missingOperation.value))
const canCompare=computed(()=>history.value.length>1||!!nextBefore.value)
const canGenerate=computed(()=>!!owner.value&&!busy.value&&!initializing.value&&!resultLoading.value&&!pending.value)
const stateLabels={COMPLETE:'完整同日估值',PARTIAL:'部分持仓缺价',MIXED_DATES:'价格日期不一致',EMPTY:'空持仓快照'}
const freshnessLabels={FRESH:'日历核验为最新收盘日',STALE:'包含较旧收盘价',UNKNOWN:'价格新鲜度未核实'}
const amounts=computed(()=>selected.value?.totals??selected.value?.subtotal)
const amountTitle=computed(()=>selected.value?.state==='COMPLETE'?'本次组合估值':selected.value?.state==='EMPTY'?'空持仓合计':'可估值部分合计')
function stockLabel(id:string){
 const name=props.stockNames?.get(id)
 return name?`${name}（${id}）`:id
}
function profitClass(value:string|null){
 const n=value===null?0:Number(value)
 return {'profit-positive':n>0,'profit-negative':n<0}
}
function profitAmount(value:string){
 return (Number(value)>0?'+':'')+value+' 元'
}
function displayUnitPrice(value:string|null){
 if(value===null||value==='')return '—'
 const trimmed=value.replace(/(\.\d{2,}?)0+$/,'$1').replace(/\.$/,'')
 if(/^-?\d+$/.test(trimmed))return trimmed+'.00'
 if(/^-?\d+\.\d$/.test(trimmed))return trimmed+'0'
 return trimmed
}
const storageKey=(id:string)=>'aistock:portfolio-analysis:'+id
const uuid=/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/i
function readRequest(id:string){try{const value=sessionStorage.getItem(storageKey(id));return value&&uuid.test(value)?value:null}catch{return null}}
function remember(id:string,rid:string){try{sessionStorage.setItem(storageKey(id),rid)}catch{storageNotice.value='浏览器未能保存恢复标识，刷新后请从已保存历史核对结果。'}}
function message(e:unknown){return e instanceof Error?e.message:'读取暂未完成，请稍后重试。'}
async function loadResult(id:string,account=epoch){const seq=++resultSequence;resultLoading.value=true;try{const result=await api.portfolioAnalysis(id);if(account!==epoch||seq!==resultSequence)return;viewed.value=result;if(id===history.value[0]?.analysisId||id===operation.value?.analysisId)latest.value=result}catch(e){if(account===epoch&&seq===resultSequence)error.value=message(e)}finally{if(account===epoch&&seq===resultSequence)resultLoading.value=false}}
async function loadHistory(more=false,account=epoch){const seq=++historySequence;historyLoading.value=true;try{const page=more?await api.listPortfolioAnalyses(nextBefore.value??undefined,upper.value??undefined):await api.listPortfolioAnalyses();if(account!==epoch||seq!==historySequence)return;history.value=more?[...history.value,...page.items.filter(row=>!history.value.some(old=>old.analysisId===row.analysisId))]:page.items;upper.value=page.upper;nextBefore.value=page.nextBefore}catch(e){if(account===epoch&&seq===historySequence)error.value=message(e)}finally{if(account===epoch&&seq===historySequence)historyLoading.value=false}}
async function acceptOperation(op:api.PortfolioAnalysisOperation,rid:string,account:number){
 if(account!==epoch||requestId.value!==rid)return
 if(op.requestId!==rid)throw new Error('原请求回执编号不匹配，请继续核对原请求。')
 operation.value=op;missingOperation.value=false
 if(op.state==='FAILED'){error.value=op.errorCode==='PORTFOLIO_SOURCE_INVALID'?'持仓版本或报价未通过校验。请重新读取持仓，再更新估值。历史记录已保留。':op.errorCode==='PORTFOLIO_CHANGED'?'持仓已变更，请重新读取持仓。':'本次分析未完成，已保存结果保留。请稍后重新估值。';return}
 if(op.state==='SUCCEEDED'&&op.analysisId){error.value='';await loadResult(op.analysisId,account)}
}
async function recover(account=epoch){const rid=requestId.value;if(!rid)return;const seq=++operationSequence;try{const op=await api.portfolioAnalysisOperation(rid);if(account!==epoch||seq!==operationSequence||rid!==requestId.value)return;await acceptOperation(op,rid,account)}catch(e){if(account!==epoch||seq!==operationSequence||rid!==requestId.value)return;if(e instanceof ApiError&&e.status===404){missingOperation.value=true;error.value='未找到原请求记录。核对已保存历史后，可明确生成新的分析。'}else error.value=message(e)+'；请先查询原请求状态，不会自动重新提交。'}}
async function queryOperation(){if(busy.value||!requestId.value)return;const account=epoch;busy.value=true;try{await recover(account)}finally{if(account===epoch)busy.value=false}}
const cutoff=ref(valuationCutoffShanghai())
const clock=window.setInterval(()=>{cutoff.value=valuationCutoffShanghai()},60000)
onUnmounted(()=>clearInterval(clock))
const target=computed(()=>[owner.value,props.currentBookRevision,cutoff.value].join('/'))
let attempted=''
async function generate(){if(!canGenerate.value)return;attempted=target.value;const account=epoch,rid=crypto.randomUUID();requestId.value=rid;operation.value=null;missingOperation.value=false;operationSequence++;resultSequence++;error.value='';busy.value=true;remember(owner.value,rid)
 try{const op=await api.createPortfolioAnalysis(rid);if(account!==epoch||rid!==requestId.value)return;await acceptOperation(op,rid,account);if(op.state==='SUCCEEDED')await loadHistory(false,account)}catch(e){if(account!==epoch||rid!==requestId.value)return;error.value=message(e)+'；正在核对原请求。';await recover(account)}finally{if(account===epoch)busy.value=false}}
async function initialize(account:number){initializing.value=true;try{await loadHistory(false,account);if(account!==epoch)return;if(requestId.value)await recover(account);if(account===epoch&&!resultLoading.value&&history.value.length&&viewed.value?.analysisId!==history.value[0].analysisId)await loadResult(history.value[0].analysisId,account)}finally{if(account===epoch)initializing.value=false}}
watch(owner,id=>{epoch++;historySequence++;resultSequence++;operationSequence++;latest.value=null;viewed.value=null;attempted="";history.value=[];operation.value=null;requestId.value=null;error.value='';storageNotice.value='';missingOperation.value=false;upper.value=null;nextBefore.value=null;busy.value=false;historyLoading.value=false;resultLoading.value=false;initializing.value=false;if(id){requestId.value=readRequest(id);void initialize(epoch)}},{immediate:true})
onUnmounted(()=>{epoch++;historySequence++;resultSequence++;operationSequence++})
watch([target,canGenerate,()=>props.auto,()=>props.view,historyLoading],()=>{
 if(!props.auto||!props.currentBookRevision||!canGenerate.value||historyLoading.value||historyMode.value||missingOperation.value||attempted===target.value)return
 if(current.value&&current.value.asOfDate>=cutoff.value)return
 if(error.value&&operation.value?.state!=='FAILED')return
 if(operation.value?.state==='FAILED'&&operation.value.requestId===requestId.value){
  try{if(sessionStorage.getItem(storageKey(owner.value)+':automatic')===target.value)return}catch{}
 }
 try{sessionStorage.setItem(storageKey(owner.value)+':automatic',target.value)}catch{}
 void generate()
},{immediate:true,flush:'post'})
const historyDate=ref('')
const filtered=computed(()=>history.value.filter(row=>!historyDate.value||row.asOfDate===historyDate.value))
const exposure=computed(()=>selected.value?concentration(selected.value):null)
</script>
<template>
<section class="valuation-panel" :class="{compact:view==='current'}"  aria-labelledby="portfolio-analysis-heading">
 <header class="valuation-heading"><div><h2 id="portfolio-analysis-heading">{{historyMode?'历史估值':view==='questions'?'持仓诊断':view==='insights'?'持仓分析':'持仓概览'}}</h2><p class="hint">{{historyMode?'选择已保存的估值，可对照不同日期或导出明细。':'按已发布的未复权收盘价估算，不含现金。'}}</p></div><button v-if="!historyMode" class="primary" data-test="portfolio-generate" :disabled="!canGenerate" @click="generate">{{busy?'正在处理…':selected?'更新估值':'生成估值分析'}}</button></header>
 <p v-if="error" role="alert" class="analysis-warning">{{error}}</p><TechnicalDetails v-if="operation?.state==='FAILED'&&operation.errorCode" :value="'错误码：'+operation.errorCode"/><p v-if="storageNotice" role="status">{{storageNotice}}</p>
 <div v-if="showRecoveryRow" class="operation-row"><span v-if="pending&&busy" role="status">正在生成估值分析…</span><span v-else-if="pending" role="status">原请求尚未确认完成，请先查询状态。</span><span v-else>请核对原请求状态，确认后再决定是否生成新估值。</span><button data-test="portfolio-recover" :disabled="busy||initializing" @click="queryOperation">查询原请求状态</button></div>
 <p v-if="initializing||resultLoading" role="status">正在读取已保存的分析…</p>
 <template v-if="selected">
  <SavedResultNotice label="估值快照" :saved-at="selected.createdAt"><span>估值截止日 {{selected.asOfDate}}</span><span>持仓版本 {{selected.bookRevision}}</span></SavedResultNotice>

  <p v-if="currentBookRevision===null" class="analysis-warning">暂无法核对当前持仓版本</p><p v-else-if="currentBookRevision!==selected.bookRevision" class="analysis-warning">持仓已修改。这份估值保留生成时的数量、成本和收盘价。可按当前持仓生成一份新估值。</p><p v-else-if="historyMode||!view" class="hint small">与当前持仓版本一致。实际价格日期见下方各行。</p>
  <p v-if="selected.state==='PARTIAL'||selected.state==='MIXED_DATES'" class="analysis-warning">{{selected.mixedDates?'价格日期不一致；':''}}合计仅包含有报价的持仓。组合占比与集中度需全部持仓有同日可用价格。</p>
  <p v-if="selected.state==='EMPTY'" class="hint">本次没有持仓，未读取报价，不计算收益率或占比。</p>
  <div v-if="!view||historyMode" class="summary-heading"><h3>{{amountTitle}}</h3><ExportSavedResult :record="selected" private-record/></div>
  <dl v-if="amounts" class="amount-grid"><div><dt>持仓市值（元）</dt><dd>{{amounts.marketValue??'—'}}</dd></div><div><dt>成本（元）</dt><dd>{{amounts.costAmount??'—'}}</dd></div><div><dt>浮动盈亏（元）</dt><dd :class="profitClass(amounts.floatingProfit)">{{amounts.floatingProfit??'—'}}</dd></div><div><dt>成本收益率</dt><dd :class="profitClass(amounts.returnPercent)">{{amounts.returnPercent===null?'无法计算':amounts.returnPercent+'%'}}</dd></div></dl>
  <div class="snapshot-context"><strong>{{stateLabels[selected.state]}}</strong><span>覆盖 {{selected.valuedCount}} / {{selected.positionCount}} 只</span><span>{{freshnessLabels[selected.freshness]}}</span><span>估值截止 {{selected.asOfDate}}</span><span class="hint small">数据读取于 <time :datetime="selected.capturedAt">{{savedTime(selected.capturedAt)}}</time></span></div>
  <details class="evidence formulas" aria-label="估值计算口径">
   <summary>查看估值计算口径</summary>
   <dl>
    <div><dt>成本</dt><dd>成本＝当次股数 × 平均成本</dd></div>
    <div><dt>市值</dt><dd>市值＝当次股数 × 可用的未复权收盘价</dd></div>
    <div><dt>浮动盈亏</dt><dd>浮动盈亏＝市值－成本。单股的盈亏金额即该股在估值中的盈亏贡献。</dd></div>
    <div><dt>成本收益率</dt><dd>成本收益率＝浮动盈亏 ÷ 成本 × 100%。成本为零时显示无法计算。</dd></div>
    <div><dt>市值占比</dt><dd>市值占比＝单股市值 ÷ 同日组合总市值 × 100%。需全部持仓有同日可用报价且组合总市值大于零。</dd></div>
   </dl>
   <p>每行成本和市值四舍五入到分后再加总。显示占比可能有舍入差。估值范围为未实现的账面盈亏，现金分红及公司行为调整请结合实际记录核对。</p>
  </details>
  <section v-if="historyMode||!view" class="analysis-history" aria-label="本人估值历史">
   <div class="valuation-heading"><h3>我的估值历史</h3><button :disabled="historyLoading||busy||initializing" @click="loadHistory(false)">刷新历史</button></div>
   <p v-if="historyLoading" role="status">正在读取历史…</p>
   <label>估值截止日 <input type="date" v-model="historyDate"></label> <button v-if="historyDate" @click="historyDate=''">清除筛选</button>
   <p v-if="!filtered.length">已载入记录中没有对应日期。{{nextBefore?'可加载更多历史。':''}}</p>
   <ul>
    <li v-for="item in filtered" :key="item.analysisId">
     <button :class="{active:selected?.analysisId===item.analysisId}" :aria-current="selected?.analysisId===item.analysisId?'true':undefined" :disabled="busy||initializing" @click="loadResult(item.analysisId)">
      <strong>{{savedTime(item.createdAt)}}</strong><span>截止 {{item.asOfDate}} · {{stateLabels[item.state]}} · 版本 {{item.bookRevision}}</span>
     </button>
    </li>
   </ul>
   <button v-if="nextBefore" data-test="portfolio-more-history" :disabled="historyLoading||busy||initializing" @click="loadHistory(true)">加载更多历史</button>
   <SavedResultChanges v-if="canCompare" :owner="owner" :snapshot="portfolioChanges(selected,props.stockNames)"/>
   <p v-else class="hint small compare-tip">当前仅 1 份估值快照，再次生成后即可在此对比两份快照变化。</p>
  </section>
  <AllocationChart v-if="view==='insights'" :snapshot="selected" :names="stockNames"/>
  <section v-if="selected.lines.length&&view!=='current'&&view!=='questions'" class="valuation-breakdown" aria-labelledby="valuation-breakdown-heading">
   <h3 id="valuation-breakdown-heading">单股盈亏与占比</h3>
   <p v-if="exposure" class="hint"><strong>持仓集中度</strong> · 最大持仓 {{stockLabel(exposure.first)}} 占 {{exposure.largest.toFixed(2)}}%<span v-if="selected.lines.length>3">，前三只合计占 {{exposure.top.toFixed(2)}}%</span>。按本次估值市值计算。</p>
   <ValuationRisk v-if="exposure" :key="selected.analysisId" :snapshot="selected"/>
   <div class="valuation-list">
    <article v-for="line in selected.lines" :key="line.positionId" class="valuation-line">
     <div class="line-heading">
      <div class="line-meta">
       <div class="line-title">
        <h4>{{props.stockNames?.get(line.instrumentId)||line.instrumentId}}</h4>
        <span v-if="props.stockNames?.has(line.instrumentId)" class="code-badge">{{line.instrumentId}}</span>
       </div>
       <span v-if="line.quote.status==='AVAILABLE'&&line.quote.priceDate" class="date-pill">收盘价日期 {{line.quote.priceDate}}</span>
       <span v-else class="date-pill unavailable">没有可估值价格</span>
      </div>
      <router-link class="market-link" data-test="valuation-latest-market" :to="'/market/'+line.instrumentId"
        :aria-label="'查看 '+stockLabel(line.instrumentId)+' 最新行情'">查看最新行情 →</router-link>
     </div>
     <dl class="line-primary">
      <div data-profit-contribution>
       <dt>{{selected.mixedDates?'单股浮动盈亏':'浮动盈亏贡献'}}</dt>
       <dd :class="profitClass(line.floatingProfit)">
        {{line.floatingProfit===null?'无法计算':profitAmount(line.floatingProfit)}}
       </dd>
      </div>
      <div>
       <dt>成本收益率</dt>
       <dd :class="profitClass(line.returnPercent)">{{line.returnPercent===null?'无法计算':line.returnPercent+'%'}}</dd>
      </div>
      <div>
       <dt>市值（元）</dt>
       <dd>{{line.marketValue??'无法估值'}}</dd>
      </div>
      <div v-if="selected.state==='COMPLETE'&&line.weightPercent!==null" data-market-weight>
       <dt>市值占比</dt>
       <dd>{{line.weightPercent}}%<span v-if="line.concentrationTriggered" class="threshold-pill">超过 {{selected.concentrationThresholdPercent}}%</span></dd>
      </div>
     </dl>
     <dl class="line-values">
      <div><dt>当次数量（股）</dt><dd>{{line.quantity}}</dd></div>
      <div><dt>当次平均成本（元）</dt><dd :title="'精确值 '+line.averageCost">{{displayUnitPrice(line.averageCost)}}</dd></div>
      <div><dt>收盘价（元）</dt><dd :title="line.quote.close?'精确值 '+line.quote.close:undefined">{{line.quote.close?displayUnitPrice(line.quote.close):'缺失'}}</dd></div>
      <div><dt>成本（元）</dt><dd>{{line.costAmount}}</dd></div>
     </dl>
     <p v-if="line.quote.status==='UNAVAILABLE'" class="analysis-warning">该持仓缺少可用报价，成本保留，市值与盈亏无法计算，本行未计入小计。</p>
     <p v-if="line.quote.retainedPrice" class="analysis-warning">最近保存日为停牌记录，沿用上一次实际成交日的收盘价。</p>
     <details class="evidence line-evidence">
      <summary>查看本行价格来源与版本</summary>
      <p>{{line.quote.provider}} · {{priceBasisLabel(line.quote.priceBasis)}} · 收盘价 {{line.quote.close??'缺失'}} · 原始平均成本 {{line.averageCost}} 元 · {{freshnessLabels[line.quote.freshness]}}</p>
      <p v-if="line.quote.status==='UNAVAILABLE'&&line.quote.reason">报价缺失原因 {{line.quote.reason}}</p>
      <p>行情版本 {{line.quote.versionId??'无'}}；内容指纹 {{line.quote.contentHash??'无'}}</p>
      <p v-if="line.quote.calendarVersionId">日历版本 {{line.quote.calendarVersionId}}；核验至 {{line.quote.checkedThrough}}；指纹 {{line.quote.calendarHash}}</p>
      <p>持仓记录版本 {{line.positionRevision}}</p>
     </details>
    </article>
   </div>
  </section>
  <PortfolioQuestionPanel v-if="!view||view==='questions'||historyMode" :key="selected.analysisId" :analysis="selected" :current-book-revision="currentBookRevision" />
  <details v-if="view!=='current'" class="evidence"><summary>查看本次保存信息</summary><p>分析编号 {{selected.analysisId}} · 保存于 <time :datetime="selected.createdAt">{{savedTime(selected.createdAt)}}</time></p><p>公式 {{selected.formulaVersion}} · 依据指纹 {{selected.sourceHash}}</p></details>
 </template>
 <template v-else-if="!initializing&&!resultLoading">
  <p class="hint">{{busy?'正在按当前持仓估值…':historyMode?'请选择历史记录。':auto?'当前版本暂无估值，旧结果可在历史估值中查看。':'添加持仓后将自动估值。'}}</p>
  <section v-if="history.length&&(!view||historyMode)" class="analysis-history" aria-label="本人估值历史"><div class="valuation-heading"><h3>我的估值历史</h3><button :disabled="historyLoading||busy||initializing" @click="loadHistory(false)">刷新历史</button></div><p v-if="historyLoading" role="status">正在读取历史…</p><ul><li v-for="item in history" :key="item.analysisId"><button :disabled="busy||initializing" @click="loadResult(item.analysisId)"><strong>{{savedTime(item.createdAt)}}</strong><span>截止 {{item.asOfDate}} · {{stateLabels[item.state]}} · 版本 {{item.bookRevision}}</span></button></li></ul><button v-if="nextBefore" data-test="portfolio-more-history" :disabled="historyLoading||busy||initializing" @click="loadHistory(true)">加载更多历史</button></section>
 </template>
</section>
</template>
<style scoped>
.valuation-panel{background:light-dark(white,#172231)!important}
.analysis-history input{font:inherit;min-height:40px;background:transparent;color:inherit;border:1px solid var(--border);border-radius:8px}
.amount-grid>div{min-width:0}
@media(max-width:600px){.valuation-panel .amount-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.valuation-panel .amount-grid dd{font-size:20px}}

.valuation-panel{background:var(--surface,#fff);border:1px solid var(--border);border-radius:14px;padding:24px;margin:24px 0;color:var(--ink);overflow-wrap:anywhere}.valuation-heading,.snapshot-context,.operation-row,.line-heading{display:flex;gap:16px;align-items:center;justify-content:space-between;flex-wrap:wrap}.valuation-heading h2{font-size:22px;margin:0}.valuation-heading p{margin:8px 0}.snapshot-context{justify-content:flex-start;padding:14px 0;border-bottom:1px solid var(--border)}button{font:inherit;min-height:44px;padding:9px 16px;border:1px solid var(--border);border-radius:8px;background:var(--surface,#fff);color:var(--ink);cursor:pointer}button.primary{background:var(--primary,#285ad6);color:#fff;border-color:var(--primary,#285ad6)}button:disabled{opacity:.55;cursor:not-allowed}button:focus-visible,summary:focus-visible{outline:3px solid var(--primary,#285ad6);outline-offset:3px}.operation-row{justify-content:flex-start;padding:12px 0}.analysis-warning{padding:12px 14px;border-left:3px solid #9b6216;background:light-dark(#fff8e9,#372f20);color:light-dark(#69420e,#ffda95);line-height:1.65}.amount-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px}.amount-grid>div{padding:14px 16px;background:var(--canvas,#f5f7fc);border:1px solid var(--border);border-radius:10px}.amount-grid dt,.line-values dt,.line-primary dt{font-size:13px;color:var(--muted,#52647c)}dd{margin:4px 0 0;font-variant-numeric:tabular-nums}.amount-grid dd{font-size:22px;font-weight:650}.valuation-list{display:grid;gap:14px;margin-top:14px}.valuation-line{border:1px solid var(--border);border-radius:12px;padding:16px 18px;background:var(--surface,#fff)}.line-heading{gap:10px 16px;padding-bottom:12px;border-bottom:1px solid var(--border)}.line-meta{display:flex;align-items:center;gap:8px 12px;flex-wrap:wrap}.line-heading h4,.valuation-breakdown h3{margin:0;font-size:16px}.code-badge,.date-pill,.threshold-pill{display:inline-flex;align-items:center;padding:2px 8px;border-radius:6px;font-size:12px;line-height:1.5;background:var(--canvas,#f5f7fc);color:var(--muted,#52647c)}.date-pill.unavailable{color:var(--rise-color,#c93b4b)}.threshold-pill{margin-left:8px;font-weight:500;color:light-dark(#8a4b08,#ffda95);background:light-dark(#fff3dc,#3b2f1c);vertical-align:middle}.market-link{font-size:14px;font-weight:500;color:var(--accent,#315ed0);white-space:nowrap}.line-primary{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px 16px;margin:12px 0 0;padding:12px 14px;border-radius:10px;background:var(--canvas,#f5f7fc)}.line-primary dd{font-size:20px;font-weight:700}.line-values{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px 16px;margin:12px 0 0}.line-values dd{font-size:15px;font-weight:500;color:var(--ink)}.line-evidence{margin:10px 0 0;padding-top:8px;border-top:1px dashed var(--border)}.line-evidence summary{min-height:32px;font-size:13px;color:var(--muted)}.profit-positive{color:var(--rise-color,#c93b4b)}.profit-negative{color:var(--fall-color,#1f8a5b)}.summary-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}.summary-heading h3{margin:0}.line-title{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.formulas dl>div{margin-bottom:8px}.formulas dt{font-weight:650}.formulas dd{margin:2px 0 0}.evidence{margin:12px 0;font-size:14px;line-height:1.7}.evidence summary{cursor:pointer;min-height:44px;display:list-item;align-content:center}.analysis-history{border-top:1px solid var(--border);margin:20px 0;padding-top:16px}.analysis-history ul{list-style:none;padding:0;display:flex;flex-wrap:wrap;gap:10px}.analysis-history li button{display:flex;flex-direction:column;align-items:flex-start;gap:2px;text-align:left;font-size:14px}.analysis-history li button span{color:var(--muted);font-size:13px}.analysis-history li button.active{border-color:var(--accent,#315ed0);background:light-dark(#eef3ff,#1e2e49)}.compare-tip{margin:8px 0 0}.small{font-size:14px;line-height:1.65}@media(max-width:760px){.valuation-panel{padding:18px}.amount-grid,.line-values,.line-primary{grid-template-columns:repeat(2,minmax(0,1fr))}.amount-grid dd{font-size:20px}}@media(max-width:420px){.amount-grid,.line-values,.line-primary{grid-template-columns:1fr}.valuation-heading .primary{width:100%}}
.valuation-panel.compact{padding:16px;margin:14px 0}
.compact>header.valuation-heading{display:flex;flex-direction:row;gap:6px;align-items:center}
.compact>header.valuation-heading h2{font-size:18px}
.compact>header.valuation-heading .primary{width:auto;min-height:38px;padding:6px 10px}
.compact>header.valuation-heading p,.compact .snapshot-context .small{display:none}
.compact .amount-grid{margin:12px 0 0;gap:8px}
.compact .snapshot-context{font-size:13px;gap:6px 12px}
@media(max-width:760px){.compact .amount-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.compact .amount-grid>div{padding:10px 8px}.compact .amount-grid dd{font-size:18px}}
</style>
