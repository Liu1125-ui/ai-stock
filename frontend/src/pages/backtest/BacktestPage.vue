<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import {ApiError} from '../../api/auth'
import {
  backtestRun,backtestRuns,backtestStrategies,compareBacktests,createBacktestStrategy,runBacktest,
  type BacktestResult,type BacktestStrategy,type BacktestSummary,type Comparison,
} from '../../api/backtest'
import {listStrategies as listCustomStrategies,type StrategySummary as CustomStrategySummary} from '../../api/strategies'
import {useAuthStore} from '../../stores/auth'
import EquityChart from './EquityChart.vue'
import {compareRuleLabel,executionRuleLabel,feePpmLabel,humanizeBacktestWarning,marketVersionLabel} from '../../components/versionLabel'
import {
  EMPTY_FORM,KIND_LABEL,formatFenToYuan,toStrategyForm,toStrategyInput,validateStrategyForm,winRateLabel,
  type FormError,type StrategyForm,
} from './backtestForm'

const auth=useAuthStore()
const form=ref<StrategyForm>({...EMPTY_FORM})
const strategies=ref<BacktestStrategy[]>([])
const customStrategies=ref<CustomStrategySummary[]>([])
const runs=ref<BacktestSummary[]>([])
const result=ref<BacktestResult|null>(null)
const comparison=ref<Comparison|null>(null)
const selectedRuns=ref<string[]>([])
const loading=ref(false)
const creating=ref(false)
const running=ref(false)
const comparing=ref(false)
const detailBusy=ref(false)
const error=ref('')
const formErrors=ref<FormError[]>([])
const errorMessages=computed(()=>formErrors.value.map(item=>item.message))
const invalid=(field:keyof StrategyForm)=>formErrors.value.some(item=>item.field===field)
const runError=ref('')
const compareError=ref('')
const detailError=ref('')
const pendingRun=ref<{runId:string;strategyId:string}|null>(null)
let generation=0

const selectedCount=computed(()=>selectedRuns.value.length)
const canCompare=computed(()=>selectedCount.value>=2&&selectedCount.value<=4&&!comparing.value)
const metrics=computed(()=>result.value?.metrics??null)

function message(value:unknown){
  if(value instanceof ApiError){
    if(value.status===401)return '请先登录后再使用策略回测。'
    if(value.status===503)return '行情服务暂不可用，本次回测未保存，请稍后重试。'
    if(value.status===404)return '该记录不存在或不属于当前账号。'
  }
  return value instanceof Error?value.message:'操作暂未完成。'
}

function resetAll(){
  form.value={...EMPTY_FORM}
  strategies.value=[]
  runs.value=[]
  result.value=null
  comparison.value=null
  selectedRuns.value=[]
  pendingRun.value=null
  loading.value=false
  creating.value=false
  running.value=false
  comparing.value=false
  detailBusy.value=false
  error.value=''
  formErrors.value=[]
  runError.value=''
  compareError.value=''
  detailError.value=''
}

async function loadAll(){
  if(loading.value)return
  const current=generation
  loading.value=true
  error.value=''
  try {
    const [strategyList,runList,customList]=await Promise.all([
      backtestStrategies(),
      backtestRuns(),
      listCustomStrategies().catch(()=>[]),
    ])
    if(current!==generation)return
    strategies.value=strategyList.items
    runs.value=runList.items
    customStrategies.value=customList
  } catch(reason){if(current===generation)error.value=message(reason)}
  finally {if(current===generation)loading.value=false}
}

async function createStrategy(){
  if(creating.value)return
  const problems=validateStrategyForm(form.value)
  formErrors.value=problems
  if(problems.length)return
  const current=generation
  creating.value=true
  error.value=''
  try {
    const created=await createBacktestStrategy(toStrategyInput(form.value,crypto.randomUUID()))
    if(current!==generation)return
    formErrors.value=[]
    form.value={...EMPTY_FORM}
    strategies.value=[created,...strategies.value.filter(item=>item.strategyId!==created.strategyId)]
  } catch(reason){
    if(current===generation)error.value=message(reason)
  } finally {if(current===generation)creating.value=false}
}

function fillForm(strategy:BacktestStrategy){
  form.value=toStrategyForm(strategy)
  formErrors.value=[]
}

async function run(strategy:BacktestStrategy){
  if(running.value)return
  const current=generation
  const reuse=pendingRun.value&&pendingRun.value.strategyId===strategy.strategyId?pendingRun.value:null
  const runId=reuse?reuse.runId:crypto.randomUUID()
  pendingRun.value={runId,strategyId:strategy.strategyId}
  running.value=true
  runError.value=''
  try {
    const data=await runBacktest(runId,strategy.strategyId)
    if(current!==generation)return
    pendingRun.value=null
    result.value=data
    comparison.value=null
    detailError.value=''
    await loadAll()
  } catch(reason){
    if(current!==generation)return
    if(reason instanceof ApiError&&[400,401,403,404,409,413,422].includes(reason.status))pendingRun.value=null
    runError.value=message(reason)
  } finally {if(current===generation)running.value=false}
}

async function openRun(runId:string){
  if(detailBusy.value)return
  const current=generation
  detailBusy.value=true
  detailError.value=''
  try {
    const data=await backtestRun(runId)
    if(current!==generation)return
    result.value=data
  } catch(reason){if(current===generation)detailError.value=message(reason)}
  finally {if(current===generation)detailBusy.value=false}
}

function toggleRun(runId:string){
  if(selectedRuns.value.includes(runId))selectedRuns.value=selectedRuns.value.filter(id=>id!==runId)
  else if(selectedRuns.value.length<4)selectedRuns.value=[...selectedRuns.value,runId]
}

async function compare(){
  if(!canCompare.value)return
  const current=generation
  comparing.value=true
  compareError.value=''
  try {
    const data=await compareBacktests([...selectedRuns.value])
    if(current!==generation)return
    comparison.value=data
  } catch(reason){if(current===generation)compareError.value=message(reason)}
  finally {if(current===generation)comparing.value=false}
}

const date=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
const sideLabel=(side:'BUY'|'SELL')=>side==='BUY'?'买入':'卖出'
const statusLabel=(status:'EXECUTED'|'SKIPPED')=>status==='EXECUTED'?'已成交':'未成交'
const pnl=(value:number|null)=>value===null?'—':formatFenToYuan(value)
const percent=(value:string)=>value+'%'
const listingStatusLabel=(value:string)=>value==='ACTIVE'?'存续（ACTIVE）':value==='DELISTED'?'已退市（DELISTED）':'未知（UNKNOWN）'

watch(()=>auth.profile?.userId,user=>{
  generation++
  resetAll()
  if(user)void loadAll()
},{immediate:true})

onUnmounted(()=>{generation++})
</script>

<template>
  <main class="backtest-page">
    <h1>策略回测</h1>
    <p class="page-hint">历史回测只使用已归档的日线行情，按固定成交规则计算，不构成投资建议，也不代表未来表现。</p>

    <section class="card" aria-labelledby="strategy-form-heading">
      <h2 id="strategy-form-heading">新建策略</h2>
      <form class="strategy-form" @submit.prevent="createStrategy">
        <div class="field">
          <label for="bt-name">策略名称</label>
          <input id="bt-name" v-model="form.name" type="text" maxlength="40" autocomplete="off" :aria-invalid="invalid('name')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-kind">策略类型</label>
          <select id="bt-kind" v-model="form.kind" :aria-invalid="invalid('kind')" aria-describedby="bt-form-errors">
            <option value="BUY_HOLD">买入持有</option>
            <option value="DUAL_MA">双均线</option>
            <option value="MACD_CROSS">MACD 趋势交叉（12/26/9）</option>
            <option value="RSI_REVERSION">RSI 超卖超买（14/30/70）</option>
            <option value="BOLL_BREAK">布林带反转（20/2）</option>
            <option value="CUSTOM_STRATEGY">自定义策略回放</option>
          </select>
        </div>
        <div v-if="form.kind==='CUSTOM_STRATEGY'" class="field">
          <label for="bt-source-strategy">关联投资策略</label>
          <select id="bt-source-strategy" v-model="form.sourceStrategyId">
            <option value="">请选择已保存策略</option>
            <option v-for="cs in customStrategies" :key="cs.strategyId" :value="cs.strategyId">{{cs.name}}（v{{cs.currentVersion}}）</option>
          </select>
        </div>
        <div class="field">
          <label for="bt-instrument">标的代码</label>
          <input id="bt-instrument" v-model="form.instrumentId" type="text" placeholder="SH600030" autocomplete="off" :aria-invalid="invalid('instrumentId')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-start">开始日期</label>
          <input id="bt-start" v-model="form.startDate" type="date" :aria-invalid="invalid('startDate')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-end">结束日期</label>
          <input id="bt-end" v-model="form.endDate" type="date" :aria-invalid="invalid('endDate')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-capital">初始资金（元）</label>
          <input id="bt-capital" v-model="form.initialCapitalYuan" type="text" inputmode="decimal" placeholder="100000.00" autocomplete="off" :aria-invalid="invalid('initialCapitalYuan')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-commission">佣金（万分之几）</label>
          <input id="bt-commission" v-model="form.commissionWan" type="text" inputmode="decimal" autocomplete="off" :aria-invalid="invalid('commissionWan')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-min-commission">最低佣金（元）</label>
          <input id="bt-min-commission" v-model="form.minCommissionYuan" type="text" inputmode="decimal" autocomplete="off" :aria-invalid="invalid('minCommissionYuan')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-stamp">印花税（千分之几，仅卖出）</label>
          <input id="bt-stamp" v-model="form.stampQian" type="text" inputmode="decimal" autocomplete="off" :aria-invalid="invalid('stampQian')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-transfer">过户费（万分之几）</label>
          <input id="bt-transfer" v-model="form.transferWan" type="text" inputmode="decimal" autocomplete="off" :aria-invalid="invalid('transferWan')" aria-describedby="bt-form-errors">
        </div>
        <div class="field">
          <label for="bt-slippage">滑点（万分之几）</label>
          <input id="bt-slippage" v-model="form.slippageWan" type="text" inputmode="decimal" autocomplete="off" :aria-invalid="invalid('slippageWan')" aria-describedby="bt-form-errors">
        </div>
        <template v-if="form.kind==='DUAL_MA'">
          <div class="field">
            <label for="bt-short">短期均线窗口（日）</label>
            <input id="bt-short" v-model="form.shortWindow" type="text" inputmode="numeric" autocomplete="off" :aria-invalid="invalid('shortWindow')" aria-describedby="bt-form-errors">
          </div>
          <div class="field">
            <label for="bt-long">长期均线窗口（日）</label>
            <input id="bt-long" v-model="form.longWindow" type="text" inputmode="numeric" autocomplete="off" :aria-invalid="invalid('longWindow')" aria-describedby="bt-form-errors">
          </div>
        </template>
        <div class="field">
          <label for="bt-sl">固定止损 %（选填）</label>
          <input id="bt-sl" v-model="form.stopLossPct" type="text" inputmode="decimal" placeholder="例如 8" autocomplete="off">
        </div>
        <div class="field">
          <label for="bt-tp">固定止盈 %（选填）</label>
          <input id="bt-tp" v-model="form.takeProfitPct" type="text" inputmode="decimal" placeholder="例如 20" autocomplete="off">
        </div>
        <div class="field">
          <label for="bt-ts">移动止损 %（选填）</label>
          <input id="bt-ts" v-model="form.trailingStopPct" type="text" inputmode="decimal" placeholder="例如 10" autocomplete="off">
        </div>
        <div class="field">
          <label for="bt-pos">单次仓位 %（默认 100）</label>
          <input id="bt-pos" v-model="form.positionRatioPct" type="text" inputmode="decimal" placeholder="10–100" autocomplete="off">
        </div>
        <button type="submit" :disabled="creating">{{creating?'正在保存…':'保存策略'}}</button>
      </form>
      <ul v-if="errorMessages.length" id="bt-form-errors" class="errors" role="alert">
        <li v-for="item in errorMessages" :key="item">{{item}}</li>
      </ul>
      <p v-if="error" role="alert">{{error}}</p>
    </section>

    <section class="card" aria-labelledby="strategy-list-heading" :aria-busy="loading">
      <h2 id="strategy-list-heading">我的策略</h2>
      <button type="button" :disabled="loading" @click="loadAll">刷新列表</button>
      <p v-if="loading" role="status">正在加载策略与回测记录…</p>
      <p v-else-if="!strategies.length">暂无策略，先在上方保存一条。</p>
      <ul v-else class="item-list">
        <li v-for="strategy in strategies" :key="strategy.strategyId">
          <div class="item-main">
            <strong>{{strategy.name}}</strong>
            <span>{{KIND_LABEL[strategy.kind]}} · {{strategy.instrumentId}} · {{strategy.startDate}} 至 {{strategy.endDate}}</span>
            <span>初始资金 {{formatFenToYuan(strategy.initialCapitalFen)}} 元 · 佣金 {{feePpmLabel(strategy.fees.commissionPpm)}} · 印花税 {{feePpmLabel(strategy.fees.stampPpm)}} · 滑点 {{feePpmLabel(strategy.fees.slippagePpm)}}</span>
            <span v-if="strategy.kind==='DUAL_MA'">短期 {{strategy.parameters.shortWindow}} 日 · 长期 {{strategy.parameters.longWindow}} 日</span>
          </div>
          <div class="item-actions">
            <button type="button" @click="fillForm(strategy)">填入表单</button>
            <button type="button" :disabled="running" @click="run(strategy)">
              {{running&&pendingRun?.strategyId===strategy.strategyId?'正在回测…':pendingRun?.strategyId===strategy.strategyId?'用原编号重试':'运行回测'}}
            </button>
          </div>
        </li>
      </ul>
      <p v-if="runError" role="alert">{{runError}}</p>
      <p v-if="pendingRun" class="hint">待确认回测编号 {{pendingRun.runId}}，可点击「用原编号重试」继续查询或重跑。</p>
    </section>

    <section class="card" aria-labelledby="runs-heading">
      <h2 id="runs-heading">历史回测</h2>
      <p v-if="!runs.length&&!loading">暂无回测记录。</p>
      <template v-else>
        <div class="table-wrap" role="region" aria-label="历史回测列表" tabindex="0">
          <table>
            <thead>
              <tr>
                <th scope="col">对比</th><th scope="col">策略</th><th scope="col">标的</th><th scope="col">区间</th>
                <th scope="col">期末权益（元）</th><th scope="col">总收益率</th><th scope="col">最大回撤</th>
                <th scope="col">总费用（元）</th><th scope="col">交易笔数</th><th scope="col">胜率</th>
                <th scope="col">回测时间</th><th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in runs" :key="item.runId">
                <td>
                  <input type="checkbox" :id="'bt-compare-'+item.runId" :checked="selectedRuns.includes(item.runId)"
                    :disabled="!selectedRuns.includes(item.runId)&&selectedRuns.length>=4"
                    :aria-label="'选择 '+item.name+' 参与对比'" @change="toggleRun(item.runId)">
                </td>
                <th scope="row">{{item.name}}</th>
                <td>{{item.instrumentId}}</td>
                <td>{{item.startDate}} 至 {{item.endDate}}</td>
                <td>{{formatFenToYuan(item.finalEquityFen)}}</td>
                <td>{{percent(item.totalReturnPercent)}}</td>
                <td>{{percent(item.maxDrawdownPercent)}}</td>
                <td>{{formatFenToYuan(item.totalFeesFen)}}</td>
                <td>{{item.tradeCount}}</td>
                <td>{{winRateLabel(item.winRatePercent)}}</td>
                <td>{{date(item.createdAt)}}</td>
                <td><button type="button" :disabled="detailBusy" @click="openRun(item.runId)">查看分析</button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="compare-bar">
          <button type="button" :disabled="!canCompare" @click="compare">
            {{comparing?'正在对比…':'对比所选回测（2 至 4 条）'}}
          </button>
          <span class="hint">已选 {{selectedCount}} 条。</span>
        </div>
      </template>
      <p v-if="compareError" role="alert">{{compareError}}</p>
    </section>

    <section v-if="comparison" class="card" aria-labelledby="compare-heading">
      <h2 id="compare-heading">多策略对比</h2>
      <p class="hint">{{comparison.notice}}</p>
      <div v-if="!comparison.comparable&&comparison.differences.length" class="table-wrap" role="region" aria-label="口径差异" tabindex="0">
        <table>
          <caption>口径差异</caption>
          <thead>
            <tr><th scope="col">差异项</th><th v-for="row in comparison.rows" :key="row.runId" scope="col">{{row.name}}</th></tr>
          </thead>
          <tbody>
            <tr v-for="difference in comparison.differences" :key="difference.field">
              <th scope="row">{{difference.label}}</th>
              <td v-for="row in comparison.rows" :key="row.runId">{{difference.values[row.runId]??'—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="table-wrap" role="region" aria-label="对比结果" tabindex="0">
        <table>
          <caption>对比结果</caption>
          <thead>
            <tr>
              <th scope="col">名次</th><th scope="col">策略</th><th scope="col">类型</th><th scope="col">标的</th>
              <th scope="col">区间</th><th scope="col">初始资金（元）</th><th scope="col">期末权益（元）</th>
              <th scope="col">总收益率</th><th scope="col">最大回撤</th><th scope="col">总费用（元）</th>
              <th scope="col">交易笔数</th><th scope="col">胜率</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in comparison.rows" :key="row.runId">
              <th scope="row">{{row.rank===null?'不排名':row.rank}}</th>
              <td>{{row.name}}</td>
              <td>{{KIND_LABEL[row.kind]}}</td>
              <td>{{row.instrumentId}}</td>
              <td>{{row.startDate}} 至 {{row.endDate}}</td>
              <td>{{formatFenToYuan(row.initialCapitalFen)}}</td>
              <td>{{formatFenToYuan(row.finalEquityFen)}}</td>
              <td>{{percent(row.totalReturnPercent)}}</td>
              <td>{{percent(row.maxDrawdownPercent)}}</td>
              <td>{{formatFenToYuan(row.totalFeesFen)}}</td>
              <td>{{row.tradeCount}}</td>
              <td>{{winRateLabel(row.winRatePercent)}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="hint" :title="comparison.ruleVersion">对比口径：{{compareRuleLabel(comparison.ruleVersion)}}。</p>
    </section>

    <section class="card" aria-labelledby="result-heading" :aria-busy="detailBusy">
      <h2 id="result-heading">回测分析</h2>
      <p v-if="detailError" role="alert">{{detailError}}</p>
      <p v-if="!result">选择一条回测记录查看净值、回撤、费用、交易明细与逐笔复算。</p>
      <template v-else>
        <p class="result-title">
          <strong>{{result.strategy.name}}</strong> · {{KIND_LABEL[result.strategy.kind]}} · {{result.strategy.instrumentId}} ·
          {{result.strategy.startDate}} 至 {{result.strategy.endDate}} · 回测于 {{date(result.createdAt)}}
        </p>
        <ul v-if="result.warnings.length" class="warnings" role="status">
          <li v-for="warning in result.warnings" :key="warning">{{humanizeBacktestWarning(warning)}}</li>
        </ul>
        <dl v-if="metrics" class="metrics">
          <div><dt>初始资金</dt><dd>{{formatFenToYuan(metrics.initialCapitalFen)}} 元</dd></div>
          <div><dt>期末权益</dt><dd>{{formatFenToYuan(metrics.finalEquityFen)}} 元</dd></div>
          <div><dt>总收益率</dt><dd>{{percent(metrics.totalReturnPercent)}}</dd></div>
          <div><dt>期末净值</dt><dd>{{metrics.finalNav}}</dd></div>
          <div><dt>最大回撤</dt><dd>{{percent(metrics.maxDrawdownPercent)}}</dd></div>
          <div><dt>总费用</dt><dd>{{formatFenToYuan(metrics.totalFeesFen)}} 元</dd></div>
          <div><dt>期末现金</dt><dd>{{formatFenToYuan(metrics.finalCashFen)}} 元</dd></div>
          <div><dt>期末持仓</dt><dd>{{metrics.finalPositionQty}} 股 · 市值 {{formatFenToYuan(metrics.finalPositionValueFen)}} 元</dd></div>
          <div><dt>交易笔数</dt><dd>{{metrics.tradeCount}}</dd></div>
          <div><dt>平仓笔数</dt><dd>{{metrics.closedTradeCount}}（盈 {{metrics.winCount}} · 亏 {{metrics.lossCount}} · 平 {{metrics.flatCount}}）</dd></div>
          <div><dt>胜率</dt><dd>{{winRateLabel(metrics.winRatePercent)}}</dd></div>
          <div v-if="metrics.annualizedReturnPercent"><dt>年化收益率</dt><dd>{{percent(metrics.annualizedReturnPercent)}}</dd></div>
          <div v-if="metrics.sharpeRatio"><dt>夏普比率（rf=0%）</dt><dd>{{metrics.sharpeRatio}}</dd></div>
          <div v-if="metrics.profitLossRatio"><dt>盈亏比</dt><dd>{{metrics.profitLossRatio}}</dd></div>
          <div v-if="metrics.maxDrawdownDurationDays!=null"><dt>最大回撤持续</dt><dd>{{metrics.maxDrawdownDurationDays}} 个交易日</dd></div>
          <div v-if="metrics.feeDragPercent"><dt>费用损耗占比</dt><dd>{{percent(metrics.feeDragPercent)}}</dd></div>
          <div v-if="result.benchmarkReturnPercent"><dt>沪深300 同期</dt><dd>{{percent(result.benchmarkReturnPercent)}}</dd></div>
          <div v-if="result.excessReturnPercent"><dt>超额收益</dt><dd>{{percent(result.excessReturnPercent)}}</dd></div>
          <div><dt>逐笔复算</dt><dd>{{result.recalculation.passed?'通过':'未通过'}}（核对 {{result.recalculation.checkedTrades}} 笔）</dd></div>
          <div><dt>成交规则</dt><dd :title="result.executionRuleVersion">{{executionRuleLabel(result.executionRuleVersion)}}</dd></div>
          <div><dt>行情数据</dt><dd :title="result.dataVersionId">{{marketVersionLabel(result.dataVersionId,result.coverage?.versionCoverageEnd)}}</dd></div>
        </dl>
        <EquityChart :points="result.equityCurve" :benchmark="result.benchmarkCurve" :trades="result.trades" label="净值、基准与回撤曲线" />
        <div class="table-wrap" role="region" aria-label="逐日净值与回撤" tabindex="0">
          <table>
            <caption>逐日净值与回撤</caption>
            <thead>
              <tr>
                <th scope="col">日期</th><th scope="col">现金（元）</th><th scope="col">持仓（股）</th>
                <th scope="col">收盘价（元）</th><th scope="col">权益（元）</th><th scope="col">净值</th><th scope="col">回撤</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="point in result.equityCurve" :key="point.date">
                <th scope="row">{{point.date}}</th>
                <td>{{formatFenToYuan(point.cashFen)}}</td>
                <td>{{point.positionQty}}</td>
                <td>{{formatFenToYuan(point.closeFen)}}</td>
                <td>{{formatFenToYuan(point.equityFen)}}</td>
                <td>{{point.nav}}</td>
                <td>{{percent(point.drawdownPercent)}}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="table-wrap" role="region" aria-label="交易明细" tabindex="0">
          <table>
            <caption>交易明细</caption>
            <thead>
              <tr>
                <th scope="col">成交日</th><th scope="col">方向</th><th scope="col">数量（股）</th><th scope="col">成交价（元）</th>
                <th scope="col">成交额（元）</th><th scope="col">佣金（元）</th><th scope="col">印花税（元）</th>
                <th scope="col">过户费（元）</th><th scope="col">费用合计（元）</th><th scope="col">成交后现金（元）</th>
                <th scope="col">成交后持仓（股）</th><th scope="col">已实现盈亏（元）</th><th scope="col">原因</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(trade,index) in result.trades" :key="trade.executedDate+'-'+index">
                <th scope="row">{{trade.executedDate}}</th>
                <td>{{sideLabel(trade.side)}}</td>
                <td>{{trade.quantity}}</td>
                <td>{{formatFenToYuan(trade.priceFen)}}</td>
                <td>{{formatFenToYuan(trade.amountFen)}}</td>
                <td>{{formatFenToYuan(trade.commissionFen)}}</td>
                <td>{{formatFenToYuan(trade.stampFen)}}</td>
                <td>{{formatFenToYuan(trade.transferFen)}}</td>
                <td>{{formatFenToYuan(trade.feeFen)}}</td>
                <td>{{formatFenToYuan(trade.cashAfterFen)}}</td>
                <td>{{trade.positionAfter}}</td>
                <td>{{pnl(trade.realizedPnlFen)}}</td>
                <td>{{trade.reason}}</td>
              </tr>
              <tr v-if="!result.trades.length"><td colspan="13">本次回测没有成交记录。</td></tr>
            </tbody>
          </table>
        </div>
        <div class="table-wrap" role="region" aria-label="信号记录" tabindex="0">
          <table>
            <caption>信号记录</caption>
            <thead>
              <tr><th scope="col">信号日</th><th scope="col">动作</th><th scope="col">原因</th><th scope="col">成交日</th><th scope="col">状态</th></tr>
            </thead>
            <tbody>
              <tr v-for="(signal,index) in result.signals" :key="signal.date+'-'+index">
                <th scope="row">{{signal.date}}</th>
                <td>{{sideLabel(signal.action)}}</td>
                <td>{{signal.reason}}</td>
                <td>{{signal.executedDate??'—'}}</td>
                <td>{{statusLabel(signal.status)}}</td>
              </tr>
              <tr v-if="!result.signals.length"><td colspan="5">本次回测没有信号记录。</td></tr>
            </tbody>
          </table>
        </div>
        <p class="hint">金额按整数分换算展示，费用与滑点按提交时的费率计算。</p>
        <details class="tech-meta">
          <summary>查看技术追溯信息（版本编号与数据指纹）</summary>
          <dl>
            <dt>行情版本编号</dt><dd>{{result.dataVersionId}}</dd>
            <dt>成交规则编号</dt><dd>{{result.executionRuleVersion}}</dd>
            <dt>数据指纹（SHA-256）</dt><dd>{{result.dataHash}}</dd>
          </dl>
        </details>
        <section class="coverage" aria-labelledby="coverage-heading">
          <h3 id="coverage-heading">覆盖范围与偏差披露</h3>
          <template v-if="result.coverage">
            <dl class="metrics">
              <div><dt>上市状态</dt><dd>{{listingStatusLabel(result.coverage.listingStatus)}}</dd></div>
              <div><dt>上市 / 退市日期</dt><dd>{{result.coverage.ipoDate??'未记录'}} / {{result.coverage.outDate??'未记录'}}</dd></div>
              <div><dt>退市目录</dt><dd>{{result.coverage.inDelistedCatalog?`已列入（${result.coverage.catalogListDate??'上市日期未记录'} / ${result.coverage.catalogDelistDate??'退市日期未记录'}）`:'未列入'}}</dd></div>
              <div><dt>日线版本覆盖</dt><dd>{{result.coverage.versionCoverageStart??'未记录'}} 至 {{result.coverage.versionCoverageEnd??'未记录'}}（区间起点{{result.coverage.versionCoversRequestedStart?'已覆盖':'未覆盖'}}，区间终点{{result.coverage.versionCoversRequestedEnd?'已覆盖':'未覆盖'}}）</dd></div>
              <div><dt>区间日线</dt><dd>正常交易日 {{result.coverage.normalBarCount}} 天 · 停牌日 {{result.coverage.suspendedBarCount}} 天</dd></div>
              <div><dt>当前行业</dt><dd>{{result.coverage.industryName?`${result.coverage.industryName}（${result.coverage.industryCode}，${result.coverage.industryStandard}，快照 ${result.coverage.industrySnapshotDate}）`:'当前快照未覆盖'}}</dd></div>
              <div><dt>历史行业回测可用性</dt><dd>{{result.coverage.historicalIndustryAvailable?'可用':'不可还原（仅当前单期快照，不按回测日还原行业成员）'}}</dd></div>
              <div><dt>市场元数据覆盖</dt><dd>上市日期 {{result.coverage.ipoDateCoveredCount}}/{{result.coverage.marketStockCount}} 只沪深股票 · 当前行业成员 {{result.coverage.industryCurrentMemberCount}} 家 · 退市目录 {{result.coverage.delistedCatalogCount}} 只 · 历史行业登记 {{result.coverage.industryHistoryRowCount}} 行/{{result.coverage.industryHistorySymbolCount}} 只</dd></div>
            </dl>
            <ul class="disclosures" role="note">
              <li v-for="item in result.coverage.disclosures" :key="item">{{item}}</li>
            </ul>
          </template>
          <p v-else class="hint">该历史记录未保存覆盖披露信息，请重新运行回测获取覆盖说明。</p>
        </section>
      </template>
    </section>
  </main>
</template>

<style scoped>
.backtest-page{max-width:1100px;margin:auto;padding:clamp(16px,4vw,36px)}
.card{min-width:0;margin-block:12px;padding:16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);overflow-wrap:anywhere}
.page-hint{color:var(--muted);margin:0 0 12px}
.hint{color:var(--muted);margin:8px 0 0}
.strategy-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px;align-items:end}
.field{display:flex;flex-direction:column;gap:4px;min-width:0}
.field label{font-weight:600}
input,select,button{min-height:44px;padding:6px 10px;font:inherit}
input,select{width:100%;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink)}
button{border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);cursor:pointer}
button:disabled{cursor:not-allowed;opacity:.6}
.errors{margin:12px 0 0;padding-left:20px;color:var(--ink)}
.item-list{list-style:none;margin:12px 0 0;padding:0;display:grid;gap:8px}
.item-list li{display:flex;flex-wrap:wrap;gap:8px 16px;justify-content:space-between;border:1px solid var(--border);border-radius:6px;padding:10px}
.item-main{display:grid;gap:2px;min-width:0}
.item-main span{color:var(--muted)}
.item-actions{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.table-wrap{max-width:100%;overflow-x:auto;margin-top:12px}
table{width:100%;border-collapse:collapse;text-align:left}
caption{text-align:left;font-weight:700;padding-bottom:6px}
td,th{padding:6px;border-bottom:1px solid var(--border);white-space:nowrap}
.compare-bar{display:flex;flex-wrap:wrap;gap:12px;align-items:center;margin-top:12px}
.result-title{margin:0 0 8px}
.warnings{margin:0 0 12px;padding-left:20px;color:var(--muted)}
.coverage{margin-top:20px;padding-top:12px;border-top:1px solid var(--border)}
.tech-meta{margin-top:10px;color:var(--muted);font-size:13px}
.tech-meta summary{cursor:pointer;min-height:36px;display:list-item;align-content:center}
.tech-meta dl{display:grid;grid-template-columns:max-content minmax(0,1fr);gap:4px 12px;margin:6px 0 0;overflow-wrap:anywhere}
.tech-meta dt{font-weight:600}
.tech-meta dd{margin:0;font-variant-numeric:tabular-nums}
.coverage h3{margin:0 0 8px;font-size:16px}
.disclosures{margin:8px 0 0;padding-left:20px;color:var(--muted);font-size:13px}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:8px 16px;margin:0 0 12px}
.metrics div{min-width:0}
.metrics dt{color:var(--muted);font-size:.9em}
.metrics dd{margin:0;font-weight:600}
input:focus-visible,select:focus-visible,button:focus-visible,.table-wrap:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
@media(max-width:690px){
  .strategy-form{grid-template-columns:minmax(0,1fr)}
  .item-list li{flex-direction:column}
}
</style>
