<script setup lang="ts">
import EquityTrend from './EquityTrend.vue'
import {computed,onUnmounted,ref,watch} from 'vue'
import PageState from '../../components/PageState.vue'
import InfoTip from '../../components/InfoTip.vue'
import {
  portfolioAnalytics,portfolioValuations,savePortfolioValuation,
  type IndustryRisk,type PortfolioAnalysis,type PortfolioValuation
} from '../../api/portfolioLedger'
import {formatFen,formatPercent,missingReasonLabel,valuationCutoffShanghai} from './portfolioLedgerView'

const props=defineProps<{owner:string;active:boolean;revision:number;startDate?:string|null}>()
const emit=defineEmits<{analytics:[payload:{industryRisk:IndustryRisk|null;positions:Array<{instrumentId:string;marketValueFen:number}>;equityFen:number|null}]}>()
const valuations=ref<PortfolioValuation[]>([]),analysis=ref<PortfolioAnalysis|null>(null)
const loading=ref(false),saving=ref(false),error=ref(''),saveError=ref(''),saveNotice=ref('')
const date=ref('')
const maxValuationDate=ref(valuationCutoffShanghai())
const waitingForClose=computed(()=>!!props.startDate&&props.startDate>maxValuationDate.value)
const cutoffClock=window.setInterval(()=>{maxValuationDate.value=valuationCutoffShanghai()},60000)
onUnmounted(()=>clearInterval(cutoffClock))
const validRangeText=computed(()=>props.startDate?`${props.startDate} 至 ${maxValuationDate.value}`:`不晚于 ${maxValuationDate.value}`)
let epoch=0,loadSequence=0

const curve=computed(()=>analysis.value?.curve||null)
const risk=computed(()=>analysis.value?.risk||null)
const attribution=computed(()=>analysis.value?.attribution||null)
const benchmark=computed(()=>analysis.value?.benchmark||null)
const curveAvailable=computed(()=>curve.value?.state==='AVAILABLE')
const benchmarkAvailable=computed(()=>benchmark.value?.state==='AVAILABLE')
const attributionAvailable=computed(()=>attribution.value?.state==='AVAILABLE')

type CheckState='ok'|'warn'|'unavailable'
interface Precheck{key:string;label:string;state:CheckState;text:string}
interface ChangeSplit{key:string;label:string;amountFen:number|null;note:string}
interface QuantityChange{instrumentId:string;fromQty:number;toQty:number;delta:number}
interface ChangeCheck{
 fromDate:string|null;toDate:string|null
 prechecks:Precheck[]
 splits:ChangeSplit[]|null
 reason:string
 quantityChanges:QuantityChange[]|null
 quantityReason:string
}
function mergeQuantities(from:PortfolioValuation,to:PortfolioValuation):QuantityChange[]{
 const map=new Map<string,{fromQty:number;toQty:number}>()
 for(const p of from.positions)map.set(p.instrumentId,{fromQty:p.quantity,toQty:0})
 for(const p of to.positions){const row=map.get(p.instrumentId)??{fromQty:0,toQty:0};row.toQty=p.quantity;map.set(p.instrumentId,row)}
 return [...map.entries()].filter(([,v])=>v.fromQty!==v.toQty)
  .map(([instrumentId,v])=>({instrumentId,fromQty:v.fromQty,toQty:v.toQty,delta:v.toQty-v.fromQty}))
  .sort((x,y)=>x.instrumentId.localeCompare(y.instrumentId))
}
/** 08 风险变化：比较两次完整估值前核对币种、日期、持仓与行业版本，分开说明价格/数量/资金进出/分类调整；缺少依据不归因。 */
const changeCheck=computed<ChangeCheck|null>(()=>{
 const a=attribution.value
 if(!a)return null
 const fromDate=a.fromDate,toDate=a.toDate
 const fromVal=fromDate?valuations.value.find(v=>v.valuationDate===fromDate):undefined
 const toVal=toDate?valuations.value.find(v=>v.valuationDate===toDate):undefined
 const industry=risk.value?.industryRisk
 const snapshot=industry?.snapshotDate,standard=industry?.standard
 const industryText=snapshot||standard
  ?`行业分类仅当前快照（${snapshot||'日期未提供'}${standard?'，'+standard:''}），无法还原两次估值各自的历史行业版本，因此不做“分类调整”归因。`
  :'行业分类仅当前快照且未提供快照日期与标准，无法还原两次估值的行业版本，不做“分类调整”归因。'
 const currency:Precheck={key:'currency',label:'币种',state:'ok',text:'组合账本只记录沪深股票与现金，两次估值均以人民币元计价，不涉及外币折算。'}
 if(a.state!=='AVAILABLE'){
  return {
   fromDate,toDate,
   prechecks:[
    currency,
    {key:'date',label:'日期',state:'warn',text:a.reason||'缺少两个完整估值日，无法确定比较区间。'},
    {key:'holdings',label:'持仓版本',state:'warn',text:'未完成两次估值对账，无法核对期初/期末持仓数量与资金。'},
    {key:'industry',label:'行业版本',state:'unavailable',text:industryText},
   ],
   splits:null,
   reason:`缺少依据：${a.reason||'暂不满足收益归因条件'}；不输出价格、数量、资金进出等拆分数值。`,
   quantityChanges:null,quantityReason:'',
  }
 }
 const datesOk=!!(fromVal&&toVal&&fromVal.state==='COMPLETE'&&toVal.state==='COMPLETE')
 const reconciled=a.reconciled===true&&a.differenceFen===0
 const dateText=datesOk
  ?`${fromDate} → ${toDate}：两次均为完整估值（不含期初当日流水，含期末当日流水）。`
  :`${fromDate||'—'} → ${toDate||'—'}：保存的估值记录${fromVal?'':'缺少期初 '+fromDate+' '}${toVal?'':'缺少期末 '+toDate+' '}，无法核对当日保存快照；期间口径仍不含期初当日流水、含期末当日流水。`
 const holdingsText=reconciled
  ?'按账本流水与两次估值重建期初/期末持仓数量及资金，对账差异 0 分（价格+数量+分红+费用+更正+资金进出=权益变动）。'
  :`对账差异 ${formatFen(a.differenceFen)} 元，两次估值与流水未对平；不输出拆分数值，请重新计算对应日期估值后再对账。`
 const quantityChanges=datesOk&&fromVal&&toVal?mergeQuantities(fromVal,toVal):null
 const quantityReason=quantityChanges===null?'需要两次完整估值的保存记录才能核对持仓数量变化。':''
 if(!reconciled){
  return {
   fromDate,toDate,
   prechecks:[
    currency,
    {key:'date',label:'日期',state:datesOk?'ok':'warn',text:dateText},
    {key:'holdings',label:'持仓版本',state:'warn',text:holdingsText},
    {key:'industry',label:'行业版本',state:'unavailable',text:industryText},
   ],
   splits:null,
   reason:`${holdingsText}`,
   quantityChanges,quantityReason,
  }
 }
 return {
  fromDate,toDate,
  prechecks:[
   currency,
   {key:'date',label:'日期',state:datesOk?'ok':'warn',text:dateText},
   {key:'holdings',label:'持仓版本',state:'ok',text:holdingsText},
   {key:'industry',label:'行业版本',state:'unavailable',text:industryText},
  ],
  splits:[
   {key:'price',label:'价格变化',amountFen:a.priceImpactFen,note:'期初持仓数量 ×（期末收盘价 − 期初收盘价）'},
   {key:'quantity',label:'数量变化（期间买卖）',amountFen:a.tradeImpactFen,note:'期间买卖数量 ×（期末收盘价 − 成交价）；分红、费用、更正另列于下方逐项对账'},
   {key:'cashFlow',label:'资金进出（外部净流入）',amountFen:a.externalFlowFen,note:`期间入金 − 出金；扣除外部现金流后收益 ${formatFen(a.netGainFen)} 元`},
   {key:'classification',label:'分类调整（行业）',amountFen:null,note:'缺少历史行业分类版本，不归因'},
  ],
  reason:'',
  quantityChanges,quantityReason,
 }
})

function resetMessages(){error.value='';saveError.value='';saveNotice.value=''}

async function load(){
  const owner=props.owner,account=epoch,turn=++loadSequence
  if(!owner||!props.active){valuations.value=[];analysis.value=null;loading.value=false;emit('analytics',{industryRisk:null,positions:[],equityFen:null});return}
  loading.value=true;error.value=''
  try{
    const [list,result]=await Promise.all([portfolioValuations(),portfolioAnalytics()])
    if(account!==epoch||turn!==loadSequence)return
    valuations.value=list.points;analysis.value=result
  const latestComplete=[...list.points].filter(p=>p.state==='COMPLETE').sort((a,b)=>b.valuationDate.localeCompare(a.valuationDate))[0]
  emit('analytics',{
   industryRisk:result?.risk?.industryRisk??null,
   positions:latestComplete?latestComplete.positions.filter(p=>p.marketValueFen!=null&&p.marketValueFen>0).map(p=>({instrumentId:p.instrumentId,marketValueFen:p.marketValueFen!})):[],
   equityFen:latestComplete?.equityFen??null,
  })
  }catch(e){
    if(account===epoch&&turn===loadSequence)error.value=(e as Error).message||'估值与分析读取失败'
  }finally{
    if(account===epoch&&turn===loadSequence)loading.value=false
  }
}

async function saveValuation(){
  if(saving.value||!props.active||!props.owner||waitingForClose.value)return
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
      const rawMsg=(e as Error).message||'估值计算失败'
      const hint=rawMsg.includes('不晚于最近可估值日')?`（可填范围：${validRangeText.value}）`:''
      saveError.value=rawMsg+hint+'；已保留所选日期，可稍后重试。'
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
        <div class="heading-title">
          <h2>资产估值与分析（每日估值 / 资产曲线 / 风险 / 归因 / 基准）</h2>
          <InfoTip label="资产估值口径与风险说明">
            <p>估值使用行情服务已保存的未复权收盘价；缺价时不完整且不填零、不沿用前值、不计入曲线。所有分析仅作个人记录与复盘，不构成投资建议，不保证收益；样本较短时只作参考。</p>
          </InfoTip>
        </div>
        <p class="hint small">未复权收盘价估值 · 缺价不填零 · 仅作复盘，不构成投资建议</p>
      </div>
      <button v-if="active" type="button" data-test="analytics-reload" :disabled="loading||saving||!owner" @click="load">重新读取估值与分析</button>
    </div>

    <p v-if="!active" class="hint" data-test="analytics-inactive">启用组合账本后，可按日保存估值并查看资产曲线、风险、收益归因与沪深300基准对照。</p>

    <template v-else>
      <PageState v-if="loading&&!analysis&&!valuations.length" kind="loading" message="正在读取估值与分析…"/>
      <div v-if="error" class="load-error">
        <PageState kind="error" :message="error"/>
      </div>

      <p v-if="waitingForClose" role="status" data-test="first-close">账本于 {{props.startDate}} 启用，尚未到首个可估值日。首个交易日 20:00 后开始自动计算，当前持仓仍可查看最近收盘价。</p>
      <template v-else>
      <div class="valuation-actions">
        <div class="field">
          <label for="valuation-date">估值日期（可选；留空自动取最近交易日）</label>
          <input id="valuation-date" v-model="date" data-test="valuation-date" type="date" :min="props.startDate||undefined" :max="maxValuationDate" :disabled="saving"/>
        </div>
        <button type="button" data-test="valuation-save" :disabled="saving||!owner" @click="saveValuation">{{saving?'正在计算并保存估值…':'计算并保存估值'}}</button>
        <button v-if="date" type="button" data-test="valuation-clear-date" :disabled="saving" @click="date=''">清空日期（自动取最近）</button>
      </div>
      <p class="hint small valuation-rule">
        <InfoTip label="估值日期规则">
          <p>估值日须为行情日历开市日、不早于账本启用日期且不晚于最近可估值交易日（上海时间 20:00 前仅可取前一日）；失败会保留所选日期，可直接重试。</p>
        </InfoTip>
        可填范围：{{validRangeText}}（上海时间 20:00 前仅可取前一日，须为开市日）
      </p>
      </template>
      <p v-if="saveError" role="alert" class="error" data-test="valuation-error">{{saveError}}</p>
      <p v-if="saveNotice" role="status" class="notice" data-test="valuation-notice">{{saveNotice}}</p>

      <h3>估值记录</h3>
      <p v-if="!valuations.length" class="hint small">尚无保存的估值记录。<span v-if="!waitingForClose">选择日期或不选日期后点击“计算并保存估值”。</span></p>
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

      <template v-if="analysis&&valuations.length">
        <section class="analysis-block" data-test="curve-section" aria-label="资产曲线">
          <h3>资产曲线（资金调整后收益）</h3>
          <template v-if="curve">
            <template v-if="curveAvailable">
              <EquityTrend :points="curve.points"/>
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

            <div class="heading-title">
              <h4>行业风险</h4>
              <InfoTip label="行业风险口径">
                <p>按最新完整估值持仓市值汇总；未匹配/缺失分类计入未分类且不推断归属；行业分类取行情服务当前快照，不重算历史成分。</p>
              </InfoTip>
            </div>
            <template v-if="risk.industryRisk.state==='AVAILABLE'">
              <p class="hint small" data-test="risk-industry-meta">分类标准：{{risk.industryRisk.standard||'未提供'}}；快照日期：{{risk.industryRisk.snapshotDate||'未提供'}}；已分类持仓 {{industryClassifiedCount(risk.industryRisk)}} 只，未分类 {{risk.industryRisk.unclassifiedCount||0}} 只（未分类市值 {{formatFen(risk.industryRisk.unclassifiedValueFen||0)}} 元），覆盖率 {{formatPercent(risk.industryRisk.coveragePercent,4)}}。</p>
              <p v-if="risk.industryRisk.reason" class="warning small" data-test="risk-industry-reason">{{risk.industryRisk.reason}}</p>
              <div v-for="g in industryGroups(risk.industryRisk)" :key="'bar-'+g.industry" class="industry-band">
              <span>{{g.industry}}</span><progress max="100" :value="g.weightPercent"></progress><b>{{formatPercent(g.weightPercent,2)}}</b></div>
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

        <section class="analysis-block" data-test="change-check-section" aria-label="两次估值核对与变化拆分">
          <div class="heading-title">
            <h3>两次估值核对与变化拆分</h3>
            <InfoTip label="两次估值核对与变化归因口径">
              <p>比较两次完整估值前先核对币种、日期、持仓与行业版本；缺少依据的项不强行归因。</p>
            </InfoTip>
          </div>
          <template v-if="changeCheck">
            <ul class="plain-list" data-test="change-prechecks">
              <li v-for="c in changeCheck.prechecks" :key="c.key" :data-check="c.key" :data-state="c.state">
                <strong>{{c.label}}</strong>
                <span class="check-state"> · {{c.state==='ok'?'通过':c.state==='warn'?'未能核对':'不可归因'}}</span>
                <span class="hint"> · {{c.text}}</span>
              </li>
            </ul>
            <template v-if="changeCheck.splits">
              <div class="table-wrap">
                <table class="data-table" data-test="change-splits">
                  <thead><tr><th>变化项</th><th>金额（元）</th><th>口径与说明</th></tr></thead>
                  <tbody>
                    <tr v-for="s in changeCheck.splits" :key="s.key" :data-split="s.key">
                      <th>{{s.label}}</th>
                      <td class="num" :class="{muted:s.amountFen==null}">{{s.amountFen==null?'不归因':formatFen(s.amountFen)}}</td>
                      <td class="wrap">{{s.note}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else class="hint" role="status" data-test="change-unavailable">{{changeCheck.reason}}</p>
            <template v-if="changeCheck.quantityChanges">
              <h4>持仓数量变化（来自两次保存估值记录）</h4>
              <p v-if="!changeCheck.quantityChanges.length" class="hint small" data-test="change-quantity-same">两次估值的持仓数量一致，无数量变化。</p>
              <div v-else class="table-wrap">
                <table class="data-table" data-test="change-quantities">
                  <thead><tr><th>股票</th><th>期初数量（股）</th><th>期末数量（股）</th><th>变动（股）</th></tr></thead>
                  <tbody>
                    <tr v-for="q in changeCheck.quantityChanges" :key="q.instrumentId">
                      <td>{{q.instrumentId}}</td><td class="num">{{q.fromQty}}</td><td class="num">{{q.toQty}}</td><td class="num">{{q.delta>0?'+':''}}{{q.delta}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else-if="changeCheck.quantityReason" class="hint small" data-test="change-quantity-reason">{{changeCheck.quantityReason}}</p>
          </template>
          <p v-else class="hint">尚无归因数据，暂无法核对两次估值。</p>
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
      <p v-else-if="analysis&&!valuations.length" class="hint small" data-test="analytics-empty-guide">保存 1 个完整估值日后可查看持仓集中度与行业风险；累计 2 个交易日后自动生成资产曲线、回撤、收益归因与沪深 300 基准对照。</p>
    </template>
  </section>
</template>

<style scoped>
.analytics-panel{background:light-dark(white,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin:24px 0}
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;flex-wrap:wrap}
h2{font-size:20px;margin:0}
.heading-title{display:flex;align-items:center;gap:2px;flex-wrap:wrap}
.heading-title h3,.heading-title h4{margin:0}
.valuation-rule{display:flex;align-items:center;gap:2px;margin:2px 0}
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
.data-table .wrap{white-space:normal;min-width:220px}
.data-table .num{font-variant-numeric:tabular-nums;text-align:right}
.data-table .muted{color:light-dark(#6b7280,#9ca3af)}
.check-state{color:light-dark(#166534,#86efac)}
li[data-state="warn"] .check-state{color:light-dark(#92400e,#fcd34d)}
li[data-state="unavailable"] .check-state{color:light-dark(#6b7280,#9ca3af)}
.plain-list{margin:6px 0;padding-left:20px;line-height:1.7}
.small{font-size:13px}
.hint{color:light-dark(#4b5563,#c8d0da)}
.warning{color:light-dark(#92400e,#fcd34d)}
.error{color:light-dark(#aa2836,#ffabab);margin:8px 0}
.notice{color:light-dark(#166534,#86efac);margin:8px 0}
.load-error{margin:10px 0}
@media(max-width:760px){.analytics-panel{padding:18px}}
.industry-band{display:grid;grid-template-columns: minmax(0,1fr) minmax(0,2fr) auto;align-items:center;gap:12px;margin:12px 0}.industry-band progress{width:100%;accent-color:#4278dc}
</style>
