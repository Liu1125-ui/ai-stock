<script setup lang="ts">
import {request} from '../../api/auth'
import {computed} from 'vue'
import {useAuthStore} from '../../stores/auth'
import PageState from '../../components/PageState.vue'
import {onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {watchlistPage} from '../../router/listContext'
import {useListScroll} from '../../router/listScroll'
import {summaries,type Summary} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
import WatchlistCards from '../../components/market/WatchlistCards.vue'
const route=useRoute(),router=useRouter(),restoreListScroll=useListScroll()
const store=useWatchlistStore(),quotes=ref<Record<string,Summary>>({}),marketError=ref(''),error=ref(''),busyId=ref('');let sequence=0
const account=useAuthStore()
type Tag={pin?:boolean;group?:string}
const tags=ref<Record<string,Tag>>({}),batch=ref<string[]>([]),filter=ref(''),group=ref(''),order=ref(''),notice=ref('')
const key=computed(()=>account.profile?.userId?'stock:tags:'+account.profile.userId:'')
type SavedTag=Tag&{id:string}
const labelPath='/users/me/watchlist-labels'
const syncing=ref(false),legacy=ref<Record<string,Tag>>({})
const importable=computed(()=>store.items.filter(x=>legacy.value[x.instrumentId]&&!tags.value[x.instrumentId]))
let turnTag=0
async function syncLabels(input?:SavedTag[]){
 if(!key.value||syncing.value)return
 const turn=++turnTag
 syncing.value=true
 try{
  const data=await request<SavedTag[]>(labelPath,input?'POST':'GET',input)
  if(turn!==turnTag)return
  tags.value=Object.fromEntries(data.map(t=>[t.id,{pin:t.pin,group:t.group}]))
  if(input){batch.value=[];filter.value='';notice.value='已保存至本人账号'}
  else notice.value=''
 }catch{if(turn===turnTag)notice.value='分组同步未确认，请重新读取分组后核对。'}
 finally{if(turn===turnTag)syncing.value=false}
}
watch(key,k=>{
 turnTag++;syncing.value=false
 tags.value={};legacy.value={};filter.value='';batch.value=[];group.value='';notice.value=''
 try{if(k)legacy.value=JSON.parse(localStorage.getItem(k)||'{}')||{}}catch{notice.value='无法读取本机分组'}
 if(k)void syncLabels()
},{immediate:true})
watch(()=>store.items,()=>{batch.value=[];filter.value=''})
function tag(change:Tag){
 if(batch.value.length)void syncLabels(batch.value.map(id=>({id,...change})))
}
function migrateLabels(){
 void syncLabels(importable.value.map(({instrumentId:id})=>({id,group:legacy.value[id]?.group||'',pin:!!legacy.value[id]?.pin})))
}
const groups=computed(()=>Array.from(new Set(store.items.map(x=>tags.value[x.instrumentId]?.group).filter(Boolean))))
const ordered=computed(()=>store.items.filter(x=>!filter.value||tags.value[x.instrumentId]?.group===filter.value).sort((a,b)=>{
 const x=a.instrumentId,y=b.instrumentId
 const pin=Number(!!tags.value[y]?.pin)-Number(!!tags.value[x]?.pin)
 if(pin||!order.value)return pin
 const field=order.value==='close'?'close':'dailyChangePercent'
 const left=quotes.value[x]?.[field],right=quotes.value[y]?.[field]
 if(left==null||right==null)return Number(left==null)-Number(right==null)
 return (Number(right)-Number(left))*(order.value==='loss'?-1:1)
}))
async function load(page=1){const turn=++sequence;error.value='';marketError.value='';quotes.value={};try{await store.load(page)}catch(e){if(turn===sequence)error.value=(e as Error).message;return}if(turn!==sequence)return;try{const data=store.items.length?await summaries(store.items.map(x=>x.instrumentId)):[];if(turn===sequence)quotes.value=Object.fromEntries(data.map(x=>[x.instrumentId,x]))}catch{if(turn===sequence)marketError.value='行情暂不可用'}}
async function remove(id:string){busyId.value=id;error.value='';try{await store.remove(id);sequence++;delete quotes.value[id]}catch(e){error.value=(e as Error).message}finally{busyId.value=''}}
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
<template><main class="market-page"><p class="eyebrow">我的关注</p><h1>自选股</h1><p class="hint">这份列表仅属于你。行情加载失败时，仍可查看或移除已保存的股票。</p><section class="market-panel"><div class="heading"><h2>已保存 {{store.total}} 只</h2><div class="heading"><router-link :to="{path:'/comparisons',query:{source:'watchlist'}}">选择股票对比</router-link><router-link to="/">搜索更多股票</router-link><el-button :loading="store.loading" @click="load(store.page)">刷新行情状态</el-button></div></div><PageState v-if="error" kind="error" :message="'自选股操作未完成。'+error" action-label="重新读取自选股" @action="load(store.page)"/><details v-if="store.items.length" class="organize">
<summary>整理本页自选 · 分组、置顶与排序</summary>
<div><select v-model="order" aria-label="本页排序"><option value="">默认排序</option><option value="gain">涨幅优先</option><option value="loss">跌幅优先</option><option value="close">收盘价从高到低</option></select>
<select v-model="filter" aria-label="筛选分组"><option value="">全部分组</option><option v-for="g in groups" :key="g">{{g}}</option></select></div>
<div><label v-for="s in store.items" :key="s.instrumentId"><input type="checkbox" v-model="batch" :value="s.instrumentId"/>{{tags[s.instrumentId]?.pin?'★ ':''}}{{quotes[s.instrumentId]?.displayName||s.instrumentId}} {{tags[s.instrumentId]?.group}}</label></div>
<div><input v-model.trim="group" maxlength="16" placeholder="输入组名" aria-label="组名"/>
<button :disabled="!batch.length||!group" @click="tag({group})">加入分组</button><button :disabled="!batch.length" @click="tag({group:''})">移出分组</button>
<button :disabled="!batch.length" @click="tag({pin:true})">置顶</button><button :disabled="!batch.length" @click="tag({pin:false})">取消置顶</button>
<button :disabled="syncing" @click="syncLabels()">重新读取分组</button>
<button v-if="importable.length" :disabled="syncing" @click="migrateLabels">导入本页旧分组（{{importable.length}} 只）</button>
<span role="status">{{syncing?'同步中…':notice}}</span></div></details>
<WatchlistCards :items="ordered" :return-to="route.fullPath" :list-loading="store.loading" :list-loaded="!error" :summaries="quotes" :market-error="marketError" :busy-id="busyId" @remove="remove"/><el-pagination v-if="store.total>20" :current-page="store.page" :page-size="20" :total="store.total" layout="prev,pager,next" @current-change="changePage"/></section></main></template>
<style scoped>.market-page{max-width:1100px;margin:auto;padding:36px 24px 80px}.market-page h1{font-size:32px;margin:0}.market-panel{background:light-dark(white,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin-top:24px}.heading{display:flex;justify-content:space-between;align-items:center}.heading h2{font-size:20px}@media(max-width:620px){.market-page{padding:24px 16px}.market-panel{padding:18px}}</style>

<style scoped>.organize{margin:16px 0}.organize summary{cursor:pointer;color:var(--accent)}.organize div{display:flex;gap:12px;flex-wrap:wrap;margin:12px 0}.organize :is(select,button,input[type=text]){padding:7px}</style>