<script setup lang="ts">
import {HK_RIDGE_ID} from "../../api/hkForecast"
import ExportSavedResult from '../../components/ExportSavedResult.vue'
import {computed,ref,watch,onBeforeUnmount} from 'vue'
import SavedResultNotice from '../../components/SavedResultNotice.vue'
import {shortVersionId} from '../../components/versionLabel'
import RecordPredictionTrade from '../../components/RecordPredictionTrade.vue'
import VerificationPanel from './VerificationPanel.vue'
import ExplanationPanel from './ExplanationPanel.vue'
import type {PredictionRecord} from '../../api/predictions'
import {predictionFailure} from '../../api/predictions'
import {openQuickOrder} from '../../components/quickActions'
import {summaries,type Summary} from '../../api/market'
import {formatDecimal} from '../../components/market/format'
import {usePredictionCatalog} from '../../components/market/predictionCatalog'

interface VerdictSummary{verified:number;waiting:number;uncounted:number;comparison:{model:string;base:string;verdict:string;relation:string}|null}
const props=defineProps<{record:PredictionRecord;historical?:boolean}>()
const showRecord=ref(false)
const verdictTop=ref<VerdictSummary|null>(null)
const catalog=usePredictionCatalog()
const latestQuote=ref<Summary|null>(null)
const quoteChecked=ref(false)
let active=true,eligibilitySeq=0
onBeforeUnmount(()=>{active=false;eligibilitySeq++})

async function checkEligibility(){
 const turn=++eligibilitySeq
 if(!props.historical)return
 const id=props.record.instrumentId
 if(!/^(SH|SZ)[0-9]{6}$/.test(id)){quoteChecked.value=true;return}
 try{
  const list=await summaries([id])
  if(active&&turn===eligibilitySeq)latestQuote.value=list.find(q=>q.instrumentId===id)??null
 }catch{
  if(active&&turn===eligibilitySeq)latestQuote.value=null
 }finally{
  if(active&&turn===eligibilitySeq)quoteChecked.value=true
 }
}
watch(()=>[props.record.instrumentId,props.historical],()=>{quoteChecked.value=false;latestQuote.value=null;void checkEligibility()},{immediate:true})

const aShare=computed(()=>/^(SH|SZ)[0-9]{6}$/.test(props.record.instrumentId))
const canOrderFromPrediction=computed(()=>aShare.value&&props.record.state==='SUCCEEDED'&&!props.record.hidden&&!!props.record.snapshot)
function openOrderFromPrediction(){
 const snap=props.record.snapshot
 if(!snap)return
 openQuickOrder({
  instrumentId:props.record.instrumentId,
  name:latestQuote.value?.displayNameVerified?latestQuote.value.displayName||undefined:undefined,
  close:latestQuote.value?.state==='AVAILABLE'&&latestQuote.value.close?latestQuote.value.close:snap.input.originRawClose,
  side:1,
  predictionId:props.record.predictionId,
  predictionOriginDate:snap.input.originDate,
  predictionCreatedAt:props.record.createdAt,
 })
}
const definitelyIneligible=computed(()=>{
 if(!aShare.value)return true
 if(catalog.loading.value||catalog.failed.value)return false
 if(!catalog.supports(props.record.instrumentId))return true
 if(latestQuote.value)return !catalog.canSubmit(props.record.instrumentId,latestQuote.value)
 return false
})
const canPrepareNew=computed(()=>aShare.value&&!definitelyIneligible.value)
const ineligibleReason=computed(()=>{
 if(!aShare.value)return '当前标的暂不支持五日预测，旧记录仅保留回看。'
 if(catalog.failed.value)return '暂无法确认当前预测资格。'
 if(catalog.loading.value)return '正在确认当前预测资格…'
 if(!catalog.supports(props.record.instrumentId))return '暂无支持该股票的已发布五日模型，旧记录仅保留回看。'
 if(latestQuote.value&&latestQuote.value.state!=='AVAILABLE')return '当前日线尚未就绪，暂不能发起新预测。'
 return catalog.reason(props.record.instrumentId,latestQuote.value??undefined)
})
const failureText=computed(()=>{
 const code=props.record.errorCode
 if(!code)return '当时未生成：原因未记录'
 if(code==='SOURCE_BUSY')return '当时未生成：行情源采集繁忙，本次未生成预测'
 const marketRelated=/INPUT|SOURCE|MARKET|CALENDAR|WINDOW|FRESHNESS/.test(code)
 return marketRelated?`当时未生成：行情尚未就绪（${predictionFailure(code)}）`:`当时未生成：${predictionFailure(code)}`
})
const points=computed(()=>props.record.state==='SUCCEEDED'?props.record.snapshot?.prediction.points||[]:[])
const line=computed(()=>{const values=points.value.map(p=>Number(p.referencePrice));if(!values.length)return '';const lo=Math.min(...values),hi=Math.max(...values),span=hi-lo||1;return values.map((v,i)=>`${40+i*110},${170-(v-lo)/span*120}`).join(' ')})
</script>
<template>
<section v-if="record.modelId===HK_RIDGE_ID" class="result">
  <h2>{{record.instrumentId}} · 港股五日预测（实验）</h2>
  <template v-if="record.snapshot">
   <p>预测原点 {{record.snapshot.input.originDate}} · 未复权收盘价 {{record.snapshot.input.originRawClose}} 港元</p>
   <table><thead><tr><th>交易日</th><th>目标日期</th><th>参考价（港元）</th></tr></thead>
    <tbody><tr v-for="point in points" :key="point.step"><td>T+{{point.step}}</td><td>{{point.targetDate}}</td><td>{{point.referencePrice}}</td></tr></tbody>
   </table>
   <p>富途日线 · 60 日岭回归。除权派息可能影响未复权价格。尚未接入港股自动核验，未验证优于不变价。</p>
   <details><summary>查看记录依据</summary><p style="overflow-wrap:anywhere">{{record.modelSnapshot.artifactId}} · 行情版本 {{record.snapshot.input.rawVersionId}}</p></details>

  </template>
  <p v-else>{{record.state==='RUNNING'?'正在生成预测…':'预测未完成，请重新检查日线和交易日历。'}}</p>

 </section>
 <section v-else class="result">
 <p v-if="record.snapshot?.prediction?.experimentalGeneral" role="note">通用 Transformer · 实验性跨股票预测，尚未证明稳定优于收盘价不变基线。</p>
 <h2>{{record.state==='SUCCEEDED'?'五个交易日参考结果':record.state==='RUNNING'?'预测正在处理':'本次预测未完成'}}</h2>
 <p v-if="record.state==='RUNNING'" role="status">正在准备固定输入或计算模型结果，可以稍后在本人记录中查询。截止时间：{{record.expiresAt}}</p>
 <div v-else-if="record.state==='FAILED'" class="failed-box" data-test="failed-prediction-box">
  <el-alert :title="failureText" type="warning" :closable="false"/>
  <div class="failed-actions">
   <router-link v-if="canPrepareNew" :to="'/market/'+record.instrumentId+'/predict'" class="action-link">重新准备预测</router-link>
   <router-link :to="'/market/'+record.instrumentId" class="action-link secondary">查看行情状态</router-link>
  </div>
 </div>
 <template v-else-if="record.snapshot">
  <SavedResultNotice :label="historical ? '历史预测' : '已保存预测'" :saved-at="record.createdAt" time-label="提交时间">
   <span>预测原点（输入最后一个交易日） {{record.snapshot.input.originDate}}</span>
   <span :title="`精确值 ${record.snapshot.input.originRawClose}`">原点收盘价 {{formatDecimal(record.snapshot.input.originRawClose,2)}} 元</span>
   <span :title="record.snapshot.input.rawVersionId">行情编号 {{shortVersionId(record.snapshot.input.rawVersionId)}}</span>
   <template #actions>
    <button v-if="!record.hidden" type="button" class="record-trade" data-test="open-record-trade" @click="showRecord=true">记录模拟交易</button>
    <button v-if="canOrderFromPrediction" type="button" class="record-trade order-trade" data-test="open-prediction-order" @click="openOrderFromPrediction">模拟委托</button>
    <span v-else-if="record.hidden" class="hidden-note">已隐藏的预测不能关联新的模拟交易</span>
    <template v-if="historical">
     <router-link v-if="canPrepareNew" :to="'/market/'+record.instrumentId">查看最新行情</router-link>
     <router-link v-if="canPrepareNew" :to="'/market/'+record.instrumentId+'/predict'">准备新预测</router-link>
     <template v-else>
      <router-link :to="'/market/'+record.instrumentId">查看行情</router-link>
      <span class="ineligible-note" data-test="ineligible-reason">{{ineligibleReason}}</span>
     </template>
    </template>
   </template>
  </SavedResultNotice>
  <section v-if="verdictTop" class="top-verdict" data-test="top-verdict" aria-label="核验结论摘要">
   <strong>已核验 {{verdictTop.verified}}/5 个交易日<span v-if="verdictTop.waiting">，还有 {{verdictTop.waiting}} 天待核验</span></strong>
   <span class="top-verdict-hint">（仅表示已取得实价核验的天数，不代表预测对了 {{verdictTop.verified}} 天）</span>
   <template v-if="verdictTop.comparison">
    <p><strong>{{verdictTop.comparison.relation}}</strong> · 模型平均误差 <b>{{verdictTop.comparison.model}}</b> · 不变价基线平均误差 <b>{{verdictTop.comparison.base}}</b></p>
   </template>
   <p v-else class="top-verdict-hint">暂无可比较的误差数据，暂不判断模型是否跑赢不变价基线。</p>
  </section>
  <RecordPredictionTrade v-if="showRecord" :record="record" @close="showRecord=false" @recorded="showRecord=false"/>
  <ExportSavedResult :record="record"/>
  <svg v-if="points.length" viewBox="0 0 540 210" role="img" aria-label="五个交易日参考价格走势；具体数值见下方明细"><path d="M40 20 V180 H500" fill="none" stroke="var(--border)"/><polyline :points="line" fill="none" stroke="var(--accent)" stroke-width="3"/><text v-for="(p,i) in points" :key="p.targetDate" :x="40+i*110" y="204" text-anchor="middle" fill="var(--muted)" font-size="12">{{p.targetDate.slice(5)}}</text></svg>
  <div class="table-scroll" tabindex="0" role="region" aria-label="五个目标交易日参考价格"><table><caption>五个目标交易日 · 参考价按原点股本口径换算（元，默认显示两位小数，悬停或导出保留原精度）</caption><thead><tr><th>步长</th><th>目标交易日</th><th>参考价格</th></tr></thead><tbody><tr v-for="p in points" :key="p.step"><td>第{{p.step}}日</td><td>{{p.targetDate}}</td><td :title="`精确值 ${p.referencePrice}`">{{formatDecimal(p.referencePrice,2)}}</td></tr></tbody></table></div>
  <p class="hint">历史误差参考区间：尚未校准，暂不展示。</p>
  <VerificationPanel :record="record" @verdict="verdictTop=$event"/>
  <ExplanationPanel :record="record"/>
 </template>
 <details><summary>查看版本依据</summary><dl><dt>预测编号</dt><dd>{{record.predictionId}}</dd><dt>模型制品 / 发布版本</dt><dd>{{record.modelSnapshot.artifactId}} / {{record.snapshot?.prediction.publicationRevision??record.modelSnapshot.revision}}</dd><dt>训练截止</dt><dd>{{record.modelSnapshot.manifest.trainingCutoff}}</dd><template v-if="record.snapshot"><dt>输入版本</dt><dd>{{record.snapshot.input.inputVersionId}}</dd><dt>行情版本</dt><dd>{{record.snapshot.input.rawVersionId}}</dd><dt>输入哈希</dt><dd>{{record.snapshot.input.inputHash}}</dd></template></dl></details>
</section>
</template>
<style scoped>
.result{margin-top:24px;border-top:1px solid var(--border);padding-top:20px}.result h2{font-size:22px}
.top-verdict{margin:14px 0;padding:12px 16px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);line-height:1.6}
.top-verdict p{margin:4px 0 0;font-variant-numeric:tabular-nums}
.top-verdict-hint{color:var(--muted);font-size:.88em;margin-left:4px}
.failed-box{display:grid;gap:10px}
.failed-actions{display:flex;flex-wrap:wrap;gap:12px;align-items:center}
.action-link{display:inline-flex;align-items:center;min-height:40px;padding:6px 14px;border-radius:8px;background:var(--action-bg,var(--accent));color:#fff;font-weight:600;text-decoration:none}
.action-link.secondary{background:transparent;color:var(--accent);border:1px solid var(--border)}
.ineligible-note{color:var(--muted);font-size:13px}
svg{display:block;width:100%;max-width:700px;height:auto;margin:12px 0}table{width:100%;border-collapse:collapse;max-width:700px;text-align:left;font-variant-numeric:tabular-nums}caption{text-align:left;color:var(--muted);padding:10px 0}th,td{padding:12px;border-bottom:1px solid var(--border)}.table-scroll{overflow:auto}details{margin-top:18px}summary{cursor:pointer;padding:8px 0}dt{font-weight:600}dd{margin:2px 0 12px;overflow-wrap:anywhere;color:var(--muted)}.record-trade{display:inline-flex;align-items:center;min-height:44px;padding:6px 14px;border-radius:8px;border:1px solid transparent;background:var(--action-bg,var(--accent));color:#fff;font:inherit;font-weight:600;cursor:pointer}.record-trade.order-trade{background:var(--surface);color:var(--accent);border-color:var(--accent)}.record-trade:focus-visible{outline:2px solid var(--ink);outline-offset:2px}.hidden-note{color:var(--muted);font-size:14px}
</style>
