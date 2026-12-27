<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import PageState from '../../components/PageState.vue'
import {listNotices,markNoticeRead,type PredictionNotice} from '../../api/messages'
import {fetchStockNames} from '../../components/stockNames'
import {useAuthStore} from '../../stores/auth'
import {useInboxStore} from '../../stores/inbox'

const PAGE_SIZE=5
const auth=useAuthStore(),inbox=useInboxStore()
const rows=ref<PredictionNotice[]>([]),page=ref(1),total=ref(0),unreadCount=ref(0)
const unreadOnly=ref(false),loading=ref(false),busy=ref(false),error=ref('')
const stockNames=ref(new Map<string,string>())
let epoch=0,sequence=0,nameSeq=0
const unreadOnPage=computed(()=>rows.value.filter(row=>!row.readAt))
const timeFormatter=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
function formatTime(value:string){const timestamp=Date.parse(value);return Number.isFinite(timestamp)?timeFormatter.format(timestamp):'时间暂缺'}
function stockLabel(id:string){const name=stockNames.value.get(id);return name?`${name}（${id}）`:id}
function displayBody(item:PredictionNotice){
 const name=stockNames.value.get(item.instrumentId)
 const text=item.body.replace(/。?可前往预测记录查看[^。]*。?$/,'').trim()
 if(name&&text.startsWith(item.instrumentId))return `${name}（${item.instrumentId}）${text.slice(item.instrumentId.length)}`
 return text||item.body
}
async function hydrateNames(items:PredictionNotice[],generation:number){
 const ids=[...new Set(items.map(row=>row.instrumentId))].filter(id=>!stockNames.value.has(id))
 if(!ids.length)return
 const seq=++nameSeq
 const loaded=await fetchStockNames(ids)
 if(generation!==epoch||seq!==nameSeq||!loaded.size)return
 const next=new Map(stockNames.value)
 for(const [id,name] of loaded)next.set(id,name)
 stockNames.value=next
}
async function load(target=page.value){
 if(!auth.profile)return
 const generation=epoch,turn=++sequence
 loading.value=true;error.value=''
 try{
  const result=await listNotices(target,PAGE_SIZE,unreadOnly.value)
  if(generation!==epoch||turn!==sequence)return
  rows.value=result.items;page.value=result.page;total.value=result.total;unreadCount.value=result.unreadCount
  void hydrateNames(result.items,generation)
 }catch(e){if(generation===epoch&&turn===sequence)error.value=(e as Error).message}
 finally{if(generation===epoch&&turn===sequence)loading.value=false}
}
function filter(value:boolean){if(busy.value||loading.value)return;unreadOnly.value=value;void load(1)}
async function markRead(item:PredictionNotice){
 if(busy.value||loading.value||item.readAt||!auth.profile)return
 const generation=epoch
 busy.value=true;error.value=''
 try{
  const updated=await markNoticeRead(item.id)
  if(generation!==epoch)return
  unreadCount.value=Math.max(0,unreadCount.value-1)
  if(unreadOnly.value){
   const nextTotal=Math.max(0,total.value-1)
   await load(Math.max(1,Math.min(page.value,Math.ceil(nextTotal/PAGE_SIZE))))
  }else rows.value=rows.value.map(row=>row.id===updated.id?updated:row)
  void inbox.refresh()
 }catch(e){if(generation===epoch)error.value=(e as Error).message}
 finally{if(generation===epoch)busy.value=false}
}
async function markPageRead(){
 const targets=unreadOnPage.value
 if(busy.value||loading.value||!targets.length||!auth.profile)return
 const generation=epoch
 busy.value=true;error.value=''
 try{
  const settled=await Promise.allSettled(targets.map(item=>markNoticeRead(item.id)))
  if(generation!==epoch)return
  const updatedMap=new Map<string,PredictionNotice>()
  let failed=0
  for(const entry of settled){
   if(entry.status==='fulfilled')updatedMap.set(entry.value.id,entry.value)
   else failed++
  }
  if(updatedMap.size){
   unreadCount.value=Math.max(0,unreadCount.value-updatedMap.size)
   rows.value=rows.value.map(row=>updatedMap.get(row.id)??row)
   void inbox.refresh()
  }
  if(failed>0)error.value=`有 ${failed} 条通知未能标为已读，请稍后重试。`
  else if(unreadOnly.value){
   const nextTotal=Math.max(0,total.value-updatedMap.size)
   await load(Math.max(1,Math.min(page.value,Math.ceil(nextTotal/PAGE_SIZE))))
  }
 }finally{if(generation===epoch)busy.value=false}
}
watch(()=>auth.profile?.userId,owner=>{
 epoch++;sequence++;nameSeq++;rows.value=[];page.value=1;total.value=0;unreadCount.value=0;unreadOnly.value=false
 stockNames.value=new Map();loading.value=false;busy.value=false;error.value=''
 if(owner)void load(1)
},{immediate:true,flush:'sync'})
onUnmounted(()=>{epoch++;sequence++;nameSeq++})
</script>

<template>
 <section id="prediction-notices-section" class="prediction-notices" aria-labelledby="prediction-notices-title">
  <header class="notice-head">
   <div class="head-title">
    <h2 id="prediction-notices-title">预测通知</h2>
    <span v-if="unreadCount" class="head-pill">{{ unreadCount }} 未读</span>
   </div>
   <div class="notice-tools" role="group" aria-label="预测通知筛选">
    <el-button data-testid="notice-all" size="small" :aria-pressed="!unreadOnly" :type="!unreadOnly?'primary':'default'" :disabled="busy||loading" @click="filter(false)">全部通知</el-button>
    <el-button data-testid="notice-unread" size="small" :aria-pressed="unreadOnly" :type="unreadOnly?'primary':'default'" :disabled="busy||loading" @click="filter(true)">未读通知 <span class="unread-count">{{ unreadCount }}</span></el-button>
    <el-button v-if="unreadOnPage.length" data-testid="notice-page-read" size="small" :disabled="busy||loading" @click="markPageRead">本页已读</el-button>
    <el-button size="small" :disabled="busy||loading" @click="load()">刷新</el-button>
   </div>
  </header>

  <PageState v-if="error" kind="error" :message="error"/>
  <PageState v-else-if="loading && !rows.length" kind="loading" message="正在读取预测通知…"/>
  <p v-else-if="!rows.length" class="hint notice-empty">{{ unreadOnly ? '没有未读的预测通知。' : '暂无预测通知。预测完成或核验更新后会显示在这里。' }}</p>

  <div v-if="rows.length" class="notice-list" :aria-busy="loading">
   <article v-for="item in rows" :key="item.id" class="notice-item" :class="{ 'is-unread': !item.readAt }">
    <div class="notice-main">
     <div class="notice-row-top">
      <span v-if="!item.readAt" class="unread-dot" aria-hidden="true"></span>
      <span class="notice-kind" :data-kind="item.kind">{{ item.kind==='PREDICTION_COMPLETED' ? '预测完成' : '核验更新' }}</span>
      <h3>{{ item.title }}</h3>
      <span class="notice-stock">{{ stockLabel(item.instrumentId) }}</span>
      <span class="read-status">{{ item.readAt ? '已读' : '未读' }}</span>
      <time class="notice-time" :datetime="item.createdAt">{{ formatTime(item.createdAt) }}</time>
     </div>
     <div class="notice-row-bottom">
      <p class="notice-body">{{ displayBody(item) }}</p>
      <div class="notice-actions">
       <router-link data-testid="prediction-link" :to="{path:'/predictions',query:{predictionId:item.predictionId}}">查看原预测 →</router-link>
       <el-button v-if="!item.readAt" data-testid="notice-read" size="small" :disabled="busy||loading" @click="markRead(item)">标为已读</el-button>
      </div>
     </div>
    </div>
   </article>
  </div>
  <el-pagination v-if="total>PAGE_SIZE" class="notice-pagination" :current-page="page" :page-size="PAGE_SIZE" :total="total" :pager-count="5" layout="prev,pager,next" :disabled="busy||loading" @current-change="load"/>
 </section>
</template>

<style scoped>
.prediction-notices{margin:18px 0 24px;padding:18px 20px;border:1px solid var(--border);border-radius:14px;background:var(--surface)}
.notice-head{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:10px 14px;margin-bottom:14px}
.head-title{display:flex;align-items:center;gap:8px}
.notice-head h2{margin:0;font-size:19px}
.head-pill{padding:2px 8px;border-radius:999px;font-size:12px;font-weight:600;background:light-dark(#eaf0ff,#22334b);color:var(--accent);font-variant-numeric:tabular-nums}
.notice-tools{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.notice-tools .el-button{margin:0}
.unread-count{margin-inline-start:4px;font-variant-numeric:tabular-nums;font-weight:600}
.notice-empty{margin:12px 0 0;font-size:14px}
.notice-list{border:1px solid var(--border);border-radius:10px;overflow:hidden}
.notice-item{padding:12px 14px;border-bottom:1px solid var(--border);background:var(--surface);min-width:0;transition:background .12s}
.notice-item:last-child{border-bottom:0}
.notice-item.is-unread{background:light-dark(#f6f9ff,#1a2639)}
.notice-item:hover{background:light-dark(#f1f5fc,#203047)}
.notice-main{display:grid;gap:6px}
.notice-row-top{display:flex;align-items:center;flex-wrap:wrap;gap:6px 8px;min-width:0}
.unread-dot{width:7px;height:7px;border-radius:50%;background:var(--accent);flex:none}
.notice-kind{padding:1px 7px;border-radius:5px;background:var(--canvas);color:var(--muted);font-size:12px;font-weight:500;white-space:nowrap}
.notice-kind[data-kind="PREDICTION_COMPLETED"]{background:light-dark(#e8f4ee,#1b3529);color:light-dark(#176546,#7cd9aa)}
.notice-row-top h3{margin:0;font-size:15px;font-weight:600;color:var(--ink)}
.notice-stock{font-size:13px;color:var(--muted);font-weight:500}
.read-status{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
.notice-time{margin-inline-start:auto;font-size:12.5px;color:var(--muted);font-variant-numeric:tabular-nums;white-space:nowrap}
.notice-row-bottom{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:6px 14px}
.notice-body{margin:0;font-size:13.5px;color:var(--muted);line-height:1.5;overflow-wrap:anywhere;flex:1;min-width:200px}
.notice-actions{display:flex;align-items:center;gap:12px;flex:none}
.notice-actions a{font-size:13px;font-weight:500;color:var(--accent);white-space:nowrap}
.notice-actions .el-button{margin:0}
.notice-pagination{margin-top:12px}
@media(max-width:600px){.prediction-notices{padding:14px 12px}.notice-time{margin-inline-start:0;width:100%}.notice-actions{width:100%;justify-content:space-between}}
</style>
