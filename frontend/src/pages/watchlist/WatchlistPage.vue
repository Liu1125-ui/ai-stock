<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useAuthStore} from '../../stores/auth'
import PageState from '../../components/PageState.vue'
import {useRoute,useRouter} from 'vue-router'
import {watchlistPage} from '../../router/listContext'
import {useListScroll} from '../../router/listScroll'
import {summaries,type Summary} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
import WatchlistCards from '../../components/market/WatchlistCards.vue'
import WatchlistNotes from './WatchlistNotes.vue'
import MomentumSignalsTab from './MomentumSignalsTab.vue'
import HoldingsSellSignalsTab from './HoldingsSellSignalsTab.vue'
import type { PositionSignalSource } from '../../api/signals'
import {deleteWatchlistGroup,updateWatchlistGroup,updateWatchlistPins,watchlistGroups,type WatchlistGroupState} from '../../api/watchlist'
import {arrangeStocks,groupNameError,importPlan,tagMap,type LegacyTag} from './watchlistOrganizer'
const route=useRoute(),router=useRouter(),restoreListScroll=useListScroll()
type WatchTab='list'|'momentum'|'sell-signals'
const activeTab=ref<WatchTab>(route.query.tab==='momentum'?'momentum':route.query.tab==='sell-signals'?'sell-signals':'list')
const momentumVisited=ref(activeTab.value==='momentum')
const sellVisited=ref(activeTab.value==='sell-signals')
const sellSource=computed<PositionSignalSource>(()=>route.query.source==='SIM'?'SIM':route.query.source==='WATCH'?'WATCH':'REAL')
function selectTab(next:WatchTab){
 activeTab.value=next
 if(next==='momentum')momentumVisited.value=true
 if(next==='sell-signals')sellVisited.value=true
 const query:Record<string,string>={}
 if(next!=='list')query.tab=next
 if(next==='list'&&store.page>1)query.page=String(store.page)
 if(next==='sell-signals'&&route.query.source)query.source=String(route.query.source)
 void router.replace({path:'/watchlist',query})
}
watch(()=>route.query.tab,value=>{
 const next:WatchTab=value==='momentum'?'momentum':value==='sell-signals'?'sell-signals':'list'
 activeTab.value=next
 if(next==='momentum')momentumVisited.value=true
 if(next==='sell-signals')sellVisited.value=true
})
const store=useWatchlistStore(),quotes=ref<Record<string,Summary>>({}),marketError=ref(''),error=ref(''),busyId=ref('');let sequence=0
const account=useAuthStore()
const key=computed(()=>account.profile?.userId?'stock:tags:'+account.profile.userId:'')
const labelState=ref<WatchlistGroupState>({groups:[],labels:[]})
const legacy=ref<Record<string,LegacyTag>>({})
const order=ref(''),filter=ref(''),batch=ref<string[]>([]),notice=ref(''),groupError=ref('')
const group=ref(''),deleteName=ref(''),confirmDelete=ref('')
const syncing=ref(false),groupBusy=ref(false),migrating=ref(false)
let turnGroups=0
const tags=computed(()=>tagMap(labelState.value.labels))
const groupNames=computed(()=>labelState.value.groups.map(g=>g.name))
const groupInputError=computed(()=>group.value?groupNameError(group.value):'')
const ordered=computed(()=>arrangeStocks(store.items,tags.value,quotes.value,filter.value,order.value))
const noteNames=computed(()=>Object.fromEntries(Object.entries(quotes.value).filter(([,q])=>q.displayName).map(([id,q])=>[id,q.displayName!.trim()])))
const plan=computed(()=>importPlan(store.items,legacy.value,tags.value))
const importable=computed(()=>plan.value.total)
const compareLink=computed(()=>batch.value.length>=2&&batch.value.length<=3?{path:'/comparisons',query:{source:'watchlist',ids:batch.value.join(',')}}:null)
const errText=(e:unknown)=>{const message=e instanceof Error?e.message:'';return message&&!/failed to fetch|networkerror|load failed/i.test(message)?message:'网络连接失败，请稍后重试'}
function groupCount(name:string){return labelState.value.groups.find(g=>g.name===name)?.count??0}
function resetOrganize(){
 turnGroups++;syncing.value=false;groupBusy.value=false;migrating.value=false
 labelState.value={groups:[],labels:[]};legacy.value={};order.value='';filter.value='';batch.value=[]
 group.value='';deleteName.value='';confirmDelete.value='';notice.value='';groupError.value=''
}
async function syncGroups(){
 const owner=key.value
 if(!owner||syncing.value)return
 const turn=++turnGroups
 syncing.value=true;groupError.value=''
 try{
  const data=await watchlistGroups()
  if(turn!==turnGroups||key.value!==owner)return
  labelState.value=data
 }catch(e){
  if(turn===turnGroups&&key.value===owner)groupError.value='分组同步未确认：'+errText(e)
 }finally{if(turn===turnGroups&&key.value===owner)syncing.value=false}
}
watch(key,k=>{
 resetOrganize()
 try{if(k)legacy.value=JSON.parse(localStorage.getItem(k)||'{}')||{}}catch{groupError.value='无法读取本机旧分组'}
 if(k)void syncGroups()
},{immediate:true})
watch(()=>store.items,()=>{batch.value=[];filter.value=''})
watch(filter,()=>{batch.value=[]})
async function changeMembers(add:boolean){
 const owner=key.value,ids=[...batch.value],name=group.value.trim()
 if(!owner||!ids.length||groupBusy.value)return
 const invalid=groupNameError(name)
 if(invalid){groupError.value=invalid;return}
 groupBusy.value=true;groupError.value='';notice.value=''
 try{
  const data=await updateWatchlistGroup({ids,group:name,add})
  if(key.value!==owner)return
  labelState.value=data
  notice.value=add?`已将 ${ids.length} 只加入分组「${name}」`:`已将 ${ids.length} 只移出分组「${name}」`
 }catch(e){if(key.value===owner)groupError.value=errText(e)}
 finally{if(key.value===owner)groupBusy.value=false}
}
async function setPin(pin:boolean){
 const owner=key.value,ids=[...batch.value]
 if(!owner||!ids.length||groupBusy.value)return
 groupBusy.value=true;groupError.value='';notice.value=''
 try{
  for(let i=0;i<ids.length;i+=20)await updateWatchlistPins(ids.slice(i,i+20).map(id=>({id,pin})))
  const data=await watchlistGroups()
  if(key.value!==owner)return
  labelState.value=data
  notice.value=pin?'已置顶所选股票':'已取消置顶所选股票'
 }catch(e){if(key.value===owner)groupError.value=errText(e)}
 finally{if(key.value===owner)groupBusy.value=false}
}
function askDelete(name:string){
 const trimmed=name.trim(),invalid=groupNameError(trimmed)
 if(invalid){confirmDelete.value='';groupError.value=invalid;return}
 groupError.value='';confirmDelete.value=trimmed
}
function cancelDelete(){confirmDelete.value=''}
async function removeGroup(){
 const owner=key.value,name=confirmDelete.value
 if(!owner||!name||groupBusy.value)return
 groupBusy.value=true;groupError.value='';notice.value=''
 try{
  const data=await deleteWatchlistGroup(name)
  if(key.value!==owner)return
  labelState.value=data
  if(filter.value===name)filter.value=''
  if(deleteName.value.trim()===name)deleteName.value=''
  confirmDelete.value=''
  notice.value=`已删除分组「${name}」，保留自选股、预警与历史`
 }catch(e){
  if(key.value===owner){groupError.value=errText(e);confirmDelete.value=''}
 }
 finally{if(key.value===owner)groupBusy.value=false}
}
async function migrateLabels(){
 const owner=key.value,snapshot=plan.value
 if(!owner||!snapshot.total||migrating.value)return
 migrating.value=true;groupError.value='';notice.value=''
 try{
  for(const [name,ids] of Object.entries(snapshot.byGroup)){
   if(groupNameError(name))continue
   for(let i=0;i<ids.length;i+=20)await updateWatchlistGroup({ids:ids.slice(i,i+20),group:name,add:true})
  }
  for(let i=0;i<snapshot.pins.length;i+=20)await updateWatchlistPins(snapshot.pins.slice(i,i+20).map(id=>({id,pin:true})))
  const data=await watchlistGroups()
  if(key.value!==owner)return
  labelState.value=data
  notice.value='已把本机旧分组与置顶导入当前账号'
 }catch(e){if(key.value===owner)groupError.value='导入本机旧分组未完成：'+errText(e)}
 finally{if(key.value===owner)migrating.value=false}
}
async function load(page=1){const turn=++sequence;error.value='';marketError.value='';quotes.value={};try{await store.load(page)}catch(e){if(turn===sequence)error.value=(e as Error).message;return}if(turn!==sequence)return;try{const data=store.items.length?await summaries(store.items.map(x=>x.instrumentId)):[];if(turn===sequence)quotes.value=Object.fromEntries(data.map(x=>[x.instrumentId,x]))}catch{if(turn===sequence)marketError.value='行情暂不可用'}}
async function remove(id:string){
 busyId.value=id;error.value='';const owner=key.value
 try{
  await store.remove(id);sequence++;delete quotes.value[id]
  batch.value=batch.value.filter(x=>x!==id)
  if(owner&&key.value===owner){
   try{const data=await watchlistGroups();if(key.value===owner)labelState.value=data}catch{}
  }
 }catch(e){error.value=(e as Error).message}finally{busyId.value=''}
}
function changePage(page:number){
 void router.replace({path:'/watchlist',query:page>1?{page:String(page)}:{}})
}
watch(()=>watchlistPage(route.query.page),page=>void load(page))
onMounted(()=>{
 const path=route.fullPath
 void load(watchlistPage(route.query.page)).then(()=>restoreListScroll(path))
})
onUnmounted(()=>{sequence++})
</script>
<template><main class="market-page"><p class="eyebrow">我的关注</p><h1>自选股</h1><p class="hint">这份列表仅属于你。行情加载失败时，仍可查看或移除已保存的股票。</p><nav class="watch-tabs" role="tablist" aria-label="自选股视图"><button type="button" role="tab" :aria-selected="activeTab==='list'" :class="{active:activeTab==='list'}" data-test="tab-watchlist-list" @click="selectTab('list')">我的自选（{{store.total}}）</button><button type="button" role="tab" :aria-selected="activeTab==='momentum'" :class="{active:activeTab==='momentum'}" data-test="tab-watchlist-momentum" @click="selectTab('momentum')">走势偏强观察</button><button type="button" role="tab" :aria-selected="activeTab==='sell-signals'" :class="{active:activeTab==='sell-signals'}" data-test="tab-watchlist-sell" @click="selectTab('sell-signals')">持仓卖出观察</button></nav><section v-if="activeTab==='momentum'||momentumVisited" v-show="activeTab==='momentum'" class="market-panel"><MomentumSignalsTab :owner="account.profile?.userId||''" @watchlist-changed="load(store.page)"/></section><section v-if="activeTab==='sell-signals'||sellVisited" v-show="activeTab==='sell-signals'" class="market-panel"><HoldingsSellSignalsTab :owner="account.profile?.userId||''" :initial-source="sellSource"/></section><section v-show="activeTab==='list'" class="market-panel"><div class="heading"><h2>已保存 {{store.total}} 只</h2><div class="heading"><router-link :to="{path:'/comparisons',query:{source:'watchlist'}}">选择股票对比</router-link><router-link to="/">搜索更多股票</router-link><el-button :loading="store.loading" @click="load(store.page)">刷新行情状态</el-button></div></div><PageState v-if="error" kind="error" :message="'自选股操作未完成。'+error" action-label="重新读取自选股" @action="load(store.page)"/><details v-if="store.items.length" class="organize">
<summary>整理本页自选 · 分组、置顶、对比与排序</summary>
<div><select v-model="order" aria-label="本页排序"><option value="">默认排序</option><option value="gain">涨幅优先</option><option value="loss">跌幅优先</option><option value="close">收盘价从高到低</option></select>
<select v-model="filter" aria-label="筛选分组"><option value="">全部分组</option><option v-for="g in groupNames" :key="g" :value="g">{{g}}（{{groupCount(g)}}）</option></select>
<button type="button" :disabled="syncing" @click="syncGroups()">{{syncing?'读取中…':'重新读取分组'}}</button></div>
<p v-if="groupError" class="error" role="alert">{{groupError}}</p>
<p class="hint">一只股票可以同时属于多个分组；按分组筛选时，它会出现在所属的每个分组结果中。</p>
<div><label v-for="s in ordered" :key="s.instrumentId"><input type="checkbox" v-model="batch" :value="s.instrumentId"/>{{tags[s.instrumentId]?.pin?'★ ':''}}{{quotes[s.instrumentId]?.displayName||s.instrumentId}} {{(tags[s.instrumentId]?.groups||[]).join(' / ')}}</label></div>
<p v-if="batch.length>3" class="error" role="alert">已选择 {{batch.length}} 只；对比功能最多选择 3 只，请只保留 2–3 只后对比。</p>
<div v-if="compareLink"><router-link class="compare-link" :to="compareLink">对比所选（{{batch.length}} 只）</router-link></div>
<div><input v-model.trim="group" list="watchlist-group-options" maxlength="16" placeholder="输入或选择组名" aria-label="分组名称"/>
<datalist id="watchlist-group-options"><option v-for="g in groupNames" :key="g" :value="g"/></datalist>
<button type="button" :disabled="!batch.length||!group||groupBusy" @click="changeMembers(true)">加入分组</button><button type="button" :disabled="!batch.length||!group||groupBusy" @click="changeMembers(false)">移出分组</button>
<button type="button" :disabled="!batch.length||groupBusy" @click="setPin(true)">置顶</button><button type="button" :disabled="!batch.length||groupBusy" @click="setPin(false)">取消置顶</button>
<span role="status">{{groupBusy?'同步中…':notice}}</span></div>
<p v-if="groupInputError" class="error" role="alert">{{groupInputError}}</p>
<div v-if="groupNames.length" class="delete-group"><input v-model.trim="deleteName" list="watchlist-group-options" maxlength="16" placeholder="输入或选择要删除的分组" aria-label="要删除的分组名"/>
<button type="button" :disabled="!deleteName||groupBusy" @click="askDelete(deleteName)">删除分组</button></div>
<div v-if="confirmDelete" class="confirm" role="alertdialog" aria-label="确认删除分组"><p>确认删除分组「{{confirmDelete}}」？只移除该分组的归属，<strong>不会删除自选股、预警规则与提醒、笔记或历史，也不会取消置顶</strong>。</p>
<button type="button" :disabled="groupBusy" @click="removeGroup">确认删除</button><button type="button" :disabled="groupBusy" @click="cancelDelete">取消</button></div>
<div v-if="importable"><button type="button" :disabled="migrating" @click="migrateLabels">{{migrating?'导入中…':'导入本机旧分组与置顶（'+importable+' 只）'}}</button></div>
<p class="hint">本机旧分组仅保存在当前浏览器；导入后会转为账号分组，换设备登录仍可查看。</p>
</details>
<WatchlistCards :items="ordered" :return-to="route.fullPath" :list-loading="store.loading" :list-loaded="!error" :summaries="quotes" :market-error="marketError" :busy-id="busyId" @remove="remove"/><el-pagination v-if="store.total>20" :current-page="store.page" :page-size="20" :total="store.total" layout="prev,pager,next" @current-change="changePage"/></section>
<WatchlistNotes v-show="activeTab==='list'" :key="account.profile?.userId||'guest'" :owner="account.profile?.userId||''" :stocks="store.items.map(x=>x.instrumentId)" :names="noteNames"/></main></template>
<style scoped>.watch-tabs{display:flex;flex-wrap:wrap;gap:6px;margin-top:16px;border-bottom:1px solid var(--border);padding-bottom:8px}.watch-tabs button{font:inherit;min-height:40px;padding:7px 14px;border:1px solid transparent;border-radius:8px;background:transparent;color:var(--muted);cursor:pointer;font-weight:600}.watch-tabs button.active{background:var(--accent);color:white}.watch-tabs button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}</style>
<style scoped>.market-page{max-width:1100px;margin:auto;padding:36px 24px 80px}.market-page h1{font-size:32px;margin:0}.market-panel{background:light-dark(white,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px}.heading{display:flex;justify-content:space-between;align-items:center;gap:14px;flex-wrap:wrap}.heading h2{font-size:20px}@media(max-width:620px){.market-page{padding:24px 16px}.market-panel{padding:18px}}</style>
<style scoped>.organize{margin:16px 0}.organize summary{cursor:pointer;color:var(--accent)}.organize div{display:flex;gap:12px;flex-wrap:wrap;margin:12px 0;align-items:center}.organize :is(select,button,input[type=text],input:not([type])){padding:7px;border-radius:8px;border:1px solid var(--border);background:var(--surface);color:inherit}.organize button{background:transparent;border:1px solid currentColor;color:var(--accent);cursor:pointer}.organize button:disabled{opacity:.5;cursor:not-allowed}.organize input{max-width:240px}.organize .compare-link{color:var(--accent);font-weight:600}.organize .confirm{border:1px solid var(--accent);border-radius:10px;padding:12px;display:block}.organize .confirm p{margin:0 0 8px}.error{color:light-dark(#b42318,#ffb4ab)}.hint{color:var(--muted);font-size:14px}</style>
