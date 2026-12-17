<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import PageState from '../../components/PageState.vue'
import {
  portfolioAnalytics,portfolioValuations,savePortfolioValuation,
  type IndustryRisk,type PortfolioAnalysis,type PortfolioValuation
} from '../../api/portfolioLedger'
import {formatFen,formatPercent,missingReasonLabel} from './portfolioLedgerView'

const props=defineProps<{owner:string;active:boolean;revision:number}>()
const valuations=ref<PortfolioValuation[]>([]),analysis=ref<PortfolioAnalysis|null>(null)
const loading=ref(false),saving=ref(false),error=ref(''),saveError=ref(''),saveNotice=ref('')
const date=ref('')
let epoch=0,loadSequence=0

const curve=computed(()=>analysis.value?.curve||null)
const risk=computed(()=>analysis.value?.risk||null)
const attribution=computed(()=>analysis.value?.attribution||null)
const benchmark=computed(()=>analysis.value?.benchmark||null)
const curveAvailable=computed(()=>curve.value?.state==='AVAILABLE')
const benchmarkAvailable=computed(()=>benchmark.value?.state==='AVAILABLE')
const attributionAvailable=computed(()=>attribution.value?.state==='AVAILABLE')

function resetMessages(){error.value='';saveError.value='';saveNotice.value=''}

async function load(){
  const owner=props.owner,account=epoch,turn=++loadSequence
  if(!owner||!props.active){valuations.value=[];analysis.value=null;loading.value=false;return}
  loading.value=true;error.value=''
  try{
    const [list,result]=await Promise.all([portfolioValuations(),portfolioAnalytics()])
    if(account!==epoch||turn!==loadSequence)return
    valuations.value=list.points;analysis.value=result
  }catch(e){
    if(account===epoch&&turn===loadSequence)error.value=(e as Error).message||'估值与分析读取失败'
  }finally{
    if(account===epoch&&turn===loadSequence)loading.value=false
  }
}

async function saveValuation(){
  if(saving.value||!props.active||!props.owner)return
  const owner=props.owner,account=epoch
  saving.value=true;saveError.value='';saveNotice.value=''
  try{
    const chosen=date.value.trim()
    const result=await savePortfolioValuation(chosen||undefined)
    if(account!==epoch||owner!==props.owner)return
    const valuation=result.valuation
    saveNotice.value=`${valuation.valuationDate} 估值${result.reused?'复用已保存结果（同日相同内容）':'已保存'}：${valuation.state==='COMPLETE'?'完整，已计入资产曲线':'不完整（缺价不填零，不计入资产曲线）'}。`
    await load()
  }catch(e){
    if(account===epoch&&owner===props.owner){
      saveError.value=((e as Error).message||'估值计算失败')+'；已保留所选日期，可稍后重试。'
    }
  }finally{
    if(account===epoch)saving.value=false
  }
}

function missingText(item:PortfolioValuation){
  return item.missing.map(entry=>`${entry.instrumentId}：${missingReasonLabel(entry.reason)}`).join('；')
}

/** 兼容旧响应缺少新字段：只按已返回的行业分组展示，不补造行业归属。 */
function industryGroups(industry:IndustryRisk){
  return Array.isArray(industry.groups)?industry.groups:[]
}
function industryClassifiedCount(industry:IndustryRisk){
  return industryGroups(industry).reduce((sum,group)=>sum+group.count,0)
}

watch(()=>props.owner,()=>{
  epoch++;loadSequence++
  valuations.value=[];analysis.value=null;date.value=''
  resetMessages();loading.value=false;saving.value=false
})
watch(()=>[props.owner,props.active,props.revision],()=>{void load()},{immediate:true})
onUnmounted(()=>{epoch++;loadSequence++})
</script>

<template>
  <section class="panel analytics-panel" aria-label="资产估值与分析">
    <div class="heading">
      <div>
        <h2>资产估值与分析（每日估值 / 资产曲线 / 风险 / 归因 / 基准）</h2>
        <p class="hint small">估值使用行情服务已保存的 RAW 收盘价；缺价时不完整且不填零、不沿用前值、不计入曲线。所有分析仅作个人记录与复盘，不构成投资建议，不保证收益；样本较短时只作参考。</p>
      </div>
      <button v-if="active" type="button" data-test="analytics-reload" :disabled="loading||saving||!owner" @click="load">重新读取估值与分析</button>
    </div>

    <p v-if="!active" class="hint" data-test="analytics-inactive">启用组合账本后，可按日保存估值并查看资产曲线、风险、收益归因与沪深300基准对照。</p>

    <template v-else>
      <PageState v-if="loading&&!analysis&&!valuations.length" kind="loading" message="正在读取估值与分析…"/>
      <div v-if="error" class="load-error">
        <PageState kind="error" :message="error"/>
      </div>

      <div class="valuation-actions">
        <div class="field">
          <label for="valuation-date">估值日期（可选；留空自动取最近交易日）</label>
          <input id="valuation-date" v-model="date" data-test="valuation-date" type="date" :disabled="saving"/>
        </div>
        <button type="button" data-test="valuation-save" :disabled="saving||!owner" @click="saveValuation">{{saving?'正在计算并保存估值…':'计算并保存估值'}}</button>
      </div>
      <p class="hint small">估值日须为行情日历开市日、不早于账本启用日期且不晚于最近可估值交易日（上海时间 20:00 前仅可取前一日）；失败会保留所选日期，可直接重试。</p>
      <p v-if="saveError" role="alert" class="error" data-test="valuation-error">{{saveError}}</p>
      <p v-if="saveNotice" role="status" class="notice" data-test="valuation-notice">{{saveNotice}}</p>

      <h3>估值记录</h3>
      <p v-if="!valuations.length" class="hint small">尚无保存的估值记录。选择日期或不选日期后点击“计算并保存估值”。</p>
      <div v-else class="table-wrap">
        <table class="data-table" data-test="valuation-records">
          <thead><tr><th>日期</th><th>状态</th><th>现金（元）</th><th>持仓市值（元）</th><th>权益（元）</th><th>缺失原因（缺价不填零）</th></tr></thead>
          <tbody>
            <tr v-for="item in valuations" :key="item.valuationDate">
              <td>{{item.valuationDate}}</td>
              <td>{{item.state==='COMPLETE'?'完整':'不完整'}}</td>
              <td>{{formatFen(item.cashFen)}}</td>
              <td>{{formatFen(item.marketValueFen)}}</td>
              <td>{{formatFen(item.equityFen)}}</td>
              <td>{{item.missing.length?missingText(item):'—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <template v-if="analysis">
        <section class="analysis-block" data-test="curve-section" aria-label="资产曲线">
          <h3>资产曲线（资金调整后收益）</h3>
          <template v-if="curve">
            <template v-if="curveAvailable">
              <dl class="metrics">
                <div><dt>估值区间</dt><dd>{{curve.startDate}} 至 {{curve.endDate}}</dd></div>
                <div><dt>时间加权收益率（TWR）</dt><dd data-test="curve-twr">{{formatPercent(curve.twrPercent,4)}}</dd></div>
                <div><dt>最大回撤</dt><dd data-test="curve-drawdown">{{formatPercent(curve.maxDrawdownPercent,4)}}</dd></div>
                <div><dt>区间外部净流入（元）</dt><dd data-test="curve-flow">{{formatFen(curve.netExternalFlowFen)}}</dd></div>
              </dl>
              <p v-if="curve.staleDates.length" class="warning" data-test="curve-stale">存在与最新账本不一致的过期估值日：{{curve.staleDates.join('、')}}（已从曲线剔除，请重新计算对应日期估值）。</p>
              <p v-if="curve.incompleteDates.length" class="hint small" data-test="curve-incomplete">不完整估值日（缺价不填零，未计入曲线）：{{curve.incompleteDates.join('、')}}</p>
              <div class="table-wrap">
                <table class="data-table" data-test="curve-points">
                  <thead><tr><th>日期</th><th>净值指数（首点 100）</th><th>累计收益</th><th>权益（元）</th></tr></thead>
                  <tbody>
                    <tr v-for="point in curve.points" :key="point.date">
                      <td>{{point.date}}</td><td>{{point.twrIndex.toFixed(4)}}</td>
                      <td>{{formatPercent(point.returnPercent,4)}}</td><td>{{formatFen(point.equityFen)}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <template v-else>
              <p class="hint" data-test="curve-insufficient">{{curve.reason||'估值点不足，暂不计算资产曲线。'}}</p>
              <ul v-if="curve.staleDates.length" class="plain-list warning"><li v-for="day in curve.staleDates" :key="day">{{day}} 估值已过期，需要重新计算</li></ul>
              <ul v-if="curve.incompleteDates.length" class="plain-list"><li v-for="day in curve.incompleteDates" :key="day">{{day}} 估值不完整（缺价不填零）</li></ul>
            </template>
          </template>
          <p v-else class="hint">暂无曲线数据。</p>
        </section>

        <section class="analysis-block" data-test="risk-section" aria-label="风险分析">
          <h3>波动、相关性与集中度</h3>
          <template v-if="risk">
            <template v-if="risk.volatilityState==='AVAILABLE'&&risk.volatilityPercent!==null">
              <dl class="metrics">
                <div><dt>基准日</dt><dd>{{risk.asOfDate}}</dd></div>
                <div><dt>组合年化前波动（{{risk.windowDays}} 个共同交易日 / 20 个日收益率总体标准差）</dt><dd data-test="risk-volatility">{{risk.volatilityPercent.toFixed(2)}}%</dd></div>
                <div v-if="risk.maxDrawdownPercent!==null"><dt>区间最大回撤</dt><dd data-test="risk-drawdown">{{risk.maxDrawdownPercent.toFixed(4)}}%</dd></div>
              </dl>
            </template>
            <template v-else>
              <p class="hint" data-test="risk-volatility-unavailable">波动：{{risk.volatilityReason||'数据不足，暂不输出波动数字。'}}</p>
              <p v-if="risk.maxDrawdownPercent!==null" class="hint small">基准日 {{risk.asOfDate}}；区间最大回撤 {{risk.maxDrawdownPercent.toFixed(4)}}%（按完整非过期估值计算）。</p>
              <p v-else class="hint small">少于两个完整估值日，暂不计算最大回撤。</p>
            </template>

            <h4>相关性</h4>
            <template v-if="risk.correlation.state==='AVAILABLE'">
              <p data-test="risk-correlation">平均相关系数（{{risk.correlation.pairs.length}} 对）：{{risk.correlation.average===null?'无法计算（零方差）':risk.correlation.average.toFixed(4)}}</p>
              <ul class="plain-list small">
                <li v-for="pair in risk.correlation.pairs" :key="pair.a+pair.b">{{pair.a}} / {{pair.b}}：{{pair.value===null?'无法计算（零方差，未计入均值）':pair.value.toFixed(4)}}</li>
              </ul>
            </template>
            <p v-else class="hint" data-test="risk-correlation-unavailable">相关性：{{risk.correlation.reason||'数据不足，暂不输出相关性数字。'}}</p>

            <h4>集中度</h4>
            <template v-if="risk.concentration.state==='AVAILABLE'">
              <p data-test="risk-concentration">第一大持仓 {{risk.concentration.topInstrumentId}} 占比 {{risk.concentration.topWeightPercent?.toFixed(4)}}%（阈值 {{risk.concentration.thresholdPercent?.toFixed(2)}}%，{{risk.concentration.concentrationTriggered?'触发集中度提示':'未触发集中度提示'}}）。</p>
            </template>
            <p v-else class="hint" data-test="risk-concentration-unavailable">集中度：{{risk.concentration.reason||'暂无完整估值，无法计算集中度。'}}</p>

            <h4>行业风险</h4>
            <p class="hint small">按最新完整估值持仓市值汇总；未匹配/缺失分类计入未分类且不推断归属；行业分类取行情服务当前快照，不重算历史成分。</p>
            <template v-if="risk.industryRisk.state==='AVAILABLE'">
              <p class="hint small" data-test="risk-industry-meta">分类标准：{{risk.industryRisk.standard||'未提供'}}；快照日期：{{risk.industryRisk.snapshotDate||'未提供'}}；已分类持仓 {{industryClassifiedCount(risk.industryRisk)}} 只，未分类 {{risk.industryRisk.unclassifiedCount||0}} 只（未分类市值 {{formatFen(risk.industryRisk.unclassifiedValueFen||0)}} 元），覆盖率 {{formatPercent(risk.industryRisk.coveragePercent,4)}}。</p>
              <p v-if="risk.industryRisk.reason" class="warning small" data-test="risk-industry-reason">{{risk.industryRisk.reason}}</p>
              <div v-if="industryGroups(risk.industryRisk).length" class="table-wrap">
                <table class="data-table" data-test="risk-industry-groups">
                  <thead><tr><th>行业</th><th>持仓数</th><th>持仓市值（元）</th><th>市值占比</th></tr></thead>
                  <tbody>
                    <tr v-for="group in industryGroups(risk.industryRisk)" :key="group.industry">
                      <td>{{group.industry}}</td><td>{{group.count}}</td><td>{{formatFen(group.marketValueFen)}}</td><td>{{formatPercent(group.weightPercent,4)}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <template v-else>
              <p class="hint" data-test="risk-industry">行业风险暂不可用：{{risk.industryRisk.reason||'行业分类数据暂不可用，未计算行业风险'}}（仅行业段不可用，其余风险指标仍按原口径计算）</p>
              <p v-if="risk.industryRisk.standard||risk.industryRisk.snapshotDate" class="hint small" data-test="risk-industry-meta">分类标准：{{risk.industryRisk.standard||'未提供'}}；快照日期：{{risk.industryRisk.snapshotDate||'未提供'}}；未分类 {{risk.industryRisk.unclassifiedCount||0}} 只（{{formatFen(risk.industryRisk.unclassifiedValueFen||0)}} 元），覆盖率 {{formatPercent(risk.industryRisk.coveragePercent,4)}}。</p>
            </template>

            <ul v-if="risk.notes.length" class="plain-list small"><li v-for="note in risk.notes" :key="note">{{note}}</li></ul>
            <ul v-if="risk.missing.length" class="plain-list small warning"><li v-for="item in risk.missing" :key="item">{{item}}</li></ul>
          </template>
          <p v-else class="hint">暂无风险数据。</p>
        </section>

        <section class="analysis-block" data-test="attribution-section" aria-label="收益归因">
          <h3>收益归因（逐项对账）</h3>
          <template v-if="attribution">
            <template v-if="attributionAvailable">
              <p class="hint small">区间 {{attribution.fromDate}} 至 {{attribution.toDate}}（不含期初当日流水，含期末当日流水）。</p>
              <div class="table-wrap">
                <table class="data-table" data-test="attribution-table">
                  <tbody>
                    <tr><th>行情影响</th><td data-test="attr-price">{{formatFen(attribution.priceImpactFen)}}</td></tr>
                    <tr><th>持仓变动影响</th><td data-test="attr-trade">{{formatFen(attribution.tradeImpactFen)}}</td></tr>
                    <tr><th>分红</th><td data-test="attr-dividend">{{formatFen(attribution.dividendImpactFen)}}</td></tr>
                    <tr><th>费用</th><td data-test="attr-fee">{{formatFen(attribution.feeImpactFen)}}</td></tr>
                    <tr><th>更正调整</th><td data-test="attr-correction">{{formatFen(attribution.correctionImpactFen)}}</td></tr>
                    <tr><th>外部净流入（入金 − 出金）</th><td data-test="attr-flow">{{formatFen(attribution.externalFlowFen)}}</td></tr>
                    <tr><th>扣除外部现金流后收益</th><td data-test="attr-net-gain">{{formatFen(attribution.netGainFen)}}</td></tr>
                    <tr><th>实际权益变动</th><td data-test="attr-actual">{{formatFen(attribution.actualChangeFen)}}</td></tr>
                    <tr><th>对账结果</th><td data-test="attr-reconciled">{{attribution.reconciled?'已对账（差异 0 分）':'未对账（差异 '+formatFen(attribution.differenceFen)+' 元）'}}</td></tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else class="hint" data-test="attribution-unavailable">{{attribution.reason||'暂不满足收益归因条件。'}}</p>
          </template>
          <p v-else class="hint">暂无归因数据。</p>
        </section>

        <section class="analysis-block" data-test="benchmark-section" aria-label="基准对照">
          <h3>基准对照 · {{benchmark?.indexName||'沪深300'}}（{{benchmark?.indexType||'价格指数（不含分红）'}}）</h3>
          <template v-if="benchmark">
            <template v-if="benchmarkAvailable">
              <p class="hint small">基准为价格指数，不含分红；仅在组合完整非过期估值与指数收盘的共同日期上比较（限定在估值区间内）。</p>
              <dl class="metrics">
                <div><dt>共同日期数</dt><dd data-test="benchmark-common">{{benchmark.commonDates}}</dd></div>
                <div><dt>组合收益（资金调整后）</dt><dd data-test="benchmark-portfolio">{{formatPercent(benchmark.portfolioReturnPercent,4)}}</dd></div>
                <div><dt>沪深300收益</dt><dd data-test="benchmark-index">{{formatPercent(benchmark.benchmarkReturnPercent,4)}}</dd></div>
                <div><dt>超额收益（组合 − 基准）</dt><dd data-test="benchmark-excess">{{formatPercent(benchmark.excessPercent,4)}}</dd></div>
              </dl>
              <div class="table-wrap">
                <table class="data-table" data-test="benchmark-points">
                  <thead><tr><th>共同日期</th><th>组合净值指数（首点 100）</th><th>沪深300收盘点位</th></tr></thead>
                  <tbody>
                    <tr v-for="point in benchmark.points" :key="point.date">
                      <td>{{point.date}}</td><td>{{point.portfolioIndex.toFixed(4)}}</td><td>{{point.indexClose}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else class="hint" data-test="benchmark-unavailable">{{benchmark.reason||'沪深300基准暂不可用。'}}（组合曲线与风险仍正常展示，不显示不可比指标）</p>
          </template>
          <p v-else class="hint">暂无基准数据。</p>
        </section>
      </template>
    </template>
  </section>
</template>

<style scoped>
.analytics-panel{background:light-dark(white,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin:24px 0}
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;flex-wrap:wrap}
h2{font-size:20px;margin:0}
h3{font-size:16px;margin:22px 0 8px}
h4{font-size:14px;margin:14px 0 6px}
.valuation-actions{display:flex;gap:12px;align-items:end;flex-wrap:wrap;margin-top:14px}
.field{display:flex;flex-direction:column;min-width:220px}
.field label{font-size:13px;color:light-dark(#4b5563,#c8d0da);margin-bottom:4px}
input,button{font:inherit;min-height:44px;padding:8px 12px;border:1px solid var(--border);border-radius:8px;background:light-dark(white,#172231);color:var(--ink)}
button{cursor:pointer}
button:disabled{opacity:.5;cursor:not-allowed}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:12px;margin:12px 0}
.metrics div{border:1px solid var(--border);border-radius:10px;padding:12px}
.metrics dt{font-size:12px;color:light-dark(#4b5563,#c8d0da)}
.metrics dd{margin:6px 0 0;font-size:16px;font-weight:600}
.analysis-block{margin-top:12px}
.table-wrap{overflow-x:auto}
.data-table{width:100%;border-collapse:collapse;font-size:14px}
.data-table th,.data-table td{border-bottom:1px solid var(--border);padding:8px 10px;text-align:left;white-space:nowrap}
.data-table tbody th{font-weight:500;color:light-dark(#374151,#d1d5db)}
.plain-list{margin:6px 0;padding-left:20px;line-height:1.7}
.small{font-size:13px}
.hint{color:light-dark(#4b5563,#c8d0da)}
.warning{color:light-dark(#92400e,#fcd34d)}
.error{color:light-dark(#aa2836,#ffabab);margin:8px 0}
.notice{color:light-dark(#166534,#86efac);margin:8px 0}
.load-error{margin:10px 0}
@media(max-width:760px){.analytics-panel{padding:18px}}
</style>
