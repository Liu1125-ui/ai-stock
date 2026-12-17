<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {addWatchlistNote,watchlistNotes,type WatchlistNote} from '../../api/watchlist'
const props=defineProps<{stocks?:string[];owner?:string}>()
const stockList=computed(()=>[...new Set((props.stocks||[]).filter(id=>/^(SH|SZ)[0-9]{6}$/.test(id)))])
const instrument=ref(''),activeCode=ref('')
const notes=ref<WatchlistNote[]>([]),loading=ref(false),loadError=ref(''),notice=ref('')
const body=ref(''),predictionId=ref('')
const submitting=ref(false),submitError=ref('')
type Draft={noteId:string;instrumentId:string;body:string;predictionId?:string}
const pending=ref<Draft|null>(null)
let noteSequence=0
const current=computed(()=>instrument.value.trim().toUpperCase())
function uuid(){
 const c=globalThis.crypto as Crypto|undefined
 if(c&&typeof c.randomUUID==='function')return c.randomUUID()
 return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g,g=>{const r=Math.random()*16|0;return (g==='x'?r:(r&3|8)).toString(16)})
}
const errText=(e:unknown)=>{const message=e instanceof Error?e.message:'';return message&&!/failed to fetch|networkerror|load failed/i.test(message)?message:'网络连接失败，请稍后重试'}
function resetDraft(){body.value='';predictionId.value='';pending.value=null;submitError.value=''}
function resetAll(){noteSequence++;activeCode.value='';instrument.value='';notes.value=[];loading.value=false;loadError.value='';notice.value='';submitting.value=false;resetDraft()}
watch(()=>props.owner,resetAll)
async function loadNotes(target:string){
 const turn=++noteSequence
 loading.value=true;loadError.value=''
 try{
  const data=await watchlistNotes(target)
  if(turn!==noteSequence||activeCode.value!==target)return
  notes.value=data
 }catch(e){
  if(turn===noteSequence&&activeCode.value===target)loadError.value='笔记读取失败：'+errText(e)
 }finally{if(turn===noteSequence&&activeCode.value===target)loading.value=false}
}
function refresh(){if(activeCode.value)void loadNotes(activeCode.value)}
watch(current,next=>{
 if(!/^(SH|SZ)[0-9]{6}$/.test(next)){noteSequence++;activeCode.value='';notes.value=[];loading.value=false;loadError.value='';notice.value='';resetDraft();return}
 if(next!==instrument.value)instrument.value=next
 if(next===activeCode.value)return
 activeCode.value=next;notes.value=[];loadError.value='';notice.value='';resetDraft()
 void loadNotes(next)
})
const cleaned=computed(()=>body.value.trim())
const bodyLength=computed(()=>[...cleaned.value].length)
const bodyError=computed(()=>{
 if(!cleaned.value)return '请输入笔记内容'
 if(bodyLength.value>500)return '笔记正文最多 500 字'
 if(/[\u0000-\u0009\u000B-\u001F\u007F-\u009F]/.test(body.value))return '笔记正文不能包含除换行外的控制字符'
 return ''
})
const predictionError=computed(()=>{
 const value=predictionId.value.trim()
 if(!value)return ''
 return /^[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}$/.test(value)?'':'预测编号需为 36 位 UUID 格式（可不填）'
})
const canSubmit=computed(()=>!!activeCode.value&&!submitting.value&&!bodyError.value&&!predictionError.value)
const canRetry=computed(()=>!!pending.value&&!!submitError.value&&pending.value.instrumentId===activeCode.value&&pending.value.body===cleaned.value&&(pending.value.predictionId||'')===predictionId.value.trim().toLowerCase())
function buildDraft():Draft{
 const target=activeCode.value,text=cleaned.value,pid=predictionId.value.trim().toLowerCase()
 if(pending.value&&pending.value.instrumentId===target&&pending.value.body===text&&(pending.value.predictionId||'')===pid)return pending.value
 return {noteId:uuid(),instrumentId:target,body:text,...(pid?{predictionId:pid}:{})}
}
function submitErrorText(e:unknown){
 const code=(e as {code?:string})?.code
 if(code==='NOTE_PREDICTION_INVALID')return '预测引用无效：该预测不存在、不属于当前账号，或与所选股票不一致；笔记未保存。'
 if(code==='PREDICTION_SERVICE_UNAVAILABLE')return '预测服务暂不可用，笔记未保存；可稍后重试，重试会沿用原笔记编号。'
 if(code==='REQUEST_CONFLICT')return '该笔记编号已用于不同内容，请修改内容后重新提交。'
 if(code==='AUTH_REQUIRED')return '请先重新登录后再保存笔记。'
 return '保存失败：'+errText(e)+'；可点击重试，重试会沿用原笔记编号。'
}
async function submit(draft?:Draft){
 if(!activeCode.value||submitting.value)return
 if(!draft&&!canSubmit.value){submitError.value=bodyError.value||predictionError.value;return}
 const target=activeCode.value
 const payload=draft||buildDraft()
 pending.value=payload
 submitting.value=true;submitError.value='';notice.value=''
 try{
  const created=await addWatchlistNote(payload)
  if(activeCode.value!==target)return
  notes.value=notes.value.some(n=>n.noteId===created.noteId)?notes.value.map(n=>n.noteId===created.noteId?created:n):[...notes.value,created]
  if(pending.value?.noteId===payload.noteId)pending.value=null
  if(cleaned.value===payload.body&&predictionId.value.trim().toLowerCase()===(payload.predictionId||'')){body.value='';predictionId.value=''}
  notice.value='笔记已保存'
 }catch(e){
  if(activeCode.value!==target)return
  submitError.value=submitErrorText(e)
 }finally{if(activeCode.value===target)submitting.value=false}
}
function retry(){if(pending.value&&canRetry.value)void submit(pending.value)}
function fmtTime(value:string){const d=new Date(value);return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'})}
</script>
<template>
<section class="notes" aria-labelledby="watchlist-notes-title">
 <header><h2 id="watchlist-notes-title">个人笔记</h2><span class="hint">仅本人可见 · 按追加顺序展示</span></header>
 <p class="hint">选择自选股或输入沪深代码，查看该股票的笔记时间线；笔记只追加，不提供修改或删除，也不自动调用预测或 AI。</p>
 <div class="row">
  <input v-model.trim="instrument" list="watchlist-note-stocks" maxlength="8" placeholder="选择自选股或输入 SH600030" aria-label="笔记股票代码"/>
  <datalist id="watchlist-note-stocks"><option v-for="id in stockList" :key="id" :value="id"/></datalist>
  <button type="button" :disabled="!activeCode||loading" @click="refresh">{{loading?'读取中…':'刷新笔记'}}</button>
 </div>
 <p v-if="instrument&&!/^(SH|SZ)[0-9]{6}$/.test(current)" class="error" role="alert">请输入沪深代码（如 SH600030）</p>
 <template v-if="activeCode">
  <p v-if="loadError" class="error" role="alert">{{loadError}} <button type="button" @click="refresh">重试读取</button></p>
  <p v-else-if="loading">笔记读取中…</p>
  <p v-else-if="!notes.length" class="hint">该股票暂无笔记，可在下方追加第一条。</p>
  <ol v-else class="timeline">
   <li v-for="n in notes" :key="n.noteId">
    <time :datetime="n.createdAt">{{fmtTime(n.createdAt)}}</time>
    <p class="note-body">{{n.body}}</p>
    <router-link v-if="n.predictionId" :to="{path:'/predictions',query:{predictionId:n.predictionId}}">引用预测 {{n.predictionId}}</router-link>
   </li>
  </ol>
  <form class="form" @submit.prevent="submit()">
   <label for="watchlist-note-body">追加笔记</label>
   <textarea id="watchlist-note-body" v-model="body" rows="3" placeholder="最多 500 字；仅追加，保存后不能修改或删除" aria-describedby="watchlist-note-count"></textarea>
   <p id="watchlist-note-count" class="hint">{{bodyLength}} / 500 字</p>
   <p v-if="body && bodyError" class="error" role="alert">{{bodyError}}</p>
   <label for="watchlist-note-prediction">预测编号（可选）</label>
   <input id="watchlist-note-prediction" v-model.trim="predictionId" maxlength="36" placeholder="可选：关联本人对该股的预测 UUID"/>
   <p v-if="predictionId && predictionError" class="error" role="alert">{{predictionError}}</p>
   <p v-if="submitError" class="error" role="alert">{{submitError}}</p>
   <div class="row">
    <button type="submit" :disabled="!canSubmit">{{submitting?'保存中…':'追加笔记'}}</button>
    <button v-if="pending&&submitError&&canRetry" type="button" :disabled="submitting" @click="retry">重试提交</button>
    <span role="status">{{notice}}</span>
   </div>
  </form>
 </template>
 <p v-else class="hint">请选择自选股或输入股票代码后查看笔记。</p>
</section>
</template>
<style scoped>
.notes{margin-top:24px;border:1px solid var(--border);border-radius:14px;padding:20px;line-height:1.7}
.notes header{display:flex;gap:12px;flex-wrap:wrap;align-items:baseline}
.notes h2{margin:0;font-size:18px}
.hint{color:var(--muted);font-size:14px}
.row{display:flex;gap:10px;flex-wrap:wrap;align-items:center;margin:10px 0}
.notes input,.notes textarea{width:100%;box-sizing:border-box;padding:8px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:inherit}
.row input{flex:1;min-width:200px;width:auto}
.notes button{background:transparent;border:1px solid currentColor;color:var(--accent);padding:7px 12px;border-radius:8px;cursor:pointer}
.notes button:disabled{opacity:.5;cursor:not-allowed}
.form{display:flex;flex-direction:column;gap:6px;margin-top:14px;border-top:1px solid var(--border);padding-top:14px}
.timeline{list-style:none;padding:0;margin:14px 0;display:flex;flex-direction:column;gap:12px}
.timeline li{border-left:3px solid var(--accent);padding:2px 0 2px 12px}
.timeline time{color:var(--muted);font-size:13px}
.note-body{margin:4px 0;white-space:pre-wrap;overflow-wrap:anywhere}
.error{color:light-dark(#b42318,#ffb4ab)}
@media(max-width:480px){.notes{padding:14px}}
</style>
