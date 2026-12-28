<script setup lang="ts">
import {computed,onUnmounted,reactive,ref,watch} from 'vue'
import {useAuthStore} from '../../../stores/auth'
import {listUserAudits,listModelAudits} from '../../../api/audits'
import type {UserAuditItem,ModelAuditItem} from '../../../api/audits'
import {listModels} from '../../../api/models'
import {listUsers} from '../../../api/userAdmin'
import {mergeAudits,formatAuditTime} from './auditPresentation'
import AuditTable from './AuditTable.vue'
const auth=useAuthStore()
const initialTarget=typeof window!=='undefined'?(new URLSearchParams(window.location.search).get('targetId')||'').trim():''
const trace=ref('')
const target=ref(initialTarget)
const state=reactive({busy:false,denied:false,permission:'',error:'',queriedAt:''})
const user=reactive({items:[] as UserAuditItem[],failed:false,message:''})
const model=reactive({items:[] as ModelAuditItem[],failed:false,message:''})
const userLabels=ref(new Map<string,string>())
const modelLabels=ref(new Map<string,string>())
let epoch=0,lookupSeq=0
async function hydrateLabels(n:number,owner:string){
  const seq=++lookupSeq
  const [modelsRes,usersRes]=await Promise.allSettled([listModels(),listUsers('','',1,100)])
  if(n!==epoch||seq!==lookupSeq||!canRead.value||identity()!==owner)return
  if(modelsRes.status==='fulfilled'&&Array.isArray(modelsRes.value?.items)){
    const next=new Map<string,string>()
    for(const v of modelsRes.value.items){
      const cutoff=v.manifest?.trainingCutoff?`（截止 ${v.manifest.trainingCutoff}）`:''
      next.set(v.modelId,`${v.artifactId}${cutoff}`)
    }
    modelLabels.value=next
  }
  if(usersRes.status==='fulfilled'&&Array.isArray(usersRes.value?.items)){
    const next=new Map<string,string>()
    for(const u of usersRes.value.items){
      const name=u.nickname?.trim()
      if(!name)continue
      next.set(u.userId,`${name}（${u.role==='ADMIN'?'管理员':'普通用户'}）`)
    }
    if(auth.profile?.userId&&auth.profile.nickname?.trim()&&!next.has(auth.profile.userId)){
      next.set(auth.profile.userId,`${auth.profile.nickname.trim()}（${auth.profile.role==='ADMIN'?'管理员':'普通用户'}）`)
    }
    userLabels.value=next
  }else if(auth.profile?.userId&&auth.profile.nickname?.trim()){
    userLabels.value=new Map([[auth.profile.userId,`${auth.profile.nickname.trim()}（${auth.profile.role==='ADMIN'?'管理员':'普通用户'}）`]])
  }
}
const canRead=computed(()=>!!auth.profile?.userId&&auth.profile?.role==='ADMIN'&&!state.denied)
const rows=computed(()=>mergeAudits(user.items,model.items))
const targetOnly=computed(()=>target.value.trim().length>0)
const unavailableMessage=computed(()=>{
  if(user.failed&&model.failed)return '操作审计暂不可用：用户审计与模型审计均未能读取，请稍后重试。'
  if(user.failed)return '用户审计暂不可用，以下仅显示模型审计结果。'
  if(model.failed)return '模型审计暂不可用，以下仅显示用户审计结果。'
  return ''
})
const noResult=computed(()=>!state.busy&&canRead.value&&!user.failed&&!model.failed&&user.items.length===0&&model.items.length===0)
function identity(){return auth.profile?auth.profile.userId+':'+auth.profile.role:''}
function hasControl(value:string){for(let i=0;i<value.length;i++){const code=value.charCodeAt(i);if(code<32||code===127)return true}return false}
function clearData(){user.items=[];model.items=[];user.failed=false;model.failed=false;user.message='';model.message='';state.queriedAt=''}
function errorOf(error:unknown){const value=error as {message?:string}|null;return value?.message||'服务暂不可用，请稍后重试'}
function accessStatus(error:unknown){const status=(error as {status?:number}|null)?.status;return status===401||status===403?status:0}
function deny(status:number){
  epoch++;state.busy=false;state.denied=true;state.error='';clearData()
  state.permission=status===401?'登录状态已失效，请重新登录后查看操作审计。':'管理员访问已失效，已清空操作审计数据。请刷新页面重新确认权限。'
  if(status===403)void Promise.resolve().then(()=>auth.refresh()).catch(()=>{})
}
function reset(){epoch++;state.busy=false;state.denied=false;state.permission='';state.error='';trace.value='';target.value=initialTarget;clearData()}
async function load(traceId:string,targetId=''){
  if(state.busy||!canRead.value)return
  const targetFilter=(targetId??'').trim()
  const n=++epoch,owner=identity()
  state.busy=true;state.error='';clearData()
  try{
    let userResult:PromiseSettledResult<UserAuditItem[]>
    let modelResult:PromiseSettledResult<ModelAuditItem[]>|null=null
    if(targetFilter){
      userResult=(await Promise.allSettled([listUserAudits(traceId,20,targetFilter)]))[0]
    }else{
      const results=await Promise.allSettled([listUserAudits(traceId,20),listModelAudits(traceId,20)])
      userResult=results[0];modelResult=results[1]
    }
    if(n!==epoch||!canRead.value||identity()!==owner)return
    const settled:PromiseSettledResult<unknown>[]=modelResult?[userResult,modelResult]:[userResult]
    const denied=settled.find(result=>result.status==='rejected'&&accessStatus(result.reason)) as PromiseRejectedResult|undefined
    if(denied){deny(accessStatus(denied.reason));return}
    if(userResult.status==='fulfilled')user.items=userResult.value
    else{user.failed=true;user.message=errorOf(userResult.reason)}
    if(modelResult){
      if(modelResult.status==='fulfilled')model.items=modelResult.value
      else{model.failed=true;model.message=errorOf(modelResult.reason)}
    }
    state.queriedAt=new Date().toISOString()
    if(user.items.length||model.items.length)void hydrateLabels(n,owner)
  }finally{
    if(n===epoch)state.busy=false
  }
}
function query(){
  if(state.busy||!canRead.value)return
  const raw=trace.value
  const rawTarget=target.value
  if(raw.length>64||hasControl(raw)){state.error='追踪/操作编号最多64个字符，且不能包含控制字符。';return}
  if(rawTarget.length>64||hasControl(rawTarget)){state.error='公告/目标编号最多64个字符，且不能包含控制字符。';return}
  state.error=''
  const value=raw.trim()
  const targetValue=rawTarget.trim()
  trace.value=value
  target.value=targetValue
  void load(value,targetValue)
}
function clearFilter(){
  if(state.busy||!canRead.value)return
  state.error='';trace.value='';target.value=''
  void load('','')
}
watch([()=>auth.profile?.userId,()=>auth.profile?.role],()=>{reset();if(canRead.value)void load('',target.value)},{immediate:true,flush:'sync'})
watch(()=>state.denied,value=>{if(value)clearData()},{flush:'sync'})
onUnmounted(()=>{epoch++})
</script>
<template>
<main class="account-wrap audit-workspace">
<section class="account-card wide">
<p class="eyebrow">管理员工作区</p>
<h1>操作审计</h1>
<p class="hint">按追踪/操作编号同时查询用户审计与模型审计，按时间合并展示。模型审计的追踪编号即操作编号（operationId）；登记事件没有操作编号。仅展示服务端白名单字段。</p>
<p v-if="state.denied" role="alert" class="audit-error" data-test="audit-denied">{{state.permission}}</p>
<p v-else-if="!canRead" role="status" data-test="audit-not-admin">仅管理员可以查看操作审计。</p>
<template v-else>
<form class="audit-form" @submit.prevent="query">
<label for="audit-trace">追踪/操作编号</label>
<input id="audit-trace" v-model="trace" data-test="audit-trace" type="text" maxlength="64" autocomplete="off" placeholder="输入追踪编号或模型操作编号；留空查看最近记录" :disabled="state.busy"/>
<label for="audit-target">公告/目标编号（可选）</label>
<input id="audit-target" v-model="target" data-test="audit-target" type="text" maxlength="64" autocomplete="off" placeholder="输入公告编号等目标编号；仅过滤用户审计" :disabled="state.busy"/>
<div class="audit-actions">
<button type="submit" data-test="audit-query" :disabled="state.busy">{{state.busy?'查询中…':'查询'}}</button>
<button type="button" data-test="audit-clear" :disabled="state.busy" @click="clearFilter">清除筛选</button>
<RouterLink to="/admin/tasks" data-test="audit-task-history">任务操作历史</RouterLink>
</div>
</form>
<p class="small hint">留空时分别读取最近 20 条用户审计与模型审计；填写“公告/目标编号”时仅查询用户审计中该目标的记录（模型审计请用追踪/操作编号查询）。模型审计不返回审核理由原文与结果明细，操作者为“—”表示服务登记或初始化记录未记录操作者。</p>
<p v-if="targetOnly" class="small hint" data-test="audit-target-note">当前按公告/目标编号过滤：仅查询用户审计；模型审计需清空该编号后按追踪/操作编号查询。</p>
<p v-if="state.error" role="alert" class="audit-error" data-test="audit-input-error">{{state.error}}</p>
<p v-if="unavailableMessage" role="status" class="audit-warning" data-test="audit-unavailable">{{unavailableMessage}}</p>
<ul v-if="user.failed||model.failed" class="audit-source-errors" data-test="audit-source-errors">
<li v-if="user.failed">用户审计：{{user.message}}</li>
<li v-if="model.failed">模型审计：{{model.message}}</li>
</ul>
<AuditTable v-if="rows.length" :rows="rows" :user-labels="userLabels" :model-labels="modelLabels"/>
<p v-else-if="noResult" role="status" data-test="audit-empty">当前条件下没有匹配的操作记录。</p>
<p v-if="state.queriedAt&&!state.busy" class="small" data-test="audit-queried-at">查询时间：{{formatAuditTime(state.queriedAt)}}（上海时间）</p>
</template>
</section>
</main>
</template>
<style>
.audit-workspace .audit-form{display:flex;flex-wrap:wrap;align-items:flex-end;gap:12px;margin:16px 0}.audit-workspace .audit-form label{display:flex;flex-direction:column;gap:6px;flex:1 1 280px;font-size:14px}.audit-workspace input{font:inherit;min-height:44px;border:1px solid var(--border);border-radius:6px;padding:8px;width:100%;background:var(--surface);color:var(--ink)}.audit-workspace .audit-actions{display:flex;align-items:center;flex-wrap:wrap;gap:10px}.audit-workspace button{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--accent);cursor:pointer}.audit-workspace button:disabled{cursor:default;color:var(--muted);opacity:.65}.audit-workspace :focus-visible{outline:3px solid var(--accent);outline-offset:2px}.audit-workspace a{min-height:44px;display:inline-flex;align-items:center;color:var(--accent)}.audit-workspace .audit-table-wrap{max-width:100%;overflow-x:auto;margin:16px 0}.audit-workspace .audit-table{border-collapse:collapse;min-width:960px;width:100%;font-size:14px;text-align:left}.audit-workspace .audit-table th{background:var(--canvas);font-weight:600}.audit-workspace .audit-table th,.audit-workspace .audit-table td{padding:12px;border-bottom:1px solid var(--border);vertical-align:top;overflow-wrap:anywhere}.audit-workspace .nowrap{white-space:nowrap}.audit-workspace .cell-main{display:block;font-weight:500;color:var(--ink)}.audit-workspace .cell-sub{display:block;font-size:12px;color:var(--muted);margin-top:2px}.audit-workspace .source-pill,.audit-workspace .result-pill{display:inline-flex;align-items:center;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:600;white-space:nowrap;background:var(--canvas);color:var(--ink)}.audit-workspace .result-pill{background:light-dark(#e8f4ee,#1b3529);color:light-dark(#176546,#7cd9aa)}.audit-workspace .mono{font-family:ui-monospace,monospace;font-size:12px}.audit-workspace .audit-error{color:light-dark(#a21c23,#ffabab);background:light-dark(#fff0f0,#372f20);padding:12px;border-radius:6px}.audit-workspace .audit-warning{background:light-dark(#fff6e7,#372f20);color:light-dark(#754500,#ffda95);padding:12px;border-radius:6px}.audit-workspace .audit-source-errors{margin:8px 0 0;padding-left:20px;color:light-dark(#754500,#ffda95)}.audit-workspace .sr-only{position:absolute;width:1px;height:1px;margin:-1px;padding:0;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}@media(max-width:700px){.audit-workspace .audit-form{flex-direction:column;align-items:stretch}.audit-workspace .audit-actions{justify-content:flex-start}}
</style>
