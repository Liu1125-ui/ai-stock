<script setup lang="ts">
import TechnicalCheck from '../../components/TechnicalCheck.vue'

import AlertStockInput from './AlertStockInput.vue'
import {useUnsavedDraft} from '../../router/useUnsavedDraft'
import ServerSignals from '../../components/ServerSignals.vue'
import PageState from '../../components/PageState.vue'
import {computed,ref,watch,onUnmounted} from 'vue'
import {analysisReturn,listReturn,validStock} from '../../router/listContext'
import {useRoute} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import {ApiError} from '../../api/auth'
import {listAlerts,createAlert,patchAlert,type AlertRule,type AlertCheck,type AlertCondition,type AlertCreate} from '../../api/alerts'
import {summaries} from '../../api/market'
import TriggerHistoryPanel from '../messages/TriggerHistoryPanel.vue'
const auth=useAuthStore(),route=useRoute()
const returnTarget=computed(()=>listReturn(route.query.from)||analysisReturn(route.query.from,route.query.instrumentId))
const historyRule=ref(''),listError=ref('')
const recentChecks=ref<Record<string,AlertCheck>>({})
const stockNames=ref<Record<string,string>>({})
const rows=ref<AlertRule[]>([]),page=ref(1),total=ref(0),loading=ref(false),busy=ref(false),error=ref(''),success=ref('')
const instrument=ref(''),techStock=ref(''),condition=ref<AlertCondition>('PRICE_ABOVE'),threshold=ref(''),referencePrice=ref(''),editing=ref<AlertRule|null>(null),editConflict=ref(false)
const stopTarget=ref<AlertRule|null>(null)
const dirty=computed(()=>!!auth.profile&&(
 instrument.value!==(editing.value?.instrumentId??validStock(route.query.instrumentId))||
 condition.value!==(editing.value?.condition??'PRICE_ABOVE')||
 threshold.value!==(editing.value?.threshold??'')||
 referencePrice.value!==(editing.value?.referencePrice??'')
))
const discardDraft=useUnsavedDraft(dirty,'预警规则草稿')
function cancelEdit(){if(discardDraft())reset()}
function changeEnabled(rule:AlertRule){
 if(rule.enabled)stopTarget.value=rule
 else void toggle(rule)
}
async function confirmStop(){
 const target=stopTarget.value
 if(!target||busy.value)return
 stopTarget.value=null
 await toggle(target)
}
const options:{value:AlertCondition;label:string;group:string}[]=[
 {value:'PRICE_ABOVE',label:'收盘价 > 阈值',group:'价格类'},
 {value:'PRICE_BELOW',label:'收盘价 < 阈值',group:'价格类'},
 {value:'DAILY_RISE',label:'日涨幅 > 阈值（%）',group:'价格类'},
 {value:'DAILY_FALL',label:'日跌幅 > 阈值（%）',group:'价格类'},
 {value:'ABOVE_MA20',label:'收盘价突破 MA20（倍）',group:'均线量能类'},
 {value:'BELOW_MA20',label:'收盘价跌破 MA20（倍）',group:'均线量能类'},
 {value:'ABOVE_MA60',label:'收盘价突破 MA60（倍）',group:'均线量能类'},
 {value:'BELOW_MA60',label:'收盘价跌破 MA60（倍）',group:'均线量能类'},
 {value:'AMOUNT_SURGE',label:'成交额 ≥ 5 日均额（倍）',group:'均线量能类'},
 {value:'COST_GAIN_PCT',label:'相对成本盈利 ≥ 阈值（%）',group:'成本止盈止损类'},
 {value:'COST_LOSS_PCT',label:'相对成本亏损 ≥ 阈值（%）',group:'成本止盈止损类'},
]
const optionGroups=computed(()=>['价格类','均线量能类','成本止盈止损类'].map(name=>({name,items:options.filter(o=>o.group===name)})))
const needsRefPrice=computed(()=>condition.value==='COST_GAIN_PCT'||condition.value==='COST_LOSS_PCT')
const thresholdLabel=computed(()=>{
 if(condition.value.startsWith('PRICE_'))return '价格阈值（元，未复权）'
 if(condition.value.startsWith('ABOVE_MA')||condition.value.startsWith('BELOW_MA')||condition.value==='AMOUNT_SURGE')return '倍数阈值（默认 1 或 2）'
 return '幅度阈值（%，输入正数）'
})
function compactAlertNum(raw:string){
 const n=Number(raw)
 if(!Number.isFinite(n))return raw
 return n.toFixed(2).replace(/\.?0+$/,'')===String(n)?String(n):n.toFixed(2)
}
function stockLabel(id:string){
 const name=stockNames.value[id]
 return name?`${name}（${id}）`:id
}
async function hydrateNames(list:AlertRule[]){
 const ids=[...new Set(list.map(r=>r.instrumentId))].filter(id=>!stockNames.value[id])
 if(!ids.length)return
 try{
  const items=await summaries(ids)
  const next={...stockNames.value}
  for(const item of items){
   const n=item.displayName?.trim()
   if(item.displayNameVerified&&n&&n!==item.instrumentId)next[item.instrumentId]=n
  }
  stockNames.value=next
 }catch{/* optional labels */}
}
function formatRuleValue(rule:AlertRule){
 if(rule.condition.startsWith('PRICE_'))return `${compactAlertNum(rule.threshold)}元`
 if(rule.condition.startsWith('DAILY_')||rule.condition.startsWith('COST_'))return `${compactAlertNum(rule.threshold)}%${rule.referencePrice?`（基准 ${compactAlertNum(rule.referencePrice)}元）`:''}`
 return `${compactAlertNum(rule.threshold)}倍`
}
let epoch=0,loadSequence=0,pending:AlertCreate|undefined
const checkLabels:Record<string,string>={
 RUNNING:'正在检查',
 TRIGGERED:'已触发，站内提醒已生成',
 ALREADY_TRIGGERED:'当日已触发',
 NOT_MET:'已检查，未触发',
 SKIPPED_STALE:'行情待更新或版本已变化',
 EVIDENCE_UNAVAILABLE:'行情缺失或待核验',
 FAILED:'检查失败',
 SKIPPED_NOT_EFFECTIVE:'当日规则尚未生效',
 SKIPPED_RULE_CHANGED:'检查期间规则已修改',
 SKIPPED_INACTIVE:'规则或账号已停用',
}
const checkTime=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',dateStyle:'medium',timeStyle:'short'})
function checkLabel(rule:AlertRule){
 const check=recentChecks.value[rule.id]
 if(check)return checkLabels[check.state]??'检查状态待确认'
 if(!rule.enabled)return '规则已停用'
 if(rule.evaluationAvailability==='NOT_ENABLED')return '自动检查尚未启用'
 return '自动检查已启用 · 暂无当前版本的检查记录'
}
function displayCheckTime(value:string){
 const date=new Date(value)
 return Number.isNaN(date.getTime())?'暂无':checkTime.format(date)
}
const label=(value:string)=>options.find(x=>x.value===value)?.label||value
function reset(){instrument.value=validStock(route.query.instrumentId);condition.value='PRICE_ABOVE';threshold.value='';referencePrice.value='';editing.value=null;editConflict.value=false;pending=undefined}
function valid(){const value=threshold.value,price=condition.value.startsWith('PRICE_');if(!/^(SH|SZ)[0-9]{6}$/.test(instrument.value)||!/^\d{1,14}(\.\d{1,6})?$/.test(value)||!/[1-9]/.test(value))return false;if(needsRefPrice.value&&(!/^\d{1,14}(\.\d{1,6})?$/.test(referencePrice.value)||!/[1-9]/.test(referencePrice.value)))return false;if(condition.value.startsWith('DAILY_')||condition.value==='COST_LOSS_PCT')return (!value.includes('.')||value.split('.')[1]!.length<=4)&&Number(value)<=100;if(condition.value==='COST_GAIN_PCT')return (!value.includes('.')||value.split('.')[1]!.length<=4)&&Number(value)<=1000;if(condition.value.startsWith('ABOVE_MA')||condition.value.startsWith('BELOW_MA'))return (!value.includes('.')||value.split('.')[1]!.length<=4)&&Number(value)<=10;if(condition.value==='AMOUNT_SURGE')return (!value.includes('.')||value.split('.')[1]!.length<=4)&&Number(value)<=100;return price}
async function load(target=page.value){const generation=epoch,sequence=++loadSequence;loading.value=true;listError.value='';try{const result=await listAlerts(target);if(generation!==epoch||sequence!==loadSequence)return;rows.value=result.items;void hydrateNames(result.items);recentChecks.value=result.recentChecks??{};page.value=result.page;total.value=result.total}catch(e){if(generation===epoch&&sequence===loadSequence)listError.value=(e as Error).message}finally{if(generation===epoch&&sequence===loadSequence)loading.value=false}}
function edit(rule:AlertRule){if(busy.value||!discardDraft())return;stopTarget.value=null;editing.value=rule;editConflict.value=false;instrument.value=rule.instrumentId;condition.value=rule.condition as AlertCondition;threshold.value=rule.threshold;referencePrice.value=rule.referencePrice??'';pending=undefined;success.value='';error.value=''}
async function save(){if(busy.value||editConflict.value||!auth.profile)return;if(!/^(SH|SZ)[0-9]{6}$/.test(instrument.value)){error.value='请从搜索结果中选择股票，或输入完整代码（如 SH600030）';return}if(!valid()){error.value='请检查股票代码、正数阈值及基准成本价（如适用）';return}const generation=epoch;busy.value=true;error.value='';success.value='';const refExtra=needsRefPrice.value?{referencePrice:referencePrice.value}:{};try{if(editing.value){await patchAlert(editing.value.id,{revision:editing.value.revision,condition:condition.value,threshold:threshold.value,...refExtra})}else{const refCheck=needsRefPrice.value?referencePrice.value:undefined;if(!pending||pending.instrumentId!==instrument.value||pending.condition!==condition.value||pending.threshold!==threshold.value||pending.referencePrice!==refCheck)pending={requestId:crypto.randomUUID(),instrumentId:instrument.value,condition:condition.value,threshold:threshold.value,...refExtra};await createAlert(pending)}if(generation!==epoch)return;success.value=editing.value?'规则已修改':'规则已保存';reset();await load(1)}catch(e){if(generation!==epoch)return;error.value=(e as Error).message;if(e instanceof ApiError&&e.code==='ALERT_REVISION_CONFLICT'){editConflict.value=true;error.value='规则已在其他页面修改。已保留草稿，请在列表中重新点击修改，核对最新规则后再保存。';await load()}}finally{if(generation===epoch)busy.value=false}}
async function toggle(rule:AlertRule){if(busy.value||!auth.profile)return;const generation=epoch;busy.value=true;error.value='';success.value='';try{await patchAlert(rule.id,{revision:rule.revision,enabled:!rule.enabled});if(generation!==epoch)return;success.value=rule.enabled?'规则已停用，后续自动检查暂停。历史提醒仍可查看。':'规则已启用，后续按新的生效日期检查。';if(editing.value?.id===rule.id){if(dirty.value)editConflict.value=true;else reset();}await load()}catch(e){if(generation!==epoch)return;error.value=(e as Error).message;if(e instanceof ApiError&&e.code==='ALERT_REVISION_CONFLICT')await load()}finally{if(generation===epoch)busy.value=false}}
watch(()=>auth.profile?.userId,owner=>{epoch++;loadSequence++;historyRule.value='';listError.value='';stopTarget.value=null;rows.value=[];recentChecks.value={};total.value=0;page.value=1;busy.value=false;loading.value=false;error.value='';success.value='';reset();if(owner)void load(1)},{immediate:true,flush:'sync'})
watch(()=>route.query.instrumentId,value=>{
 if(!busy.value&&!editing.value&&!pending&&!threshold.value)instrument.value=validStock(value)
})
watch(()=>route.query.ruleId,value=>{historyRule.value=typeof value==='string'?value:''},{immediate:true})
onUnmounted(()=>{epoch++;loadSequence++})
</script>
<template><main class="account-wrap"><section class="account-card wide"><router-link v-if="returnTarget" :to="returnTarget">{{returnTarget.path==='/watchlist'?'← 返回自选股':returnTarget.path==='/'?'← 返回行情':'← 返回行情分析'}}</router-link><p class="eyebrow">我的预警</p><h1>预警规则</h1><p class="hint">为股票设置收盘后日线条件，管理规则的启用与停用。</p>
<p class="hint small">自动检查在收盘后核对已发布日线，只检查规则生效日期之后的交易日。触发后可在消息中心查看站内提醒，邮件投递状态见对应消息。</p>
<PageState v-if="error" :kind="pending?'pending':'error'" :message="pending ? error+'。可填写原条件后重试保存，保留原请求编号。' : error"/><el-alert v-if="success" :title="success" type="success" :closable="false" role="status"/>
<section class="rule-form"><h2>{{editing?'修改规则':'新建规则'}}</h2><el-form label-position="top" @submit.prevent="save"><div class="rule-fields"><el-form-item label="股票名称或代码" for="alert-stock"><AlertStockInput v-model="instrument" :disabled="busy||!!editing"/></el-form-item><el-form-item label="预警条件"><el-select v-model="condition" :disabled="busy" aria-label="预警条件"><el-option-group v-for="grp in optionGroups" :key="grp.name" :label="grp.name"><el-option v-for="option in grp.items" :key="option.value" :label="option.label" :value="option.value"/></el-option-group></el-select></el-form-item><el-form-item :label="thresholdLabel"><el-input v-model="threshold" data-testid="threshold" :disabled="busy" inputmode="decimal" placeholder="输入正数" aria-label="阈值"/></el-form-item><el-form-item v-if="needsRefPrice" label="基准成本价（元）"><el-input v-model="referencePrice" data-testid="reference-price" :disabled="busy" inputmode="decimal" placeholder="例如 18.50" aria-label="基准成本价"/></el-form-item></div><p class="hint small">价格与成本规则比较当日未复权收盘价。成本止盈止损以设定时填入的持仓成本为准，加减仓后请更新规则。涨跌幅规则用后复权收盘价计算。均线/量能规则在扩展证据就绪后自动评估。</p><el-button type="primary" data-testid="create-alert" :disabled="busy||editConflict||!auth.profile" :loading="busy" @click="save">{{editing?'保存修改':'保存规则'}}</el-button><el-button v-if="editing" :disabled="busy" @click="cancelEdit">取消修改</el-button></el-form></section>
<div class="rule-list-head"><h2>已保存规则（{{total}}）</h2><el-button :disabled="loading||busy" @click="load()">刷新列表</el-button></div><PageState v-if="loading" kind="loading" message="正在读取规则…"/><PageState v-if="listError" kind="error" :message="listError"/><PageState v-else-if="!loading&&!rows.length" kind="empty" message="暂无规则，可在上方新建，或从股票详情页进入设置。"/><div v-if="rows.length" class="rule-table-wrap" tabindex="0" role="region" aria-label="预警规则及最近检查"><table><caption class="hint small">只检查生效日期之后的交易日；重新启用或修改条件将更新生效日期。</caption><thead><tr><th>股票</th><th>条件与阈值</th><th class="nowrap">状态</th><th class="nowrap">生效日期之后</th><th>最近检查</th><th>操作</th></tr></thead><tbody><tr v-for="rule in rows" :key="rule.id"><td class="nowrap"><router-link :to="'/market/'+rule.instrumentId">{{stockLabel(rule.instrumentId)}}</router-link></td><td :title="'原始阈值 '+rule.threshold">{{label(rule.condition)}} {{formatRuleValue(rule)}}</td><td class="nowrap">{{rule.enabled?'已启用':'已停用'}}</td><td class="nowrap">{{rule.effectiveAfterTradeDate}}</td>
<td class="rule-check">
 <strong>{{checkLabel(rule)}}</strong>
 <template v-if="recentChecks[rule.id]">
  <time :datetime="recentChecks[rule.id]!.checkedAt">{{displayCheckTime(recentChecks[rule.id]!.checkedAt)}}</time>
  <span>行情日期 {{recentChecks[rule.id]!.tradeDate??'暂无'}}</span>
 </template>
</td><td class="rule-actions"><el-button data-testid="trigger-history" @click="historyRule=rule.id">触发历史</el-button><el-button :disabled="busy" @click="edit(rule)">修改</el-button><el-button data-testid="toggle-rule" :disabled="busy" @click="changeEnabled(rule)">{{rule.enabled?'停用':'启用'}}</el-button></td></tr></tbody></table></div><el-pagination v-if="total>20" :current-page="page" :page-size="20" :total="total" layout="prev,pager,next" :disabled="loading||busy" @current-change="load"/>
<section v-if="stopTarget" class="stop-confirm" role="group" aria-label="确认停用预警">
 <p>停用 {{stockLabel(stopTarget.instrumentId)}} 的这条规则后，系统将停止后续自动检查。历史提醒仍可查看，已交给邮件服务器的通知无法撤回。</p>
 <el-button data-testid="confirm-stop-rule" :disabled="busy" @click="confirmStop">确认停用</el-button>
 <el-button @click="stopTarget=null">取消</el-button>
</section>
<TriggerHistoryPanel v-if="historyRule" :rule-id="historyRule"/></section><section v-if="auth.profile" class="account-card wide tech-card"><div class="tech-picker"><label class="tech-label" for="tech-track-stock">选择要跟踪的股票（独立于上方新建规则表单）<AlertStockInput input-id="tech-track-stock" v-model="techStock" :disabled="busy"/></label></div><ServerSignals :key="auth.profile.userId+'tech'" :stock="techStock"/><TechnicalCheck :key="auth.profile.userId" :owner="auth.profile.userId" :id="techStock||instrument"/></section></main></template>
<style scoped>.rule-form{border-block:1px solid var(--border);padding:24px 0;margin:24px 0}.rule-fields{display:grid;grid-template-columns:1fr 1.3fr 1fr;gap:20px}.rule-fields .el-select{width:100%}.rule-list-head{display:flex;justify-content:space-between;align-items:center;gap:16px}.rule-list-head h2{margin:0}.rule-table-wrap{overflow-x:auto;margin-top:20px}table{width:100%;border-collapse:collapse;min-width:780px;text-align:left}caption{text-align:left;caption-side:bottom;padding-top:12px}th,td{padding:14px 12px;border-bottom:1px solid var(--border)}th{background:var(--canvas);font-size:14px;white-space:nowrap}.nowrap{white-space:nowrap}.rule-actions{white-space:nowrap}.rule-check{min-width:160px}.tech-card{margin-top:20px}.tech-picker{max-width:360px;margin-bottom:8px}.tech-label{display:flex;flex-direction:column;gap:6px;font-size:14px;color:var(--muted)}.stop-confirm{margin:14px 0;padding:12px 16px;border:1px solid var(--border);border-radius:8px;background:var(--canvas)}.rule-check time,.rule-check span{display:block;color:var(--muted);font-size:13px}@media(max-width:700px){.rule-fields{grid-template-columns:1fr;gap:0}.rule-list-head{align-items:flex-start}}</style>
