<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRouter} from 'vue-router'
import {useAuthStore} from '../stores/auth'
import {searchInstruments,type Instrument} from '../api/market'
import {clearReadingHistory,readingHistoryKey} from '../stores/readingPreferences'

const props=withDefaults(defineProps<{enabled?:boolean}>(),{enabled:true})
const router=useRouter(),auth=useAuthStore()
const open=ref(false),query=ref(''),results=ref<Instrument[]>([]),searching=ref(false),searchError=ref('')
const activeIndex=ref(0),actionTarget=ref<Instrument|null>(null),previousFocus=ref<HTMLElement|null>(null)
const inputRef=ref<HTMLInputElement|null>(null)
const recent=ref<string[]>([])
let timer:ReturnType<typeof setTimeout>|undefined,sequence=0
const pageShortcuts=[
 {label:'模拟账户',keywords:['模拟','记账','模拟交易'],path:'/simulation'},
 {label:'我的持仓',keywords:['持仓','仓位'],path:'/portfolio'},
 {label:'策略回测',keywords:['回测','策略'],path:'/backtest'},
 {label:'预警规则',keywords:['预警','提醒'],path:'/alerts'},
 {label:'我的自选',keywords:['自选'],path:'/watchlist'},
 {label:'预测记录',keywords:['预测','五日'],path:'/predictions'},
 {label:'全市场选股',keywords:['选股','筛选','scanner'],path:'/#scanner'},
 {label:'消息中心',keywords:['消息','通知'],path:'/messages'},
 {label:'盘后 3 分钟复盘',keywords:['复盘','盘后','review'],path:'/review'},
 {label:'行情首页',keywords:['行情','首页'],path:'/'},
]
const trimmed=computed(()=>query.value.trim())
const matchedPages=computed(()=>{
 const q=trimmed.value.toLowerCase()
 if(!q)return pageShortcuts.slice(0,6)
 return pageShortcuts.filter(page=>page.label.toLowerCase().includes(q)||page.keywords.some(k=>k.toLowerCase().includes(q)))
})
const recentItems=computed(()=>recent.value.map(id=>({id,label:id})))
type Option={kind:'page';label:string;path:string}|{kind:'instrument';label:string;instrument:Instrument}
const options=computed<Option[]>(()=>{
 if(!trimmed.value){
  return [
   ...recentItems.value.map(item=>({kind:'instrument' as const,label:`最近浏览 · ${item.label}`,instrument:{instrumentId:item.id,displayName:item.id} as Instrument})),
   ...matchedPages.value.map(page=>({kind:'page' as const,label:page.label,path:page.path})),
  ]
 }
 const pages=matchedPages.value.map(page=>({kind:'page' as const,label:`跳转页面 · ${page.label}`,path:page.path}))
 const stocks=results.value.map(item=>({kind:'instrument' as const,label:`${item.displayName} · ${item.instrumentId}`,instrument:item}))
 return [...pages,...stocks]
})
watch(options,()=>{activeIndex.value=0})

function loadRecent(){
 let ids:string[]=[]
 try{
  const owner=auth.profile?.userId
  const paths=owner?JSON.parse(sessionStorage.getItem(readingHistoryKey(owner))||'[]'):[]
  if(Array.isArray(paths))ids=paths.map((path:string)=>/^\/market\/((?:SH|SZ|HK)\d{5,6})$/.exec(path)?.[1]).filter((id):id is string=>typeof id==='string'&&!!id)
 }catch{}
 recent.value=[...new Set(ids)].slice(0,8)
}
function openDialog(){
 if(!props.enabled||open.value)return
 previousFocus.value=document.activeElement instanceof HTMLElement?document.activeElement:null
 open.value=true
 query.value=''
 results.value=[]
 searchError.value=''
 actionTarget.value=null
 activeIndex.value=0
 loadRecent()
 void nextTick(()=>inputRef.value?.focus())
}
function closeDialog(restoreFocus=true){
 if(!open.value)return
 open.value=false
 clearTimeout(timer)
 sequence++
 actionTarget.value=null
 if(restoreFocus)void nextTick(()=>previousFocus.value?.focus())
}
function clearSearch(){
 clearTimeout(timer)
 sequence++
 query.value=''
 results.value=[]
 searchError.value=''
 searching.value=false
 actionTarget.value=null
 activeIndex.value=0
}
function queueSearch(){
 clearTimeout(timer)
 actionTarget.value=null
 const value=trimmed.value
 if(!value){sequence++;results.value=[];searching.value=false;searchError.value='';return}
 searching.value=true
 searchError.value=''
 timer=setTimeout(()=>void runSearch(value),180)
}
async function runSearch(value:string){
 const turn=++sequence
 try{
  const page=await searchInstruments(value)
  if(turn!==sequence||trimmed.value!==value)return
  results.value=Array.isArray(page?.items)?page.items:[]
 }catch(e){
  if(turn===sequence&&trimmed.value===value){results.value=[];searchError.value=(e as Error).message||'搜索暂不可用'}
 }finally{
  if(turn===sequence&&trimmed.value===value)searching.value=false
 }
}
function navigate(path:string){
 closeDialog(false)
 void router.push(path)
}
function chooseOption(option:Option|undefined,shift=false){
 if(!option)return
 if(option.kind==='page'){navigate(option.path);return}
 if(shift&&option.instrument.instrumentId&&!/^HK/.test(option.instrument.instrumentId)){
  actionTarget.value=option.instrument
  return
 }
 navigate('/market/'+option.instrument.instrumentId)
}
function chooseAction(kind:'analysis'|'predict'|'alert'|'order'){
 const target=actionTarget.value
 if(!target)return
 const id=target.instrumentId
 actionTarget.value=null
 if(kind==='analysis')navigate('/market/'+id)
 else if(kind==='predict')navigate('/market/'+id+'/predict')
 else if(kind==='alert')navigate('/alerts?instrumentId='+encodeURIComponent(id))
 else navigate('/simulation?instrumentId='+encodeURIComponent(id))
}
function onInputKeydown(event:KeyboardEvent){
 if(event.isComposing||event.keyCode===229)return
 if(event.key==='Escape'){event.preventDefault();event.stopPropagation();closeDialog();return}
 if(event.key==='ArrowDown'||event.key==='ArrowUp'){
  if(!options.value.length)return
  event.preventDefault()
  const last=options.value.length-1
  activeIndex.value=event.key==='ArrowDown'?(activeIndex.value>=last?0:activeIndex.value+1):(activeIndex.value<=0?last:activeIndex.value-1)
  void nextTick(()=>document.getElementById('quick-search-option-'+activeIndex.value)?.scrollIntoView?.({block:'nearest'}))
  return
 }
 if(event.key==='Enter'){
  event.preventDefault()
  chooseOption(options.value[activeIndex.value],event.shiftKey)
 }
}
function isTypingTarget(target:EventTarget|null){
 if(!(target instanceof HTMLElement))return false
 const tag=target.tagName.toLowerCase()
 return tag==='input'||tag==='textarea'||tag==='select'||target.isContentEditable||!!target.closest('[contenteditable="true"]')
}
function onGlobalKeydown(event:KeyboardEvent){
 if(!props.enabled)return
 if((event.ctrlKey||event.metaKey)&&event.key.toLowerCase()==='k'){
  event.preventDefault()
  if(open.value){closeDialog()}else{openDialog()}
  return
 }
 if(event.key==='/'&&!event.ctrlKey&&!event.metaKey&&!event.altKey&&!isTypingTarget(event.target)){
  event.preventDefault()
  openDialog()
 }
}
function onOpenEvent(){openDialog()}
watch(()=>auth.profile?.userId,(next,previous)=>{
 if(previous&&next!==previous)clearReadingHistory(previous)
 results.value=[];searchError.value='';query.value='';actionTarget.value=null
 if(open.value)closeDialog(false)
})
onMounted(()=>{
 window.addEventListener('keydown',onGlobalKeydown)
 window.addEventListener('aistock:open-quick-search',onOpenEvent)
})
onUnmounted(()=>{
 window.removeEventListener('keydown',onGlobalKeydown)
 window.removeEventListener('aistock:open-quick-search',onOpenEvent)
 clearTimeout(timer)
 sequence++
})
</script>
<template>
 <div v-if="open" class="quick-search-overlay" data-test="quick-search-overlay" @mousedown.self="closeDialog()">
  <section class="quick-search-dialog" role="dialog" aria-modal="true" aria-label="全局快搜" data-test="quick-search-dialog">
   <div class="quick-search-input-wrap">
    <span class="search-icon" aria-hidden="true">⌕</span>
    <input ref="inputRef" v-model="query" type="text" role="combobox" aria-autocomplete="list" aria-controls="quick-search-options"
      :aria-expanded="true" :aria-activedescendant="options.length?'quick-search-option-'+activeIndex:undefined"
      placeholder="输入股票代码、中文名或页面关键词（如 模拟 / 持仓）" autocomplete="off" @input="queueSearch" @keydown="onInputKeydown"/>
    <button type="button" class="search-close" aria-label="关闭快搜" @click="closeDialog()">Esc</button>
   </div>
   <div v-if="actionTarget" class="quick-search-actions" role="group" aria-label="选择快捷动作">
    <p>对 <strong>{{actionTarget.displayName || actionTarget.instrumentId}}</strong> 执行：</p>
    <div class="action-grid">
     <button type="button" @click="chooseAction('analysis')">分析</button>
     <button type="button" @click="chooseAction('predict')">预测</button>
     <button type="button" @click="chooseAction('alert')">设预警</button>
     <button type="button" @click="chooseAction('order')">模拟下单</button>
    </div>
    <button type="button" class="cancel-action" @click="actionTarget=null">返回搜索</button>
   </div>
   <ul v-else id="quick-search-options" class="quick-search-options" role="listbox" aria-label="搜索结果">
    <li v-if="searching&&trimmed" role="presentation" class="quick-search-state">正在搜索…</li>
    <li v-else-if="searchError" role="presentation" class="quick-search-error">搜索暂不可用：{{searchError}}</li>
    <li v-else-if="!options.length" role="presentation" class="quick-search-state">没有匹配的股票或页面，换一个代码或名称试试。</li>
    <li v-for="(option,index) in options" :key="option.kind+option.label+index" role="presentation">
     <button :id="'quick-search-option-'+index" type="button" role="option" :aria-selected="index===activeIndex"
       class="quick-search-option" :class="{active:index===activeIndex}" @mouseenter="activeIndex=index" @mousedown.prevent @click="chooseOption(option)">
      <span>{{option.label}}</span>
      <small v-if="option.kind==='instrument'">{{actionTarget===option.instrument?'':'Enter 直达'}}<template v-if="!/^HK/.test(option.instrument.instrumentId)"> · Shift+Enter 动作</template></small>
     </button>
    </li>
   </ul>
   <footer class="quick-search-footer">
    <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span><span><kbd>Enter</kbd> 打开</span><span><kbd>Shift</kbd>+<kbd>Enter</kbd> 动作</span><span><kbd>Esc</kbd> 关闭</span>
   </footer>
  </section>
 </div>
</template>
<style scoped>
.quick-search-overlay{position:fixed;inset:0;z-index:120;display:flex;align-items:flex-start;justify-content:center;padding:min(10vh,90px) 12px 24px;background:rgba(10,20,35,.42)}
.quick-search-dialog{width:min(600px,100%);max-height:min(76vh,640px);display:flex;flex-direction:column;overflow:hidden;border:1px solid var(--border);border-radius:14px;background:var(--surface);color:var(--ink);box-shadow:0 18px 50px rgba(10,25,50,.3)}
.quick-search-input-wrap{display:flex;align-items:center;gap:8px;padding:10px 12px;border-bottom:1px solid var(--border)}
.search-icon{font-size:20px;color:var(--muted)}
.quick-search-input-wrap input{flex:1;min-width:0;min-height:44px;border:0;outline:0;background:transparent;color:var(--ink);font:inherit;font-size:16px}
.search-close{min-height:36px;padding:2px 8px;border:1px solid var(--border);border-radius:6px;background:var(--canvas);color:var(--muted);font:inherit;font-size:12px;cursor:pointer}
.quick-search-options{margin:0;padding:6px;list-style:none;overflow:auto;flex:1}
.quick-search-option{display:flex;align-items:center;justify-content:space-between;gap:10px;width:100%;min-height:44px;padding:7px 10px;border:0;border-radius:8px;background:transparent;color:var(--ink);font:inherit;text-align:left;cursor:pointer}
.quick-search-option small{color:var(--muted);font-size:12px;white-space:nowrap}
.quick-search-option.active,.quick-search-option[aria-selected="true"]{background:color-mix(in srgb,var(--accent) 12%,var(--surface));color:var(--accent)}
.quick-search-option:focus-visible{outline:2px solid var(--accent)}
.quick-search-state,.quick-search-error{padding:12px 10px;color:var(--muted);font-size:14px}
.quick-search-error{color:light-dark(#b42318,#ffb4ab)}
.quick-search-actions{padding:12px 14px;overflow:auto}
.quick-search-actions p{margin:0 0 8px;font-size:14px}
.action-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:8px;margin-bottom:10px}
.action-grid button,.cancel-action{min-height:44px;padding:6px 8px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.action-grid button:hover{border-color:var(--accent);color:var(--accent)}
.cancel-action{font-size:13px;color:var(--muted)}
.quick-search-footer{display:flex;flex-wrap:wrap;gap:6px 14px;padding:8px 12px;border-top:1px solid var(--border);background:var(--canvas);color:var(--muted);font-size:12px}
.quick-search-footer kbd{font:inherit;font-size:11px;padding:0 4px;border:1px solid var(--border);border-radius:4px;background:var(--surface)}
@media(max-width:560px){.quick-search-dialog{max-height:82vh}.action-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.quick-search-footer span:nth-child(3){display:none}.quick-search-option{flex-direction:column;align-items:flex-start;gap:2px}}
</style>