<script setup lang="ts">
import {ref,reactive,computed,watch,onUnmounted} from 'vue'
import {useAuthStore} from '../../../stores/auth'
import * as api from '../../../api/marketQuality'
import type {QualityMarket,QualityQuery,QualityReport} from '../../../api/marketQuality'
import {MARKET_OPTIONS,REASON_ORDER,shanghaiToday,defaultQualityQuery,validateQualityQuery,formatQueriedAt,formatCoverage,coverageWidth,reasonLabel,reasonNote,marketLabel,securityTypeLabel} from './qualityPresentation'
const auth=useAuthStore()
const initial=defaultQualityQuery()
const calendarNote=ref('')
const draft=reactive({market:initial.market as string,date:initial.date})
const applied=ref<QualityQuery>({...initial})
const report=reactive<{data:QualityReport|null;busy:boolean;error:string;stale:boolean}>({data:null,busy:false,error:'',stale:false})
const data=computed(()=>report.data)
const denied=ref(false),formError=ref('')
const canRead=computed(()=>auth.profile?.role==='ADMIN'&&!denied.value)
const staleNote=computed(()=>report.stale&&report.data?' · 尚未刷新，以下保留上次成功查询结果（查询时间 '+formatQueriedAt(report.data.queriedAt)+'）。':'')
let alive=true,epoch=0
function identity(){return auth.profile?auth.profile.userId+':'+auth.profile.role:''}
function clear(){calendarNote.value='';epoch++;Object.assign(report,{data:null,busy:false,error:'',stale:false})}
function messageOf(error:unknown){return (error as {message?:string}|null)?.message||'数据质量暂不可用，请稍后刷新'}
function deny(){denied.value=true;clear();void Promise.resolve().then(()=>auth.refresh()).catch(()=>{})}
async function load(){
  if(!canRead.value||report.busy)return
  const query={...applied.value},n=epoch,owner=identity()
  report.busy=true;report.error=''
  try{
    let value=await api.getQuality(query)
    if(!alive||n!==epoch||owner!==identity()||!canRead.value)return
    if(value.lastOpenDate && value.lastOpenDate<query.date){
      const previous=value.lastOpenDate
      const result=await api.getQuality({market:query.market,date:previous})
      if(!alive||n!==epoch||owner!==identity()||!canRead.value)return
      if(result.lastOpenDate!==previous)throw new Error('交易日历已更新，请重新查询')
      calendarNote.value=query.date+' 休市，已自动回退至最近交易日 '+previous+'。'
      draft.date=previous
      applied.value={market:query.market,date:previous}
      value=result
    }else if(!value.lastOpenDate){
      calendarNote.value='交易日历未确认所选日期，请先核对是否休市。'
    }else calendarNote.value=''
    report.data=value;report.stale=false
  }catch(error){
    if(!alive||n!==epoch||owner!==identity())return
    const status=(error as {status?:number}|null)?.status
    if(status===401||status===403){deny();return}
    report.error=messageOf(error);report.stale=report.data!==null
  }finally{
    if(alive&&n===epoch&&owner===identity())report.busy=false
  }
}
function submit(){
  if(report.busy||!canRead.value)return
  const error=validateQualityQuery(draft)
  formError.value=error
  if(error)return
  const day=new Date(draft.date+'T00:00:00Z').getUTCDay()
  if(day===0||day===6){
    formError.value='周末休市，不统计日线缺失。请选择交易日，当前报表未变。'
    return
  }
  const next:QualityQuery={market:draft.market as QualityMarket,date:draft.date}
  if(next.market!==applied.value.market||next.date!==applied.value.date)clear()
  applied.value=next
  void load()
}
watch([()=>auth.profile?.userId,()=>auth.profile?.role],()=>{
  const fresh=defaultQualityQuery()
  draft.market=fresh.market;draft.date=fresh.date
  applied.value={...fresh}
  clear();denied.value=false;formError.value=''
  if(canRead.value)void load()
},{immediate:true,flush:'sync'})
onUnmounted(()=>{alive=false;epoch++})
</script>
<template>
  <main class="dq-page">
    <header class="dq-header">
      <p class="eyebrow">管理员 · 数据质量</p>
      <h1>行情数据质量</h1>
      <p class="hint">按市场与上海日期核对当日行情覆盖：期望范围是该市场全部非演示证券；每只取最新可用版本后检查当日日线。只读查询，不触发采集、补取或修复；本页不跨库读取失败任务。</p>
    </header>
    <p v-if="denied" role="alert" class="dq-error" data-test="quality-denied">管理员访问已失效，数据质量数据已清空。请重新确认管理员账号后再查询。</p>
    <p v-else-if="!canRead" role="status" class="dq-note" data-test="quality-forbidden">仅管理员可以查看数据质量。</p>
    <template v-else>
      <section class="dq-card" data-test="quality-query-section">
        <h2>查询条件</h2>
        <form class="dq-form" data-test="quality-form" @submit.prevent="submit">
          <label>市场
            <select v-model="draft.market" name="market" data-test="quality-market" :disabled="report.busy">
              <option v-for="item in MARKET_OPTIONS" :key="item.value" :value="item.value">{{item.label}}</option>
            </select>
          </label>
          <label>日期
            <input v-model="draft.date" name="date" type="date" data-test="quality-date" :disabled="report.busy"/>
          </label>
          <div class="dq-actions">
            <button type="submit" data-test="quality-submit" :disabled="report.busy">{{report.busy?'查询中…':'查询数据质量'}}</button>
          </div>
        </form>
        <p v-if="formError" role="alert" class="dq-error" data-test="quality-form-error">{{formError}}</p>
        <p class="small hint">日期按上海自然日解释，不能晚于上海今天；修改条件后点击“查询数据质量”才会生效。</p>
        <p v-if="initial.date!==shanghaiToday()&&applied.date===initial.date" class="dq-note" role="status">当前尚未完成今日收盘采集（或属周末休市），默认查看最近交易日（{{initial.date}}）。如遇节假日，按沪深交易日历继续回退。</p>
        <p v-if="calendarNote" role="status" class="dq-note">{{calendarNote}}</p><p class="dq-applied" data-test="quality-applied">当前已应用：{{marketLabel(applied.market)}} · {{applied.date}}</p>
      </section>
      <p v-if="report.error" role="alert" class="dq-error" data-test="quality-error">{{report.error}}{{staleNote}}</p>
      <p v-if="report.busy" role="status" data-test="quality-loading">正在查询数据质量…</p>
      <p v-else-if="!data&&!report.error" role="status" class="dq-note" data-test="quality-idle">请选择市场与日期后查询。</p>
      <p v-if="!data&&!report.busy&&report.error" role="status" class="dq-note" data-test="quality-load-failed">本次查询未取得数据，不显示或推测覆盖率结论，请稍后重试。</p>
      <template v-if="data">
        <section class="dq-card" data-test="quality-summary" :aria-busy="report.busy">
          <div class="dq-section-head">
            <h2>覆盖率汇总</h2>
            <p class="small">查询时间：{{formatQueriedAt(data.queriedAt)}}（上海时间）</p>
          </div>
          <p class="dq-scope">市场：{{marketLabel(data.market)}} · 日期：{{data.date}} · 口径版本：{{data.definitionVersion}}</p>
          <p v-if="data.market==='HK'" class="dq-note" role="note" data-test="quality-hk-scope">港股当前仅按固定试点（HK00700、HK09988）与自选股范围采集（来源 futu-opend），暂未全量采集全市场目录；未纳入采集范围的港股仍计为无可用版本。</p>
          <dl class="dq-kpis">
            <div><dt>期望证券</dt><dd data-test="expected-count">{{data.expectedCount}}</dd></div>
            <div><dt>已覆盖</dt><dd data-test="covered-count">{{data.coveredCount}}</dd></div>
            <div><dt>缺失</dt><dd data-test="missing-count">{{data.missingCount}}</dd></div>
            <div><dt>覆盖率</dt><dd data-test="coverage-percent">{{formatCoverage(data)}}</dd></div>
          </dl>
          <div v-if="data.bySecurityType.length" class="dq-types" data-test="quality-by-type">
            <p class="small">按证券类型拆分（合计与上表对账）：</p>
            <ul>
              <li v-for="item in data.bySecurityType" :key="item.securityType" :data-test="'quality-type-'+item.securityType">
                {{securityTypeLabel(item.securityType)}} {{item.coveredCount}}/{{item.expectedCount}}
                <template v-if="item.missingCount">（缺 {{item.missingCount}}）</template>
                · {{item.coveragePercent===null?'无法计算':item.coveragePercent.toFixed(2)+'%'}}
              </li>
            </ul>
          </div>
          <div v-if="data.expectedCount===0" class="dq-note dq-empty" role="status" data-test="quality-empty">该市场当前证券目录为空（期望 0 只），无法计算覆盖率，不显示为 100%。请确认市场选择或证券目录后再判断。</div>
          <template v-else>
            <div class="dq-bar" data-test="quality-bar" role="img" :aria-label="'当日覆盖率 '+formatCoverage(data)"><span :style="{width:coverageWidth(data)}"></span></div>
            <p v-if="data.missingCount===0" class="dq-note dq-ok" data-test="quality-full">当日期望证券全部覆盖（{{data.coveredCount}}/{{data.expectedCount}}）；仍需结合任务与版本信息判断数据是否满足使用要求。</p>
            <p v-else class="dq-note" data-test="quality-partial">存在 {{data.missingCount}} 只缺失；covered + missing = expected（{{data.coveredCount}} + {{data.missingCount}} = {{data.expectedCount}}）。缺失原因见下方。</p>
          </template>
        </section>
        <section class="dq-card" data-test="quality-reasons">
          <h2>缺失原因计数与样本</h2>
          <p v-if="!data.reasons.length" class="dq-note dq-ok" data-test="quality-no-reasons">未发现缺失原因。</p>
          <template v-else>
            <div class="dq-scroll" tabindex="0" role="region" aria-label="缺失原因计数与样本表，可横向滚动">
              <table class="dq-table">
                <caption class="sr-only">缺失原因计数与样本；样本取自下方返回的缺失明细，每原因最多 10 个。</caption>
                <thead><tr><th scope="col">原因</th><th scope="col">数量</th><th scope="col">样本（证券代码）</th></tr></thead>
                <tbody>
                  <tr v-for="reason in data.reasons" :key="reason.code" :data-test="'reason-'+reason.code">
                    <th scope="row"><span>{{reasonLabel(reason.code)}}</span><code>{{reason.code}}</code></th>
                    <td>{{reason.count}}</td>
                    <td>
                      <span v-if="!reason.samples.length" class="dq-muted">样本未包含在返回的明细范围内</span>
                      <span v-for="sample in reason.samples" :key="sample" class="dq-chip">{{sample}}</span>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p class="small hint">原因计数为全量缺失；样本只从下方返回的缺失明细中选取（每原因最多 10 个），每条样本都能在明细中以相同原因找到。原因计数合计等于缺失数。</p>
          </template>
          <details class="dq-legend">
            <summary>查看原因判定口径</summary>
            <dl>
              <template v-for="code in REASON_ORDER" :key="code">
                <dt>{{reasonLabel(code)}} <code>{{code}}</code></dt>
                <dd>{{reasonNote(code)}}</dd>
              </template>
            </dl>
          </details>
        </section>
        <section class="dq-card" data-test="quality-missing">
          <h2>缺失明细</h2>
          <p class="small">按证券代码升序；明细上限 {{data.detailLimit}} 条，原因计数为全量。已覆盖证券不在此列出。</p>
          <p v-if="data.detailTruncated" class="dq-note dq-warn" role="status" data-test="quality-truncated">缺失明细共 {{data.missingCount}} 条，超过明细上限 {{data.detailLimit}} 条，页面仅显示前 {{data.missing.length}} 条；原因计数仍为全量，样本仅取自这 {{data.missing.length}} 条。</p>
          <p v-if="!data.missing.length" class="dq-note dq-ok" data-test="quality-missing-empty">没有缺失明细。</p>
          <div v-else class="dq-scroll" tabindex="0" role="region" aria-label="缺失明细表，可横向滚动">
            <table class="dq-table">
              <caption class="sr-only">缺失证券代码与原因</caption>
              <thead><tr><th scope="col">证券代码</th><th scope="col">原因</th></tr></thead>
              <tbody>
                <tr v-for="item in data.missing" :key="item.instrumentId">
                  <td><code>{{item.instrumentId}}</code></td>
                  <td>{{reasonLabel(item.reason)}} <code>{{item.reason}}</code></td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
        <section class="dq-card" data-test="quality-failed-tasks">
          <h2>失败任务</h2>
          <p>数据质量不跨库读取调度任务；可跳转到任务管理，查看当日（{{data.failedTasks.createdFrom}}）失败的行情更新任务。</p>
          <p class="dq-link-row">
            <a :href="data.failedTasks.link" data-test="failed-tasks-link" rel="noopener">查看当日失败行情更新任务</a>
            <span class="small">筛选：type={{data.failedTasks.type}} · state={{data.failedTasks.state}} · createdFrom={{data.failedTasks.createdFrom}} · createdTo={{data.failedTasks.createdTo}}</span>
          </p>
          <p class="small hint">跳转仅在任务管理中按类型/状态/创建日期筛选，不代表失败任务与上方缺失证券一一对应。</p>
        </section>
      </template>
    </template>
  </main>
</template>
<style>
.dq-page{max-width:1180px;margin:auto;padding:32px 24px 64px;min-width:0}
.dq-header h1{font-size:30px;margin:8px 0}
.dq-header .hint{max-width:900px}
.dq-card{background:var(--surface);border:1px solid var(--border);border-radius:12px;padding:24px;margin:24px 0;min-width:0}
.dq-card h2{font-size:21px;margin:0 0 16px}
.dq-section-head{display:flex;justify-content:space-between;align-items:baseline;gap:12px;flex-wrap:wrap}
.dq-section-head h2{margin:0}
.dq-scope{margin:12px 0 0;color:var(--muted);overflow-wrap:anywhere}
.dq-form{display:flex;flex-wrap:wrap;align-items:end;gap:12px;margin:8px 0 12px}
.dq-form label{display:flex;flex-direction:column;gap:6px;font-weight:600}
.dq-page input,.dq-page select,.dq-page button{font:inherit;min-height:44px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);padding:8px 12px;max-width:100%}
.dq-page button{cursor:pointer;color:var(--accent)}
.dq-page button:disabled{opacity:.55;cursor:default}
.dq-page input:focus-visible,.dq-page select:focus-visible,.dq-page button:focus-visible,.dq-page summary:focus-visible,.dq-scroll:focus-visible,.dq-page a:focus-visible{outline:3px solid var(--accent);outline-offset:3px}
.dq-actions{display:flex;flex-wrap:wrap;gap:10px}
.dq-applied{margin:12px 0 0;font-weight:600;overflow-wrap:anywhere}
.dq-kpis{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:16px;margin:20px 0 8px}
.dq-kpis>div{padding:16px;background:var(--canvas);border-radius:8px;min-width:0}
.dq-kpis dt{font-size:14px;color:var(--muted)}
.dq-kpis dd{margin:8px 0 0;font-size:24px;line-height:1.4;font-weight:700;overflow-wrap:anywhere}
.dq-bar{height:12px;border-radius:6px;background:var(--canvas);border:1px solid var(--border);overflow:hidden;margin:14px 0}
.dq-bar span{display:block;height:100%;background:var(--accent)}
.dq-note{margin:12px 0 0;padding:12px 14px;border-radius:8px;background:var(--canvas);overflow-wrap:anywhere}
.dq-empty,.dq-warn{background:light-dark(#fff6e7,#372f20);color:light-dark(#754500,#ffda95)}
.dq-ok{background:light-dark(#eef8f0,#1b3324);color:light-dark(#1c5c2e,#a8e6b8)}
.dq-error{margin:16px 0;padding:12px 14px;border-radius:8px;color:light-dark(#a21c23,#ffabab);background:light-dark(#fff0f0,#372f20);overflow-wrap:anywhere}
.dq-scroll{position:relative;max-width:100%;overflow-x:auto;margin:16px 0;border:1px solid var(--border);border-radius:8px}
.dq-table{border-collapse:collapse;width:100%;min-width:520px;font-size:14px;text-align:left}
.dq-table th,.dq-table td{padding:12px 14px;border-bottom:1px solid var(--border);vertical-align:top;overflow-wrap:anywhere}
.dq-table thead th{background:var(--canvas);font-weight:600}
.dq-table tbody th{font-weight:600}
.dq-table code,.dq-page code{font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:12px;background:var(--canvas);border-radius:4px;padding:1px 5px;overflow-wrap:anywhere}
.dq-table tbody th code{display:inline-block;margin-top:4px}
.dq-chip{display:inline-block;margin:2px 6px 2px 0;padding:2px 8px;border:1px solid var(--border);border-radius:999px;background:var(--canvas);font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:12px;overflow-wrap:anywhere}
.dq-muted{color:var(--muted)}
.dq-legend{margin:16px 0 0;overflow-wrap:anywhere}
.dq-legend summary{cursor:pointer;min-height:44px;padding:8px 0;font-weight:600}
.dq-legend dl{display:grid;grid-template-columns:minmax(190px,1fr) minmax(0,3fr);gap:8px 20px;margin:8px 0 0}
.dq-legend dt{font-weight:600}
.dq-legend dd{margin:0}
.dq-link-row{display:flex;flex-wrap:wrap;gap:10px;align-items:baseline;margin:12px 0}
.dq-link-row a{min-height:44px;display:inline-flex;align-items:center;font-weight:600;overflow-wrap:anywhere}
.dq-page .small{font-size:13px;color:var(--muted);overflow-wrap:anywhere}
.dq-page .hint{margin:8px 0 0}
.sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
@media(max-width:640px){
  .dq-page{padding:24px 12px 48px}
  .dq-card{padding:20px 14px}
  .dq-header h1{font-size:24px}
  .dq-form{align-items:stretch}
  .dq-form label{width:100%}
  .dq-form input,.dq-form select{width:100%}
  .dq-actions{width:100%}
  .dq-actions button{width:100%}
  .dq-kpis{grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
  .dq-kpis dd{font-size:21px}
  .dq-legend dl{grid-template-columns:1fr;gap:2px 0}
  .dq-legend dd{margin-bottom:10px}
}
</style>
