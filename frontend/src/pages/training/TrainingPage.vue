<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch,defineAsyncComponent} from 'vue'
import {ApiError} from '../../api/auth'
import {submitTraining,trainingHistory,trainingMetrics,trainingOptions,trainingStatus,
  type TrainingMetrics,type TrainingStatus,type TrainingSummary} from '../../api/training'
import {useAuthStore} from '../../stores/auth'
import {shortVersionId} from '../../components/versionLabel'
import ModelResearchPanel from './ModelResearchPanel.vue'
import {
  buildExperimentCsv,buildExperimentJson,buildExperimentKey,configurationMeta,downloadTextFile,extractExperimentRow,
  type ExperimentRow,
} from './trainingExperiment'

const LossChart=defineAsyncComponent(()=>import('./TrainingLossChart.vue'))
const auth=useAuthStore()
const canSubmit=computed(()=>Boolean(auth.profile&&(auth.isAdmin||auth.profile.experimentAllowed)))
const options=ref<string[]>([])
const selectedOptions=ref<string[]>([])
const records=ref<TrainingSummary[]>([])
const cursor=ref<string|null>(null)
const selected=ref('')
const tasks=ref<TrainingStatus[]>([])
const report=ref<TrainingMetrics|null>(null)
const reportTask=ref('')
const loadedRows=ref<Record<string,ExperimentRow>>({})
const comparedKeys=ref<string[]>([])
const exportNotice=ref('')
type PendingSubmission={requestId:string;configurationIds:string[]}
const pending=ref<PendingSubmission|null>(null)
const loading=ref(false)
const submitting=ref(false)
const statusBusy=ref(false)
const metricsBusy=ref(false)
const error=ref('')
const statusError=ref('')
const metricsError=ref('')
let generation=0
let selection=0
let timer:number|undefined

const labels:Record<TrainingStatus['state'],string>={
  AWAITING_DISPATCH:'已接单，等待调度',DISPATCH_CONFLICT:'交接冲突',QUEUED:'排队中',RUNNING:'训练中',
  SUCCEEDED:'训练完成',FAILED:'训练失败',CANCELLED:'已取消',STATUS_UNAVAILABLE:'状态暂不可查',
}

function message(value:unknown){
  if(value instanceof ApiError&&value.status===404)return '训练入口暂不可用，或该记录已不存在。'
  return value instanceof Error?value.message:'操作暂未完成。'
}
function storageKey(){return 'aistock:training-submission:'+auth.profile?.userId}
function loadPending():PendingSubmission|null{
  try {
    const value=JSON.parse(sessionStorage.getItem(storageKey())||'null')
    if(!value||typeof value.requestId!=='string')return null
    const ids:unknown[]=Array.isArray(value.configurationIds)?value.configurationIds:[value.configurationId]
    if(ids.length>=1&&ids.length<=3&&ids.every((id):id is string=>typeof id==='string'&&/^[a-z0-9][a-z0-9-]{0,63}$/.test(id))
      &&new Set(ids).size===ids.length)return {requestId:value.requestId,configurationIds:ids}
  } catch { /* A fresh submission can still use an in-memory identifier. */ }
  return null
}
function savePending(){
  try {
    if(pending.value)sessionStorage.setItem(storageKey(),JSON.stringify(pending.value))
    else sessionStorage.removeItem(storageKey())
  } catch { /* Keep the identifier in memory when browser storage is unavailable. */ }
}

async function loadHistory(append=false){
  if(loading.value)return
  const current=generation
  loading.value=true
  error.value=''
  try {
    const data=await trainingHistory(append?cursor.value??undefined:undefined)
    if(current!==generation)return
    records.value=append?[...records.value,...data.items]:data.items
    cursor.value=data.nextCursor
  } catch(reason){if(current===generation)error.value=message(reason)}
  finally {if(current===generation)loading.value=false}
}

async function refreshStatus(){
  if(!selected.value||statusBusy.value)return
  const current=generation, version=selection, requestId=selected.value
  statusBusy.value=true
  statusError.value=''
  try {
    const data=await trainingStatus(requestId)
    if(current===generation&&version===selection)tasks.value=data
  } catch(reason){if(current===generation&&version===selection)statusError.value=message(reason)}
  finally {if(current===generation&&version===selection)statusBusy.value=false}
}

function select(id:string){
  selection++
  selected.value=id
  tasks.value=[]
  report.value=null
  reportTask.value=''
  statusBusy.value=false
  metricsBusy.value=false
  metricsError.value=''
  void refreshStatus()
}

async function submit(){
  if(submitting.value||loading.value||!canSubmit.value||(!pending.value&&!selectedOptions.value.length))return
  const current=generation
  if(!pending.value)pending.value={requestId:crypto.randomUUID(),configurationIds:[...selectedOptions.value].sort()}
  const original=pending.value
  savePending()
  submitting.value=true
  error.value=''
  try {
    const receipt=await submitTraining(original.requestId,original.configurationIds)
    if(current!==generation)return
    if(receipt.requestId!==original.requestId)throw new Error('接单回执与原请求不一致。')
    pending.value=null
    savePending()
    select(receipt.requestId)
    await loadHistory()
  } catch(reason){
    if(current!==generation)return
    if(reason instanceof ApiError&&[400,403,409].includes(reason.status)){
      pending.value=null
      savePending()
    }
    error.value=message(reason)
  } finally {if(current===generation)submitting.value=false}
}

async function viewMetrics(taskId:string){
  if(!selected.value||metricsBusy.value)return
  const current=generation, version=selection, requestId=selected.value
  metricsBusy.value=true
  metricsError.value=''
  try {
    const data=await trainingMetrics(requestId,taskId)
    if(current===generation&&version===selection){
      report.value=data
      reportTask.value=taskId
      const task=tasks.value.find(item=>item.taskId===taskId)
      if(task){
        const row=extractExperimentRow(requestId,task,data)
        loadedRows.value={...loadedRows.value,[row.key]:row}
        if(!comparedKeys.value.includes(row.key)&&comparedKeys.value.length<6){
          comparedKeys.value=[...comparedKeys.value,row.key]
        }
      }
    }
  } catch(reason){if(current===generation&&version===selection)metricsError.value=message(reason)}
  finally {if(current===generation&&version===selection)metricsBusy.value=false}
}

function isCompared(taskId:string){
  if(!selected.value)return false
  return comparedKeys.value.includes(buildExperimentKey(selected.value,taskId))
}

function toggleCompare(task:TrainingStatus){
  if(!selected.value)return
  const key=buildExperimentKey(selected.value,task.taskId)
  if(comparedKeys.value.includes(key)){
    comparedKeys.value=comparedKeys.value.filter(item=>item!==key)
  } else if(loadedRows.value[key]&&comparedKeys.value.length<6){
    comparedKeys.value=[...comparedKeys.value,key]
  }
}

function removeCompare(key:string){
  comparedKeys.value=comparedKeys.value.filter(item=>item!==key)
}

function clearCompare(){
  comparedKeys.value=[]
  exportNotice.value=''
}

const comparedRows=computed(()=>comparedKeys.value.map(key=>loadedRows.value[key]).filter((row):row is ExperimentRow=>Boolean(row)))
const bestMae=computed(()=>{
  const vals=comparedRows.value.map(row=>row.mae).filter((val):val is number=>val!==null)
  return vals.length>1?Math.min(...vals):null
})

function exportCsv(){
  if(!comparedRows.value.length)return
  const stamp=new Date().toISOString().slice(0,10)
  downloadTextFile(`training-experiments-${stamp}.csv`,buildExperimentCsv(comparedRows.value),'text/csv;charset=utf-8')
  exportNotice.value=`已导出 ${comparedRows.value.length} 项实验的 CSV 摘要。`
}

function exportJson(){
  if(!comparedRows.value.length)return
  const stamp=new Date().toISOString().slice(0,10)
  downloadTextFile(`training-experiments-${stamp}.json`,buildExperimentJson(comparedRows.value),'application/json;charset=utf-8')
  exportNotice.value=`已导出 ${comparedRows.value.length} 项实验的 JSON 摘要。`
}

async function loadOptions(){
  const current=generation
  try {
    const data=await trainingOptions()
    if(current===generation){
      options.value=data
      selectedOptions.value=data.slice(0,1)
    }
  } catch { /* Options are unavailable when submission is not enabled. */ }
}

function resetAll(){
  selectedOptions.value=[];options.value=[];records.value=[];cursor.value=null
  selected.value='';tasks.value=[];report.value=null;reportTask.value=''
  loadedRows.value={};comparedKeys.value=[];exportNotice.value=''
  pending.value=null;loading.value=false;submitting.value=false
  statusBusy.value=false;metricsBusy.value=false;error.value='';statusError.value='';metricsError.value=''
}

watch(()=>auth.profile?.userId,user=>{
  generation++;selection++
  resetAll()
  if(user){
    pending.value=loadPending()
    void loadHistory()
    if(canSubmit.value)void loadOptions()
  }
},{immediate:true})
onMounted(()=>{timer=window.setInterval(()=>{
  if(document.visibilityState==='visible'&&(!tasks.value.length||tasks.value.some(task=>
    ['AWAITING_DISPATCH','QUEUED','RUNNING','STATUS_UNAVAILABLE'].includes(task.state)
    ||task.state==='SUCCEEDED'&&!task.modelId)))void refreshStatus()
},5000)})
onUnmounted(()=>{generation++;if(timer!==undefined)window.clearInterval(timer)})
const configurationLabel=(id:string)=>configurationMeta(id).title
const stateHints:Partial<Record<TrainingStatus['state'],string>>={
  AWAITING_DISPATCH:'任务已保存，调度器接收后开始排队。',
  QUEUED:'等待可用训练资源。',
  RUNNING:'页面会自动更新状态。',
  STATUS_UNAVAILABLE:'可刷新状态，继续查询原任务。',
}
const holdoutRows=computed(()=>{
  const value=report.value
  if(!value)return []
  if(value.holdout)return [{period:`${value.holdout.from} 至 ${value.holdout.through}`,...value.holdout}]
  return [
    ...(value.heldout2025?[{period:'2025 年',...value.heldout2025}]:[]),
    ...(value.heldout2026?[{period:'2026 年',...value.heldout2026}]:[]),
  ]
})
function baselineDifference(mae:number, baseline:number){
  const points=(mae-baseline)*100
  const amount=Math.abs(points).toFixed(2)
  if(amount==='0.00')return points===0?'与基线相同':'与基线相差不足 0.01 个百分点'
  return `比基线${points>0?'高':'低'} ${amount} 个百分点`
}
const date=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
const loss=(value:number)=>value.toPrecision(5)
const percent=(value:number)=>(value*100).toFixed(2)+'%'
const precisePercent=(value:number|null)=>value===null?'—':(value*100).toFixed(4)+'%'
</script>

<template>
  <main class="training-page">
    <header class="page-head">
      <div>
        <p class="eyebrow">受控实验 · 仅管理员与实验权限可见</p>
        <h1>训练工作台</h1>
        <p class="training-hint">基于已归档历史快照执行可复现训练，对照价格不变基线评估留出集误差；结果仅供研究复现，不构成投资建议。</p>
      </div>
      <div class="head-actions">
        <router-link v-if="auth.isAdmin" to="/admin/models" class="btn-secondary">前往模型管理</router-link>
      </div>
    </header>

    <section class="training-card" aria-labelledby="training-submit">
      <div class="card-head">
        <h2 id="training-submit">提交训练</h2>
        <span class="badge-muted">单次最多选 3 项</span>
      </div>
      <form v-if="canSubmit&&(options.length||pending)" class="training-form" @submit.prevent="submit">
        <p class="training-hint">预设使用已归档的历史快照。随机种子用于复现实验，同一快照与配置适合验证训练能否复现。</p>
        <fieldset :disabled="submitting||Boolean(pending)" class="preset-grid">
          <legend class="sr-only">训练配置，最多选 3 项</legend>
          <label v-for="item in options" :key="item" class="preset-card" :class="{checked:selectedOptions.includes(item)}">
            <input v-model="selectedOptions" type="checkbox" :value="item"
              :disabled="selectedOptions.length>=3&&!selectedOptions.includes(item)">
            <div class="preset-body">
              <div class="preset-top">
                <strong>{{configurationLabel(item)}}</strong>
                <span class="preset-tag">{{configurationMeta(item).tag}}</span>
              </div>
              <small>{{configurationMeta(item).summary}}</small>
            </div>
          </label>
        </fieldset>
        <div class="submit-bar">
          <span class="training-hint">已选 {{selectedOptions.length}} / 3 项预设</span>
          <button type="submit" class="btn-primary" :disabled="submitting||loading||(!pending&&!selectedOptions.length)">
            {{submitting?'正在提交…':pending?'用原编号重试':'提交训练'}}
          </button>
        </div>
      </form>
      <p v-else-if="loading&&canSubmit" class="empty-note" role="status">正在加载训练配置…</p>
      <p v-else class="empty-note">{{canSubmit?'当前没有可提交的训练配置。':'当前账号可查看本人历史，提交训练需要实验权限。'}}</p>
      <p v-if="pending" class="pending-note" :title="pending.requestId">
        待确认请求 <code>{{shortVersionId(pending.requestId)}}</code>，共 {{pending.configurationIds.length}} 项配置；重试会沿用原请求编号。
      </p>
      <p v-if="error" class="alert-text" role="alert">{{error}}</p>
    </section>

    <div class="training-layout">
      <section class="training-card" aria-labelledby="training-history" :aria-busy="loading">
        <div class="card-head">
          <h2 id="training-history">我的训练记录</h2>
          <button type="button" class="btn-ghost" :disabled="loading||submitting" @click="loadHistory()">刷新记录</button>
        </div>
        <p v-if="loading" class="status-note" role="status">正在加载记录…</p>
        <p v-else-if="!records.length&&!error" class="empty-note">暂无训练记录。</p>
        <ul class="request-list">
          <li v-for="item in records" :key="item.requestId">
            <button type="button" :aria-pressed="selected===item.requestId" :title="item.requestId" @click="select(item.requestId)">
              <span class="req-time">{{date(item.createdAt)}}</span>
              <span class="req-id">编号 {{item.requestId.slice(0,8)}}</span>
            </button>
          </li>
        </ul>
        <button v-if="cursor" type="button" class="btn-secondary full-btn" :disabled="loading||submitting" @click="loadHistory(true)">加载更早记录</button>
      </section>

      <section class="training-card" aria-labelledby="training-status" :aria-busy="statusBusy||metricsBusy">
        <div class="card-head">
          <h2 id="training-status">任务状态</h2>
          <button v-if="selected" type="button" class="btn-ghost" :disabled="statusBusy" @click="refreshStatus">刷新状态</button>
        </div>
        <p v-if="!selected" class="empty-note">在「我的训练记录」中选择一条任务，查看进度和训练指标。</p>
        <template v-else>
          <p v-if="statusBusy&&!tasks.length" class="status-note" role="status">正在查询任务…</p>
          <p v-if="statusError" class="alert-text" role="alert">{{statusError}}</p>
          <p v-if="metricsError" class="alert-text" role="alert">{{metricsError}}</p>
          <article v-for="task in tasks" :key="task.taskId" class="training-task">
            <div class="task-head">
              <div>
                <h3>{{configurationLabel(task.configurationId)}}</h3>
                <p class="task-state" role="status">
                  <span class="state-pill" :data-state="task.state">{{labels[task.state]}}</span>
                  <span v-if="task.modelId" class="registered-text">· 已登记模型版本</span>
                </p>
              </div>
              <div class="task-meta">
                <span v-if="task.startedAt">开始 {{date(task.startedAt)}}</span>
                <span v-if="task.finishedAt">结束 {{date(task.finishedAt)}}</span>
              </div>
            </div>
            <p v-if="stateHints[task.state]" class="training-hint">{{stateHints[task.state]}}</p>
            <p v-if="task.state==='SUCCEEDED'&&!task.modelId" class="training-hint">训练指标可查看，模型正在等待登记。</p>
            <p v-if="task.modelId" class="model-ref" :title="task.modelId">
              模型编号 <code>{{shortVersionId(task.modelId)}}</code>
              <router-link v-if="auth.isAdmin" to="/admin/models" class="inline-link">去模型管理审阅 →</router-link>
            </p>
            <div class="task-actions">
              <button v-if="task.state==='SUCCEEDED'" type="button" class="btn-primary" :disabled="metricsBusy"
                @click="viewMetrics(task.taskId)">查看训练指标</button>
              <button v-if="report&&reportTask===task.taskId" type="button" class="btn-secondary"
                :aria-pressed="isCompared(task.taskId)" @click="toggleCompare(task)">
                {{isCompared(task.taskId)?'已加入对比':'加入对比'}}
              </button>
            </div>
            <div v-if="report&&reportTask===task.taskId" class="metrics-block">
              <dl class="kpi-grid">
                <div><dt>训练窗口</dt><dd>{{report.trainingSamples}} 个</dd></div>
                <div><dt>随机种子</dt><dd>{{report.seed}}</dd></div>
                <div><dt>选中轮次</dt><dd>第 {{report.selectedEpoch}} 轮</dd></div>
                <div><dt>训练耗时</dt><dd>{{report.elapsedSeconds.toFixed(1)}} 秒</dd></div>
              </dl>
              <div v-if="holdoutRows.length" class="training-table" role="region" aria-label="留出样本对照" tabindex="0">
                <table class="holdout-table">
                  <caption>留出样本 MAE 对照</caption>
                  <thead><tr><th scope="col">测试区间</th><th scope="col">窗口数</th><th scope="col">模型</th><th scope="col">价格不变基线</th><th scope="col">误差差距</th></tr></thead>
                  <tbody>
                    <tr v-for="row in holdoutRows" :key="row.period">
                      <th scope="row">{{row.period}}</th><td>{{row.samples}}</td>
                      <td>{{percent(row.mae)}}</td><td>{{percent(row.baselineMae)}}</td>
                      <td>{{baselineDifference(row.mae,row.baselineMae)}}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <p v-if="holdoutRows.length" class="training-hint">MAE 越低，表示这批测试样本的平均误差越小。价格不变基线使用预测原点的收盘价。</p>
              <details class="epoch-details">
                <summary>逐轮训练指标</summary>
                <LossChart v-if="report.epochHistory.length>1" :history="report.epochHistory"/>
                <div class="training-table" role="region" aria-label="逐轮训练指标表" tabindex="0">
                  <table>
                    <thead><tr><th scope="col">轮次</th><th scope="col">训练 MSE</th><th scope="col">验证 MAE</th></tr></thead>
                    <tbody><tr v-for="row in report.epochHistory" :key="row.epoch"><td>{{row.epoch}}</td><td>{{loss(row.trainingMse)}}</td><td>{{percent(row.validation.mae)}}</td></tr></tbody>
                  </table>
                </div>
              </details>
            </div>
          </article>
        </template>
      </section>
    </div>

    <section class="training-card" aria-labelledby="experiment-compare-heading">
      <div class="card-head">
        <div>
          <h2 id="experiment-compare-heading">实验对比与导出</h2>
          <p class="training-hint">每次点击「查看训练指标」会自动加入下方对比栏（最多 6 项），支持跨任务对照随机种子稳定性并导出报告。</p>
        </div>
        <div v-if="comparedRows.length" class="compare-actions">
          <button type="button" class="btn-secondary" @click="exportCsv">导出 CSV</button>
          <button type="button" class="btn-secondary" @click="exportJson">导出 JSON</button>
          <button type="button" class="btn-ghost" @click="clearCompare">清空</button>
        </div>
      </div>
      <p v-if="exportNotice" class="status-note" role="status">{{exportNotice}}</p>
      <p v-if="!comparedRows.length" class="empty-note">暂未加入已加载的实验指标。选中一条已完成的训练记录后，点击「查看训练指标」即可自动加入对比。</p>
      <div v-else class="training-table" role="region" aria-label="多任务实验对比表" tabindex="0">
        <table>
          <caption>已选实验指标对比（仅作历史样本统计，最低 MAE 不代表未来更优）</caption>
          <thead>
            <tr>
              <th scope="col">实验配置</th><th scope="col">种子</th><th scope="col">窗口数</th><th scope="col">轮次</th>
              <th scope="col">耗时(秒)</th><th scope="col">末轮 MSE</th><th scope="col">留出区间</th>
              <th scope="col">留出 MAE</th><th scope="col">基线 MAE</th><th scope="col">与基线差距</th>
              <th scope="col">模型编号</th><th scope="col">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in comparedRows" :key="row.key">
              <th scope="row">
                {{row.label}}
                <span v-if="bestMae!==null&&row.mae===bestMae" class="best-pill">本组最低 MAE</span>
              </th>
              <td>{{row.seed}}</td>
              <td>{{row.samples??row.trainingSamples}}</td>
              <td>第 {{row.selectedEpoch}} 轮</td>
              <td>{{row.elapsedSeconds.toFixed(1)}}</td>
              <td>{{row.finalTrainingMse===null?'—':loss(row.finalTrainingMse)}}</td>
              <td>{{row.period}}</td>
              <td>{{precisePercent(row.mae)}}</td>
              <td>{{precisePercent(row.baselineMae)}}</td>
              <td>{{row.mae!==null&&row.baselineMae!==null?baselineDifference(row.mae,row.baselineMae):'—'}}</td>
              <td :title="row.modelId??''">{{row.modelId?shortVersionId(row.modelId):'未登记'}}</td>
              <td><button type="button" class="btn-link" @click="removeCompare(row.key)">移除</button></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <ModelResearchPanel />
  </main>
</template>

<style scoped>
.training-page{max-width:1160px;margin:auto;padding:clamp(16px,4vw,32px);font-variant-numeric:tabular-nums}
.page-head{display:flex;justify-content:space-between;align-items:flex-end;gap:16px;flex-wrap:wrap;margin-bottom:14px}
.eyebrow{margin:0 0 4px;font-size:12px;font-weight:600;color:var(--accent)}
.page-head h1{margin:0 0 6px;font-size:28px}
.head-actions{display:flex;gap:8px;align-items:center}
.training-layout{display:grid;grid-template-columns:minmax(250px,1fr) minmax(0,2.1fr);gap:16px;align-items:start}
.training-card{min-width:0;margin-block:14px;padding:20px;border:1px solid var(--border);border-radius:14px;background:var(--surface);box-shadow:0 4px 16px rgb(24 45 80 / 4%);overflow-wrap:anywhere}
.card-head{display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:12px}
.card-head h2{margin:0;font-size:18px;line-height:1.4}
.card-head h2::before{content:"";display:inline-block;width:4px;height:15px;margin-right:8px;border-radius:4px;background:var(--accent);vertical-align:-2px}
.badge-muted{font-size:12px;color:var(--muted);padding:3px 9px;border-radius:999px;background:var(--canvas)}
.training-form{display:grid;gap:12px}
.preset-grid{min-width:0;margin:0;padding:0;border:0;display:grid;grid-template-columns:repeat(auto-fit,minmax(230px,1fr));gap:10px}
.preset-card{display:flex;align-items:flex-start;gap:10px;padding:12px 14px;border:1px solid var(--border);border-radius:10px;background:var(--surface);cursor:pointer;transition:border-color .15s,background .15s}
.preset-card:hover{background:var(--canvas)}
.preset-card.checked{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 6%,var(--surface))}
.preset-card input{margin-top:3px;flex:none;accent-color:var(--accent)}
.preset-body{min-width:0;display:grid;gap:4px}
.preset-top{display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.preset-body strong{font-size:14px}
.preset-body small{color:var(--muted);font-size:12.5px;line-height:1.5}
.preset-tag{font-size:11px;padding:1px 6px;border-radius:5px;color:var(--accent);background:color-mix(in srgb,var(--accent) 11%,transparent);font-weight:600}
.submit-bar{display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap}
.btn-primary,.btn-secondary,.btn-ghost,.btn-link{display:inline-flex;align-items:center;justify-content:center;min-height:40px;padding:6px 14px;border-radius:8px;font:inherit;font-size:14px;font-weight:600;cursor:pointer;text-decoration:none}
.btn-primary{background:var(--action-bg,var(--accent));color:#fff;border:1px solid transparent}
.btn-primary:hover:not(:disabled){filter:brightness(.93)}
.btn-secondary{background:var(--surface);color:var(--ink);border:1px solid var(--border)}
.btn-secondary:hover:not(:disabled){background:var(--canvas)}
.btn-ghost{background:transparent;color:var(--accent);border:1px solid transparent;padding-inline:10px}
.btn-ghost:hover:not(:disabled){background:color-mix(in srgb,var(--accent) 9%,transparent)}
.btn-link{min-height:32px;padding:2px 8px;border:0;background:transparent;color:var(--accent);font-size:13px}
.btn-link:hover{text-decoration:underline}
button:disabled{opacity:.55;cursor:not-allowed}
.full-btn{width:100%;margin-top:8px}
.pending-note{margin:10px 0 0;padding:10px 12px;border-radius:8px;background:light-dark(#fff8e6,#3b301b);color:light-dark(#7c4d00,#ffd48a);font-size:13.5px}
.alert-text{margin:10px 0 0;color:light-dark(#b42318,#ffb4ab);font-size:14px}
.status-note{margin:6px 0;color:var(--muted);font-size:13.5px}
.empty-note{margin:6px 0 0;color:var(--muted);font-size:14px;line-height:1.6}
.request-list{list-style:none;margin:0;padding:0;display:grid;gap:8px}
.request-list button{width:100%;display:flex;justify-content:space-between;align-items:center;gap:8px;min-height:44px;padding:8px 12px;border:1px solid var(--border);border-radius:9px;background:var(--surface);color:var(--ink);font:inherit;font-size:13.5px;text-align:left;cursor:pointer}
.request-list button:hover{background:var(--canvas)}
.request-list button[aria-pressed="true"]{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 8%,var(--surface));font-weight:700}
.req-id{color:var(--muted);font-size:12px;white-space:nowrap}
.training-task{padding-top:14px;border-top:1px solid var(--border)}
.training-task:first-of-type{padding-top:0;border-top:0}
.training-task+.training-task{margin-top:16px}
.task-head{display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap}
.task-head h3{margin:0 0 6px;font-size:16px}
.task-meta{display:flex;flex-direction:column;align-items:flex-end;gap:2px;font-size:12.5px;color:var(--muted)}
.task-state{margin:0 0 6px;display:flex;align-items:center;gap:6px;flex-wrap:wrap}
.state-pill{display:inline-flex;align-items:center;padding:2px 8px;border-radius:6px;font-size:12px;font-weight:700;background:var(--canvas);color:var(--ink)}
.state-pill[data-state="SUCCEEDED"]{color:light-dark(#067647,#75e0a7);background:light-dark(#ecfdf3,#143526)}
.state-pill[data-state="RUNNING"],.state-pill[data-state="QUEUED"]{color:var(--accent);background:color-mix(in srgb,var(--accent) 12%,transparent)}
.state-pill[data-state="AWAITING_DISPATCH"]{color:light-dark(#8a5300,#ffcf89);background:light-dark(#fff2dd,#42331d)}
.state-pill[data-state="FAILED"],.state-pill[data-state="DISPATCH_CONFLICT"]{color:light-dark(#b42318,#ffb4ab);background:light-dark(#fef3f2,#3f1d1d)}
.registered-text{font-size:13px;color:var(--muted)}
.model-ref{margin:4px 0 8px;font-size:13.5px;color:var(--muted);display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.model-ref code,.pending-note code{font-family:ui-monospace,Consolas,monospace;padding:1px 6px;border-radius:5px;background:var(--canvas);color:var(--ink);font-size:12.5px}
.inline-link{color:var(--accent);font-weight:600;text-decoration:none}
.inline-link:hover{text-decoration:underline}
.task-actions{display:flex;gap:8px;flex-wrap:wrap;margin:8px 0 4px}
.metrics-block{margin-top:12px;display:grid;gap:12px}
.kpi-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:10px;margin:0}
.kpi-grid div{padding:10px 12px;border-radius:10px;background:var(--canvas)}
.kpi-grid dt{font-size:12px;color:var(--muted);margin-bottom:2px}
.kpi-grid dd{margin:0;font-size:15px;font-weight:700}
.compare-actions{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
.best-pill{margin-left:6px;padding:1px 6px;border-radius:5px;font-size:11px;font-weight:700;color:light-dark(#067647,#75e0a7);background:light-dark(#ecfdf3,#143526);white-space:nowrap}
table{width:100%;margin-top:6px;border-collapse:collapse;text-align:left;font-size:13.5px}
caption{text-align:left;font-weight:700;padding-bottom:6px;font-size:14px}
td,th{padding:8px 8px;border-bottom:1px solid var(--border);white-space:nowrap}
thead th{color:var(--muted);font-size:12.5px;font-weight:600;background:color-mix(in srgb,var(--canvas) 75%,transparent)}
.training-hint{color:var(--muted);line-height:1.6;margin:0;font-size:13.5px}
.training-form>.training-hint{margin:0}
.preset-card:has(:focus-visible),.training-table:focus-visible,.epoch-details summary:focus-visible,button:focus-visible,.inline-link:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
.training-table{max-width:100%;overflow-x:auto}
.holdout-table th:first-child{min-width:8em}
.epoch-details{margin-top:4px;border-top:1px dashed var(--border);padding-top:6px}
.epoch-details summary{cursor:pointer;min-height:36px;display:list-item;align-content:center;font-weight:600;font-size:14px;color:var(--accent)}
.sr-only{position:absolute!important;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
@media(max-width:760px){.training-layout{grid-template-columns:minmax(0,1fr)}.task-meta{align-items:flex-start}}
</style>
