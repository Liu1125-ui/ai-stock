<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import {ApiError} from '../../api/auth'
import * as api from '../../api/positions'
import {POSITION_CSV_EXAMPLE,POSITION_CSV_MAX_BYTES,POSITION_CSV_TEMPLATE} from './positionCsv'

const props=defineProps<{owner:string;disabled:boolean;disabledHint?:string}>()
const emit=defineEmits<{lock:[value:boolean];imported:[receipt:api.PositionImportReceipt];stale:[]}>()
type PendingImport={requestId:string;expectedBookRevision:string;csv:string}
const fileInput=ref<HTMLInputElement|null>(null)
const fileText=ref(''),fileName=ref(''),fileBytes=ref(0)
const preview=ref<api.PositionImportPreview|null>(null)
const pending=ref<PendingImport|null>(null)
const previewing=ref(false),applying=ref(false),recovering=ref(false)
const acknowledged=ref(false),canRetry=ref(false)
const errorText=ref(''),notice=ref('')
let epoch=0,readSequence=0
const busy=computed(()=>previewing.value||applying.value||recovering.value)
const locked=computed(()=>!!preview.value||!!pending.value||busy.value)
const canPreflight=computed(()=>!!fileText.value&&!props.disabled&&!locked.value)
const canApply=computed(()=>!!preview.value?.valid&&acknowledged.value&&!busy.value&&!props.disabled&&!pending.value)
const fileInfo=computed(()=>fileName.value?`${fileName.value} · ${fileBytes.value} 字节`:'')
const actionLabels:Record<api.PositionImportAction,string>={CREATE:'新增',UPDATE:'更新',UNCHANGED:'不变',INVALID:'需修正'}

function actionLabel(action:api.PositionImportAction){return actionLabels[action]||action}
function stockLabel(row:api.PositionImportRow){return row.displayName||row.instrumentId||'—'}
function currentText(row:api.PositionImportRow){return row.currentQuantity===null?'—':`${row.currentQuantity} 股 / ${row.currentAverageCost} 元`}
function targetText(row:api.PositionImportRow){return row.quantity&&row.averageCost?`${row.quantity} 股 / ${row.averageCost} 元`:'—'}
function clearInput(){if(fileInput.value)fileInput.value.value=''}
function resetState(){
    ++epoch;++readSequence
    fileText.value='';fileName.value='';fileBytes.value=0;preview.value=null;pending.value=null
    previewing.value=false;applying.value=false;recovering.value=false;acknowledged.value=false;canRetry.value=false
    errorText.value='';notice.value='';clearInput()
}
function downloadTemplate(){
    const blob=new Blob([POSITION_CSV_TEMPLATE],{type:'text/csv;charset=utf-8'})
    const url=URL.createObjectURL(blob)
    const link=document.createElement('a')
    link.href=url;link.download='持仓导入模板.csv';document.body.appendChild(link);link.click();link.remove();URL.revokeObjectURL(url)
}
function selectFile(event:Event){
    if(busy.value||pending.value||preview.value||props.disabled)return
    const input=event.target as HTMLInputElement,file=input.files?.[0]
    if(!file)return
    fileText.value='';fileName.value='';fileBytes.value=0
    preview.value=null;acknowledged.value=false;canRetry.value=false;pending.value=null;errorText.value='';notice.value=''
    if(file.size>POSITION_CSV_MAX_BYTES){fileText.value='';fileName.value='';fileBytes.value=0;errorText.value='CSV 文件不能超过 64 KiB。';clearInput();return}
    const account=epoch,sequence=++readSequence,reader=new FileReader()
    reader.onload=()=>{
        if(account!==epoch||sequence!==readSequence)return
        const text=typeof reader.result==='string'?reader.result:''
        if(new TextEncoder().encode(text).length>POSITION_CSV_MAX_BYTES){fileText.value='';fileName.value='';fileBytes.value=0;errorText.value='CSV 文件不能超过 64 KiB。';clearInput();return}
        fileText.value=text;fileName.value=file.name;fileBytes.value=file.size;errorText.value=''
    }
    reader.onerror=()=>{if(account===epoch&&sequence===readSequence){fileText.value='';fileName.value='';fileBytes.value=0;errorText.value='读取 CSV 文件失败，请重新选择。'}}
    reader.readAsText(file,'utf-8')
    input.value=''
}
async function preflight(){
    if(!canPreflight.value)return
    const account=epoch
    previewing.value=true;errorText.value='';notice.value='';acknowledged.value=false;canRetry.value=false
    try{
        const result=await api.preflightPositionImport(fileText.value)
        if(account!==epoch)return
        preview.value=result
    }catch(error){
        if(account!==epoch)return
        preview.value=null;errorText.value=(error as Error).message||'预检未完成，请稍后重试'
    }finally{if(account===epoch)previewing.value=false}
}
function cancelPreview(){
    if(busy.value||pending.value)return
    preview.value=null;acknowledged.value=false;errorText.value='';notice.value=''
}
function successMessage(receipt:api.PositionImportReceipt){
    if(receipt.state==='UNCHANGED')return '导入内容与当前持仓一致，未修改持仓。'
    return `持仓导入已保存：新增 ${receipt.createdCount} 只、更新 ${receipt.updatedCount} 只、不变 ${receipt.unchangedCount} 只；未列出的 ${receipt.retainedCount} 只保持不动。历史估值可继续查看。`
}
function pendingKey(owner:string){return owner?`position-import-pending:${owner}`:''}
function savePendingMeta(payload:PendingImport){
    const key=pendingKey(props.owner)
    if(!key)return
    try{sessionStorage.setItem(key,JSON.stringify({requestId:payload.requestId,expectedBookRevision:payload.expectedBookRevision}))}catch{/* 浏览器禁止存储时仍保留内存态 */}
}
function clearPendingMeta(){
    const key=pendingKey(props.owner)
    if(!key)return
    try{sessionStorage.removeItem(key)}catch{/* ignore */}
}
function restorePendingMeta(){
    const key=pendingKey(props.owner)
    if(!key)return
    try{
        const raw=sessionStorage.getItem(key)
        if(!raw)return
        const parsed=JSON.parse(raw) as {requestId?:string;expectedBookRevision?:string}
        if(parsed?.requestId&&parsed?.expectedBookRevision){
            pending.value={requestId:parsed.requestId,expectedBookRevision:parsed.expectedBookRevision,csv:''}
            errorText.value='检测到上次未确认的导入操作（已保留操作编号，未保存 CSV 内容）。请先核对原操作是否已导入，再决定是否重新上传。'
        }
    }catch{/* ignore */}
}
function finish(receipt:api.PositionImportReceipt){
    pending.value=null;clearPendingMeta();preview.value=null;acknowledged.value=false;canRetry.value=false;errorText.value=''
    fileText.value='';fileName.value='';fileBytes.value=0;clearInput()
    notice.value=successMessage(receipt)
    emit('imported',receipt)
}
function keepPending(error:unknown,payload:PendingImport,message:string){
    pending.value=payload;savePendingMeta(payload);canRetry.value=false
    errorText.value=`${message}。操作结果尚未确认，已保留操作编号（不保存 CSV 内容），请先核对原操作。`
}
function handleFailure(error:unknown,payload:PendingImport){
    if(error instanceof ApiError&&[400,401,403,404,409,413,422].includes(error.status)){
        pending.value=null;clearPendingMeta();preview.value=null;acknowledged.value=false;canRetry.value=false;errorText.value=error.message
        if(error.status===409)emit('stale')
        return
    }
    keepPending(error,payload,error instanceof ApiError?error.message:((error as Error).message||'导入未完成'))
}
async function apply(){
    if(!canApply.value||!preview.value)return
    const payload:PendingImport={requestId:crypto.randomUUID(),expectedBookRevision:preview.value.bookRevision,csv:fileText.value}
    const account=epoch
    applying.value=true;errorText.value='';notice.value='';canRetry.value=false;acknowledged.value=false
    try{
        const receipt=await api.applyPositionImport(payload)
        if(account!==epoch)return
        finish(receipt)
    }catch(error){
        if(account!==epoch)return
        handleFailure(error,payload)
    }finally{if(account===epoch)applying.value=false}
}
async function recover(){
    const current=pending.value
    if(!current||busy.value)return
    const account=epoch
    recovering.value=true;errorText.value=''
    try{
        const receipt=await api.positionImportOperation(current.requestId)
        if(account!==epoch)return
        finish(receipt)
    }catch(error){
        if(account!==epoch)return
        if(error instanceof ApiError&&error.status===404){
            if(current.csv){canRetry.value=true;errorText.value='尚无已提交的导入回执。如需继续，只能使用原编号重试；原请求可能仍在执行。'}
            else{canRetry.value=false;errorText.value='尚无已提交的导入回执；刷新后未保留 CSV 内容。请确认原请求未生效后重新选择文件上传。'}
        }
        else errorText.value=(error as Error).message||'核对未完成，请稍后重试'
    }finally{if(account===epoch)recovering.value=false}
}
async function retry(){
    const payload=pending.value
    if(!payload||!payload.csv||busy.value)return
    const account=epoch
    applying.value=true;errorText.value='';canRetry.value=false
    try{
        const receipt=await api.applyPositionImport(payload)
        if(account!==epoch)return
        finish(receipt)
    }catch(error){
        if(account!==epoch)return
        handleFailure(error,payload)
    }finally{if(account===epoch)applying.value=false}
}
watch(()=>props.owner,()=>{resetState();restorePendingMeta()},{immediate:true})
watch(locked,value=>emit('lock',value),{immediate:true})
onBeforeUnmount(()=>{++epoch;++readSequence;emit('lock',false)})
</script>

<template>
<section class="panel import-panel" aria-label="持仓 CSV 导入">
  <div class="heading">
    <div>
      <h2>CSV 导入当前持仓</h2>
      <p class="hint small">仅新增或更新 CSV 中列出的持仓；未列出的现有持仓保持不变，历史估值不会被改写。</p>
    </div>
    <button type="button" data-test="import-template" @click="downloadTemplate">下载模板</button>
  </div>
  <p v-if="props.disabled" class="hint small">{{props.disabledHint||'请先完成或取消当前手工操作，再导入 CSV。'}}</p>
  <p class="hint small">表头：<code>instrumentId,quantity,averageCost</code>；示例：<code>{{POSITION_CSV_EXAMPLE}}</code>。一次最多 100 行，至少一行；数量为正整数，成本最多 6 位小数。</p>
  <div class="choose">
    <label for="position-csv-file">选择 CSV 文件（内容仅用于本次预检/导入请求，不保存原文）</label>
    <input id="position-csv-file" ref="fileInput" data-test="import-file" type="file" accept=".csv,text/csv" :disabled="busy||!!pending||props.disabled||!!preview" @change="selectFile" />
    <span v-if="fileInfo" class="hint small" data-test="import-file-info">{{fileInfo}}</span>
  </div>
  <p v-if="errorText" role="alert" class="error" data-test="import-error">{{errorText}}</p>
  <p v-if="notice" role="status" data-test="import-notice">{{notice}}</p>
  <div v-if="pending" class="recovery" aria-label="核对未确认的导入" data-test="import-recovery">
    <h3>核对未确认的导入</h3>
    <p>结果尚未确认，当前不会自动换编号再提交。已保留待确认操作编号 <code>{{pending.requestId}}</code>（不保存 CSV 内容），请先核对是否已导入。</p>
    <div class="actions">
      <button type="button" data-test="import-recover" :disabled="busy" @click="recover">核对原操作</button>
      <button v-if="canRetry&&pending.csv" type="button" data-test="import-retry" :disabled="busy" @click="retry">使用原编号重试</button>
      <button v-if="!pending.csv" type="button" data-test="import-clear-pending" :disabled="busy" @click="pending=null;clearPendingMeta();errorText=''">我已核对，允许重新上传</button>
    </div>
  </div>
  <div v-if="preview" class="preview" data-test="import-preview-box">
    <div class="preview-head">
      <h3>预检结果</h3>
      <span>当前持仓版本 {{preview.bookRevision}}</span>
      <span>新增 {{preview.createCount}} · 更新 {{preview.updateCount}} · 不变 {{preview.unchangedCount}} · 保留 {{preview.retainedCount}}</span>
    </div>
    <ul v-if="preview.errors.length" class="error-list" role="alert">
      <li v-for="item in preview.errors" :key="item">{{item}}</li>
    </ul>
    <div v-if="preview.rows.length" class="table-wrap" tabindex="0" aria-label="逐行预检结果">
      <table data-test="import-preview">
        <caption>CSV 行预检结果（当前值与导入后值）</caption>
        <thead><tr><th scope="col">行</th><th scope="col">股票</th><th scope="col">动作</th><th scope="col">当前</th><th scope="col">导入后</th><th scope="col">问题</th></tr></thead>
        <tbody>
          <tr v-for="row in preview.rows" :key="row.line" :class="{invalid:row.errors.length>0}">
            <td>{{row.line}}</td>
            <td><strong>{{stockLabel(row)}}</strong><span v-if="row.displayName&&row.displayName!==row.instrumentId" class="code">{{row.instrumentId}}</span></td>
            <td><span class="tag" :data-action="row.action">{{actionLabel(row.action)}}</span></td>
            <td>{{currentText(row)}}</td>
            <td>{{targetText(row)}}</td>
            <td><ul v-if="row.errors.length" class="row-errors"><li v-for="item in row.errors" :key="item">{{item}}</li></ul><span v-else>—</span></td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="preview.retained.length" class="retained" data-test="import-retained">
      <h3>未列出的现有持仓（保持不变）</h3>
      <ul><li v-for="item in preview.retained" :key="item.instrumentId"><strong>{{item.instrumentId}}</strong> · {{item.quantity}} 股 / {{item.averageCost}} 元</li></ul>
    </div>
    <p v-if="!preview.valid" class="hint small">请修正 CSV 中的问题后重新选择文件并预检；当前不能确认导入。</p>
    <label v-if="preview.valid" class="ack">
      <input v-model="acknowledged" data-test="import-ack" type="checkbox" :disabled="busy||!!pending" />
      我已核对当前持仓和预检结果；导入只新增或更新 CSV 中列出的持仓，未列出的现有持仓保持不变，历史估值不会被改写。
    </label>
    <div v-if="!pending" class="actions">
      <button type="button" data-test="import-apply" :disabled="!canApply" @click="apply">{{applying?'正在导入…':'确认导入'}}</button>
      <button type="button" data-test="import-cancel" :disabled="busy||!!pending" @click="cancelPreview">取消预检</button>
    </div>
  </div>
  <div v-else class="actions">
    <button type="button" data-test="import-preflight" :disabled="!canPreflight" @click="preflight">{{previewing?'正在预检…':'预检'}}</button>
  </div>
</section>
</template>

<style scoped>
.import-panel{display:flex;flex-direction:column;gap:12px}
.heading{display:flex;justify-content:space-between;gap:16px;align-items:center;flex-wrap:wrap}
h2{font-size:20px;margin:0}h3{font-size:16px;margin:0 0 8px}
.hint{color:var(--muted);margin:0}.small{font-size:13px}
.choose{display:flex;gap:10px;align-items:center;flex-wrap:wrap}
.choose label{font-size:14px}
.choose input[type="file"]{width:100%;max-width:100%;min-width:0}
.error{color:light-dark(#aa2836,#ffabab);margin:0}
.error-list,.row-errors{margin:0;padding-left:18px;color:light-dark(#aa2836,#ffabab)}
.error-list{padding-left:20px}
button,input{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:light-dark(white,#172231);color:var(--ink)}
button{cursor:pointer}button:disabled{opacity:.5;cursor:not-allowed}
.actions{display:flex;gap:10px;flex-wrap:wrap}
.recovery{border:1px solid #d5b566;border-radius:10px;padding:14px;background:light-dark(#fffaf0,#2a2418)}
.preview{display:flex;flex-direction:column;gap:12px}
.preview-head{display:flex;gap:14px;flex-wrap:wrap;align-items:baseline}
.preview-head span{font-size:13px;color:var(--muted)}
.table-wrap{overflow-x:auto;border:1px solid var(--border);border-radius:10px}
table{border-collapse:collapse;width:100%;min-width:760px;font-size:14px}
caption{text-align:left;padding:10px 12px;color:var(--muted);font-size:13px}
th,td{padding:10px 12px;border-top:1px solid var(--border);text-align:left;vertical-align:top;overflow-wrap:anywhere}
th{font-weight:600;background:light-dark(#f7f8fa,#1d2a3a);border-top:0}
tr.invalid td{background:light-dark(#fff6f6,#2b1d20)}
.code{display:block;font-size:12px;color:var(--muted);margin-top:2px}
.tag{display:inline-block;padding:2px 8px;border-radius:999px;border:1px solid var(--border);font-size:12px;white-space:nowrap}
.tag[data-action="CREATE"]{border-color:#7fb08a}.tag[data-action="UPDATE"]{border-color:#7b9bc7}.tag[data-action="INVALID"]{border-color:#d69ca4}
.retained{border:1px solid var(--border);border-radius:10px;padding:12px}
.retained ul{margin:0;padding-left:20px}
.ack{display:flex;gap:10px;align-items:flex-start;line-height:1.5}
.ack input{min-height:auto;width:18px;height:18px;margin-top:2px}
code{font-size:12px;overflow-wrap:anywhere}
@media(max-width:760px){.import-panel{padding:18px}}
</style>
