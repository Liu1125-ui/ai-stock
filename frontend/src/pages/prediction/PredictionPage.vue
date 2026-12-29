<script setup lang="ts">
import {HK_RIDGE_ID} from "../../api/hkForecast"
import PredictionExample from "./PredictionExample.vue"
import PageState from '../../components/PageState.vue'
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute} from 'vue-router'
import {analysisReturn,listReturn} from '../../router/listContext'
import {ApiError} from '../../api/auth'
import {instrument,type Summary} from '../../api/market'
import {useAuthStore} from '../../stores/auth'
import {publishedModels,supportsFiveDayPrediction,createPrediction,prediction,type PublishedModel,type PredictionInput,type PredictionRecord} from '../../api/predictions'
import PredictionResult from './PredictionResult.vue'
import {summarizeModelEvaluation,type ModelEvaluationSummary} from './modelEvaluationSummary'

const route=useRoute()
const auth=useAuthStore()
const models=ref<PublishedModel[]>([])
const market=ref<Summary|null>(null)
const selected=ref('')
const error=ref('')
const catalogError=ref('')
const marketError=ref('')
const busy=ref(false)
const loading=ref(false)
const record=ref<PredictionRecord|null>(null)
const pending=ref<PredictionInput|null>(null)
const pendingId=ref<string|null>(null)

const stock=computed(()=>String(route.params.id||''))
const hk=computed(()=>/^HK[0-9]{5}$/.test(stock.value))
const quoteOnly=computed(()=>!hk.value&&Boolean(stock.value)&&!/^(SH|SZ)[0-9]{6}$/.test(stock.value))
const owner=computed(()=>auth.profile?.userId||'')
const supported=computed(()=>{
  const choices=models.value.filter(model=>supportsFiveDayPrediction(model,stock.value))
  const native=choices.filter(model=>model.instruments.includes(stock.value))
  return native.length?native:choices
})
const selectedModel=computed(()=>supported.value.find(model=>model.modelId===selected.value))
const experimental=computed(()=>selectedModel.value?.experimentalInstruments?.includes(stock.value)===true)
const evaluationSummary=computed(()=>selectedModel.value&&!experimental.value?summarizeModelEvaluation(selectedModel.value,stock.value):null)
const marketBlocked=computed(()=>hk.value?market.value?.forecastReadiness!=="READY":market.value?.state==='NO_DATA'||market.value?.state==='UNAVAILABLE')
const canSubmit=computed(()=>!quoteOnly.value&&!!owner.value&&!busy.value&&(!!pending.value||!loading.value&&!marketBlocked.value&&!!selectedModel.value))
const returnTarget=computed(()=>listReturn(route.query.from)||analysisReturn(route.query.from,stock.value)||{path:'/market/'+stock.value})
const marketNote=computed(()=>{
 if(marketError.value)return '行情摘要读取失败，发起后服务端会核对实际输入。'
 if(hk.value)return marketBlocked.value?"请加入自选，等待最近60个港股交易日的日线及交易日历补齐。":"最近60个港股交易日的收盘价已就绪。"
 const summary=market.value
 if(!summary)return '已发布行情待核对。'
 if(summary.state==='NO_DATA')return '暂无已发布行情，请等待行情更新后重新检查。'
 if(summary.state==='UNAVAILABLE')return '已发布行情暂不可用，请稍后重新检查。'
 if(summary.freshness==='FRESH')return '已有日线，近期覆盖已核验。'
 if(summary.freshness==='STALE')return '行情摘要显示缺少预期交易日，服务端会核对实际输入窗口。'
 return '交易日历覆盖待确认，服务端会核对实际输入窗口。'
})
function formatPercent(value:string|number,digits=4){const parsed=Number(value);return Number.isFinite(parsed)?(100*parsed).toFixed(digits)+'%':'未记录'}
function comparisonText(summary:ModelEvaluationSummary){return summary.comparison==='BELOW'?'低于基线':summary.comparison==='ABOVE'?'高于基线':summary.comparison==='EQUAL'?'与基线相同':''}

let turn=0
let timer:ReturnType<typeof setTimeout>|undefined
let inFlight:{id:string;token:number;request:Promise<void>}|undefined
function storageKey(){return ['aistock','prediction-request',owner.value,stock.value].join(':')}
function remember(){
 if(!owner.value)return
 try{
  if(pending.value)sessionStorage.setItem(storageKey(),JSON.stringify({...pending.value,predictionId:pendingId.value}))
  else sessionStorage.removeItem(storageKey())
 }catch{}
}
function restore(){
 if(!owner.value)return null
 try{
  const raw=sessionStorage.getItem(storageKey())
  if(!raw)return null
  const saved=JSON.parse(raw) as PredictionInput & {predictionId?:string}
  if(saved.instrumentId!==stock.value||saved.horizon!==5||typeof saved.operationId!=='string'||!/^[a-f0-9-]{36}$/.test(saved.operationId)||typeof saved.modelId!=='string')return null
  if(hk.value&&saved.modelId!==HK_RIDGE_ID)return null
  pendingId.value=typeof saved.predictionId==='string'&&/^[a-f0-9-]{36}$/i.test(saved.predictionId)?saved.predictionId:null
  return {operationId:saved.operationId,modelId:saved.modelId,instrumentId:saved.instrumentId,horizon:5}
 }catch{return null}
}
async function loadChecks(){
 const token=turn
 loading.value=true
 catalogError.value=''
 marketError.value=''
 const [catalog,quote]=await Promise.allSettled([hk.value?Promise.resolve({items:[{modelId:HK_RIDGE_ID,artifactId:"hk-raw-ridge-v1",instruments:[stock.value],window:60,horizon:5,featureDefinition:"RAW",trainingCutoff:"",recommended:false}]}):publishedModels(),instrument(stock.value)])
 if(token!==turn)return
 if(catalog.status==='fulfilled'){
  models.value=catalog.value.items
  selected.value=pending.value?.modelId||selectedModel.value?.modelId||supported.value.find(model=>model.recommended)?.modelId||supported.value[0]?.modelId||''
 }else{
  models.value=[]
  catalogError.value=(catalog.reason as Error).message
 }
 if(quote.status==='fulfilled')market.value=quote.value.summary
 else{
  market.value=null
  marketError.value=(quote.reason as Error).message
 }
 loading.value=false
}
function load(){
 const token=++turn
 clearTimeout(timer)
 busy.value=false
 record.value=null
 error.value=''
 models.value=[]
 market.value=null
 selected.value=''
 pendingId.value=null
 pending.value=null
 loading.value=false
 if(quoteOnly.value)return
 pending.value=restore()
 if(pendingId.value)void poll(pendingId.value,token)
 void loadChecks()
}
function follow(value:PredictionRecord,token:number){
 if(token!==turn)return
 clearTimeout(timer)
 record.value=value
 error.value=''
 if(value.state==='RUNNING'){
  window.dispatchEvent(new CustomEvent('stock:waiting',{detail:value.predictionId}))
  pendingId.value=value.predictionId
  remember()
  timer=setTimeout(()=>void poll(value.predictionId,token),3000)
 }else{
  pending.value=null
  pendingId.value=null
  remember()
 }
}
function poll(id:string,token:number){
 if(inFlight?.id===id&&inFlight.token===token)return inFlight.request
 const request=prediction(id).then(value=>follow(value,token)).catch((cause:Error)=>{
  if(token===turn)error.value='查询原预测状态失败。'+cause.message
 }).finally(()=>{if(inFlight?.request===request)inFlight=undefined})
 inFlight={id,token,request}
 return request
}

async function submit(){
 if(!canSubmit.value)return
 const token=turn
 const originalId=pendingId.value
 clearTimeout(timer)
 busy.value=true
 error.value=''
 try{
  if(originalId){
   await poll(originalId,token)
   return
  }
  record.value=null
  if(!pending.value){
   pending.value={operationId:crypto.randomUUID(),modelId:selected.value,instrumentId:stock.value,horizon:5}
   remember()
  }
  follow(await createPrediction({...pending.value}),token)
 }catch(cause){
  if(token!==turn)return
  if(cause instanceof ApiError&&[400,404,409,413,422].includes(cause.status)){
   pending.value=null
   remember()
   error.value=cause.message
  }else error.value=(cause as Error).message+'。结果尚未确认，重试会复用原请求编号。'
 }finally{if(token===turn)busy.value=false}
}

onMounted(load)
watch([stock,owner],load)
onUnmounted(()=>{turn++;clearTimeout(timer)})
</script>

<template>
  <main class="account-wrap">
    <section class="account-card wide">
      <router-link :to="returnTarget">{{ returnTarget.path==='/watchlist'?'← 返回自选股':returnTarget.path==='/'?'← 返回行情':'← 返回行情分析' }}</router-link>
      <h1>{{ stock }} · 五交易日预测</h1><PredictionExample/>
      <template v-if="quoteOnly">
        <PageState kind="empty" message="该标的暂不支持五日预测。"/>
        <router-link class="quote-return" :to="'/market/'+stock">查看行情</router-link>
      </template>
      <template v-else>
      <p v-if="hk" class="model-boundary">港股五日预测（实验） · 用该股最近 60 个交易日的未复权收盘价分别拟合五个期限的岭回归。除权、派息会影响结果，尚未验证优于收盘价不变，仅供研究。</p>
      <p v-else class="hint">使用已发布的 Transformer 模型。预测原点和之后五个交易日的日期由服务端核验后随结果保存。</p>
      <p v-if="!hk" class="model-boundary" role="note">预测基于历史日线和已发布模型。历史评价中模型并非在每个样本都优于价格不变基线，系统不承诺准确率或收益；结果仅供辅助分析，不构成投资建议。</p>

      <section aria-labelledby="prediction-ready-heading" class="readiness">
        <h2 id="prediction-ready-heading">预测准备</h2>
        <PageState v-if="loading" kind="loading" message="正在检查已发布模型和行情…"/>
        <template v-else>
          <PageState v-if="catalogError" kind="error" :message="'读取模型目录失败。'+catalogError"/>
          <template v-else-if="!supported.length">
            <PageState kind="empty" message="暂无已发布且支持此股票的五日模型。管理员审核后才能发起新的预测。"/>
            <p class="empty-action"><router-link :to="{path:'/',hash:'#stock-query'}">搜索其他股票</router-link></p>
          </template>
          <p class="market-check" :class="{'blocked':marketBlocked}">
            <strong>行情</strong> {{ marketNote }} <span v-if="market?.lastTradeDate">已发布日线截至 {{ market.lastTradeDate }}。</span>
          </p>
        </template>
        <el-form label-position="top" @submit.prevent="submit">
          <el-form-item v-if="!hk" label="预测模型">
            <el-select v-model="selected" :disabled="loading||busy||!!pending" placeholder="请选择已发布模型" aria-label="预测模型">
              <el-option v-for="(model,index) in supported" :key="model.modelId" :value="model.modelId" :label="(experimental?'通用 Transformer（实验）':model.recommended?'推荐模型':'备选模型 '+(index+1))+' · 预测未来 5 个交易日'"/>
            </el-select>
            <p v-if="experimental" role="note">实验性跨股票预测，使用已发布的三股共享模型。提交时检查最近 60 个交易日及复权数据，尚未证明稳定优于收盘价不变基线。</p>
          </el-form-item>
          <section v-if="!hk&&selectedModel" class="evaluation-summary" data-test="model-evaluation-summary" aria-labelledby="model-evaluation-heading">
            <h3 id="model-evaluation-heading">模型评价摘要</h3>
            <template v-if="evaluationSummary">
              <p class="evaluation-scope">{{ evaluationSummary.scopeLabel }}<template v-if="evaluationSummary.periodFrom && evaluationSummary.periodThrough"> · 评价期 {{ evaluationSummary.periodFrom }} 至 {{ evaluationSummary.periodThrough }}</template></p>
              <dl class="evaluation-metrics">
                <div><dt>样本数</dt><dd>{{ evaluationSummary.sampleCount===null?'未记录':`${evaluationSummary.sampleCount} ${evaluationSummary.sampleUnit}` }}</dd></div>
                <div><dt>相对 MAE</dt><dd>{{ formatPercent(evaluationSummary.relativeMae,4) }}</dd></div>
                <div><dt>价格不变基线 MAE</dt><dd>{{ formatPercent(evaluationSummary.baselineMae,4) }}</dd></div>
                <div><dt>相对基线改善</dt><dd>{{ evaluationSummary.relativeImprovement===null?'无法按比例计算':formatPercent(evaluationSummary.relativeImprovement,2) }} <span v-if="evaluationSummary.comparison!=='UNKNOWN'" class="comparison">{{ comparisonText(evaluationSummary) }}</span></dd></div>
              </dl>
              <p class="evaluation-date">评价日期：<template v-if="evaluationSummary.evaluationDate"><time :datetime="evaluationSummary.evaluationDate">{{ evaluationSummary.evaluationDate }}</time>（{{ evaluationSummary.dateLabel }}）</template><template v-else>未记录</template></p>
              <p class="hint">{{ evaluationSummary.note }}</p>
            </template>
            <p v-else class="hint">该模型或当前股票暂无可展示的历史评价摘要；请结合模型依据和预测验证记录判断。</p>
          </section>
          <details v-if="!hk&&selectedModel" style="overflow-wrap:anywhere">
            <summary>查看版本依据</summary>
            <p>模型制品：{{selectedModel.artifactId}} · 版本编号：{{selectedModel.modelId}}</p>
            <p>训练截止：{{selectedModel.trainingCutoff}} · 输入窗口：{{selectedModel.window}} 个交易日</p>
          </details>
          <p v-if="!hk&&selectedModel" class="hint">所选模型需要最近 {{ selectedModel.window }} 个交易日的输入。发起后还会核对复权数据和目标交易日历。</p>
          <div class="prediction-actions">
            <el-button data-test="predict" native-type="submit" type="primary" :disabled="!canSubmit" :loading="busy" @click.prevent="submit">
              {{ pendingId?'查询原预测状态':busy?'正在提交':pending?'用原编号重试':'发起五日预测' }}
            </el-button>
            <router-link v-if="pendingId||record" :to="{path:'/predictions',query:{predictionId:pendingId||record?.predictionId}}">查看本次预测</router-link>
            <router-link to="/predictions">全部预测记录</router-link>
            <el-button v-if="!pending" :disabled="busy||loading" @click="loadChecks">重新检查条件</el-button>
          </div>
        </el-form>
      </section>

      <PageState v-if="busy" kind="loading" :message="pendingId?'正在查询原预测状态…':'正在准备预测输入并计算，完成后自动保存。'"/>
      <PageState v-else-if="pending&&(!record||error)" kind="pending" :message="error || (pendingId?'正在恢复原预测记录，可查询原预测状态。':'原预测请求的结果待确认。可使用原编号重试或查看本人记录。')"/>
      <PageState v-else-if="error" kind="error" :message="error"/>
      <PredictionResult v-if="record" :record="record"/>
      </template>
    </section>
  </main>
</template>

<style scoped>
.readiness{border:1px solid var(--border);border-radius:10px;padding:16px}
.readiness h2{margin:0 0 12px}
.market-check{margin:0 0 16px;color:var(--muted)}
.market-check strong{color:var(--ink);margin-inline-end:6px}
.market-check.blocked{color:light-dark(#9b351c,#ffabab)}
.prediction-actions{display:flex;gap:8px 16px;align-items:center;flex-wrap:wrap}
.prediction-actions a,.quote-return{display:inline-flex;align-items:center;min-height:44px}
.el-select{width:100%;max-width:680px}
.el-button{min-height:44px;margin-left:0}
.model-boundary{margin:0 0 16px;padding:10px 12px;border-inline-start:3px solid var(--accent);background:var(--canvas);color:var(--muted);font-size:14px;line-height:1.6;overflow-wrap:anywhere}
.evaluation-summary{margin:8px 0 14px;padding:12px 14px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);font-size:14px}
.evaluation-summary h3{margin:0 0 4px;font-size:15px}
.evaluation-scope{margin:0 0 8px;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
.evaluation-metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,150px),1fr));gap:8px 14px;margin:0}
.evaluation-metrics div{min-width:0}
.evaluation-metrics dt{font-size:12px;color:var(--muted)}
.evaluation-metrics dd{margin:2px 0 0;font-weight:600;font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.comparison{display:inline-block;padding:1px 6px;border:1px solid var(--border);border-radius:999px;background:var(--surface);font-size:12px;font-weight:500;color:var(--muted);white-space:nowrap}
.evaluation-date{margin:8px 0 0;font-size:13px;color:var(--muted);overflow-wrap:anywhere}
.evaluation-summary .hint{margin:6px 0 0;line-height:1.6}
.empty-action{margin:0 0 12px}
.empty-action a{font-weight:600}
</style>
