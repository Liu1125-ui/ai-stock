<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import {searchInstruments} from '../../api/market'
import {addWatchlistNote,watchlistNotes,type WatchlistNote} from '../../api/watchlist'
type StockOption={instrumentId:string;name:string;inWatchlist:boolean}
const props=defineProps<{stocks?:string[];names?:Record<string,string>;owner?:string}>()
const exactCode=/^(SH|SZ)[0-9]{6}$/
const stockList=computed(()=>[...new Set((props.stocks||[]).filter(id=>exactCode.test(id)))])
const remoteNames=ref<Record<string,string>>({})
const remoteResults=ref<StockOption[]>([])
const searchLoading=ref(false),searchError=ref('')
const pickerOpen=ref(false),activeOption=ref(-1)
let searchTimer:number|undefined,searchSeq=0
const mergedNames=computed<Record<string,string>>(()=>{
 const map:Record<string,string>={...remoteNames.value}
 for(const [id,name] of Object.entries(props.names||{})){
  const clean=name?.trim()
  if(clean&&clean.toUpperCase()!==id.toUpperCase())map[id]=clean
 }
 return map
})
function displayName(id:string){return mergedNames.value[id]||''}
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
function clearSearchTimer(){if(searchTimer!==undefined){window.clearTimeout(searchTimer);searchTimer=undefined}}
function resetAll(){noteSequence++;searchSeq++;clearSearchTimer();activeCode.value='';instrument.value='';notes.value=[];loading.value=false;loadError.value='';notice.value='';submitting.value=false;remoteNames.value={};remoteResults.value=[];searchLoading.value=false;searchError.value='';pickerOpen.value=false;activeOption.value=-1;resetDraft()}
watch(()=>props.owner,resetAll)
const options=computed<StockOption[]>(()=>{
 const raw=instrument.value.trim(),kw=raw.toUpperCase()
 const showAll=!raw
 const watchOptions:StockOption[]=stockList.value.map(id=>({instrumentId:id,name:displayName(id),inWatchlist:true}))
 const matchedWatch=showAll?watchOptions:watchOptions.filter(o=>o.instrumentId.includes(kw)||o.name.toUpperCase().includes(kw))
 if(showAll)return matchedWatch
 const seen=new Set(matchedWatch.map(o=>o.instrumentId))
 const extras=remoteResults.value.filter(o=>!seen.has(o.instrumentId))
 return [...matchedWatch,...extras]
})
function selectOption(option:StockOption){
 clearSearchTimer();searchSeq++;searchLoading.value=false;searchError.value=''
 if(option.name)remoteNames.value={...remoteNames.value,[option.instrumentId]:option.name}
 pickerOpen.value=false;activeOption.value=-1
 instrument.value=option.instrumentId
}
function onPickerFocus(){pickerOpen.value=!exactCode.test(instrument.value.trim().toUpperCase());activeOption.value=-1}
function onPickerBlur(){pickerOpen.value=false;activeOption.value=-1}
function onPickerKeydown(event:KeyboardEvent){
 if(event.key==='Escape'){pickerOpen.value=false;activeOption.value=-1;return}
 if(!pickerOpen.value&&(event.key==='ArrowDown'||event.key==='ArrowUp')){pickerOpen.value=true}
 if(!options.value.length)return
 if(event.key==='ArrowDown'){event.preventDefault();activeOption.value=(activeOption.value+1)%options.value.length}
 else if(event.key==='ArrowUp'){event.preventDefault();activeOption.value=activeOption.value<=0?options.value.length-1:activeOption.value-1}
 else if(event.key==='Enter'&&pickerOpen.value&&activeOption.value>=0&&options.value[activeOption.value]){
  event.preventDefault()
  selectOption(options.value[activeOption.value]!)
 }
}
watch(instrument,value=>{
 clearSearchTimer();searchError.value='';activeOption.value=-1
 const kw=value.trim()
 if(!kw||exactCode.test(kw.toUpperCase())){searchSeq++;searchLoading.value=false;remoteResults.value=[];return}
 const turn=++searchSeq,owner=props.owner
 searchLoading.value=true
 searchTimer=window.setTimeout(async()=>{
  try{
   const page=await searchInstruments(kw,1,8)
   if(turn!==searchSeq||props.owner!==owner)return
   const found:StockOption[]=[]
   const nextNames={...remoteNames.value}
   for(const item of page.items){
    if(!exactCode.test(item.instrumentId))continue
    const cleanName=item.displayName?.trim()||''
    const label=cleanName&&cleanName.toUpperCase()!==item.instrumentId.toUpperCase()?cleanName:''
    if(label)nextNames[item.instrumentId]=label
    found.push({instrumentId:item.instrumentId,name:label,inWatchlist:stockList.value.includes(item.instrumentId)})
   }
   remoteNames.value=nextNames
   remoteResults.value=found
  }catch{
   if(turn===searchSeq&&props.owner===owner){remoteResults.value=[];searchError.value='搜索暂不可用，仍可直接输入沪深代码（如 SH600030）'}
  }finally{if(turn===searchSeq&&props.owner===owner)searchLoading.value=false}
 },220)
})
onBeforeUnmount(()=>{noteSequence++;searchSeq++;clearSearchTimer()})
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
 pickerOpen.value=false;activeOption.value=-1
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
 <p class="hint">选择自选股，或输入中文名称、沪深代码搜索；笔记只追加，不提供修改或删除，也不自动调用预测或 AI。</p>
 <div class="row">
  <div class="picker">
   <input
    v-model.trim="instrument"
    maxlength="32"
    autocomplete="off"
    role="combobox"
    :aria-expanded="pickerOpen"
    aria-controls="watchlist-note-options"
    aria-autocomplete="list"
    placeholder="选择自选股，或搜索名称/代码（如 中信 或 SH600030）"
    aria-label="笔记股票代码"
    @focus="onPickerFocus"
    @blur="onPickerBlur"
    @keydown="onPickerKeydown"
   />
   <span class="picker-caret" aria-hidden="true">▾</span>
   <ul v-if="pickerOpen" id="watchlist-note-options" class="picker-menu" role="listbox" aria-label="可选股票">
    <li
     v-for="(opt,idx) in options"
     :key="opt.instrumentId"
     role="option"
     :aria-selected="activeCode===opt.instrumentId"
     :class="['picker-option',{active:idx===activeOption,selected:activeCode===opt.instrumentId}]"
     @mousedown.prevent="selectOption(opt)"
    >
     <span class="opt-name">{{opt.name||opt.instrumentId}}</span>
     <span class="opt-code">{{opt.instrumentId}}</span>
     <span v-if="opt.inWatchlist" class="opt-tag">自选</span>
    </li>
    <li v-if="searchLoading" class="picker-hint" role="presentation">正在搜索股票…</li>
    <li v-else-if="searchError" class="picker-hint picker-err" role="presentation">{{searchError}}</li>
    <li v-else-if="!options.length" class="picker-hint" role="presentation">未找到匹配的沪深股票</li>
   </ul>
  </div>
  <button type="button" :disabled="!activeCode||loading" @click="refresh">{{loading?'读取中…':'刷新笔记'}}</button>
 </div>
 <p v-if="activeCode" class="picked-stock">当前股票：<strong>{{displayName(activeCode)||activeCode}}</strong><span v-if="displayName(activeCode)" class="picked-code">（{{activeCode}}）</span></p>
 <p v-else-if="!pickerOpen&&instrument&&!exactCode.test(current)" class="error" role="alert">请输入沪深代码（如 SH600030）或从下拉列表选择</p>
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
.picker{position:relative;flex:1;min-width:220px}
.picker input{width:100%;padding-right:28px}
.picker-caret{position:absolute;right:10px;top:50%;transform:translateY(-50%);color:var(--muted);pointer-events:none;font-size:12px}
.picker-menu{position:absolute;left:0;right:0;top:calc(100% + 4px);z-index:30;margin:0;padding:4px;list-style:none;max-height:260px;overflow-y:auto;border:1px solid var(--border);border-radius:10px;background:var(--surface);box-shadow:0 10px 24px rgba(20,40,80,.14)}
.picker-option{display:flex;align-items:center;gap:8px;padding:8px 10px;border-radius:7px;cursor:pointer;font-size:14px}
.picker-option:hover,.picker-option.active{background:var(--canvas)}
.picker-option.selected{color:var(--accent);font-weight:600}
.opt-name{font-weight:600}
.opt-code{color:var(--muted);font-size:13px;font-variant-numeric:tabular-nums}
.opt-tag{margin-left:auto;padding:1px 6px;border-radius:5px;background:color-mix(in srgb,var(--accent) 10%,transparent);color:var(--accent);font-size:11px;font-weight:500}
.picker-hint{padding:8px 10px;font-size:13px;color:var(--muted)}
.picker-err{color:light-dark(#b42318,#ffb4ab)}
.picked-stock{margin:4px 0 8px;font-size:13px;color:var(--muted)}
.picked-stock strong{color:var(--ink)}
.picked-code{font-variant-numeric:tabular-nums}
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
