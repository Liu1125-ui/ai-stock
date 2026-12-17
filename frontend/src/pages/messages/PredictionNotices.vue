<script setup lang="ts">
import {onUnmounted,ref,watch} from 'vue'
import PageState from '../../components/PageState.vue'
import {listNotices,markNoticeRead,type PredictionNotice} from '../../api/messages'
import {useAuthStore} from '../../stores/auth'
import {useInboxStore} from '../../stores/inbox'

const PAGE_SIZE=5
const auth=useAuthStore(),inbox=useInboxStore()
const rows=ref<PredictionNotice[]>([]),page=ref(1),total=ref(0),unreadCount=ref(0)
const unreadOnly=ref(false),loading=ref(false),busy=ref(false),error=ref('')
let epoch=0,sequence=0
const timeFormatter=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
function formatTime(value:string){const timestamp=Date.parse(value);return Number.isFinite(timestamp)?timeFormatter.format(timestamp):'时间暂缺'}
async function load(target=page.value){
 if(!auth.profile)return
 const generation=epoch,turn=++sequence
 loading.value=true;error.value=''
 try{
  const result=await listNotices(target,PAGE_SIZE,unreadOnly.value)
  if(generation!==epoch||turn!==sequence)return
  rows.value=result.items;page.value=result.page;total.value=result.total;unreadCount.value=result.unreadCount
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
watch(()=>auth.profile?.userId,owner=>{
 epoch++;sequence++;rows.value=[];page.value=1;total.value=0;unreadCount.value=0;unreadOnly.value=false
 loading.value=false;busy.value=false;error.value=''
 if(owner)void load(1)
},{immediate:true,flush:'sync'})
onUnmounted(()=>{epoch++;sequence++})
</script>

<template>
 <section class="prediction-notices" aria-labelledby="prediction-notices-title">
  <header class="notice-head">
   <div>
    <h2 id="prediction-notices-title">预测通知</h2>
    <p class="hint">预测完成或核验更新时在这里提醒；进入原预测可查看完整依据与核验明细。</p>
   </div>
   <div class="notice-tools" role="group" aria-label="预测通知筛选">
    <el-button data-testid="notice-all" :aria-pressed="!unreadOnly" :type="!unreadOnly?'primary':'default'" :disabled="busy||loading" @click="filter(false)">全部通知</el-button>
    <el-button data-testid="notice-unread" :aria-pressed="unreadOnly" :type="unreadOnly?'primary':'default'" :disabled="busy||loading" @click="filter(true)">未读通知 <span class="unread-count">{{ unreadCount }}</span></el-button>
    <el-button :disabled="busy||loading" @click="load()">刷新通知</el-button>
   </div>
  </header>

  <PageState v-if="error" kind="error" :message="error"/>
  <PageState v-else-if="loading && !rows.length" kind="loading" message="正在读取预测通知…"/>
  <p v-else-if="!rows.length" class="hint notice-empty">{{ unreadOnly ? '没有未读的预测通知。' : '暂无预测通知。预测完成或核验更新后会显示在这里。' }}</p>

  <div v-if="rows.length" class="notice-list" :aria-busy="loading">
   <article v-for="item in rows" :key="item.id" class="notice-item" :class="{ 'is-unread': !item.readAt }">
    <header class="notice-item-head">
     <div class="notice-title">
      <span class="notice-kind">{{ item.kind==='PREDICTION_COMPLETED' ? '预测完成' : '核验更新' }}</span>
      <h3>{{ item.title }}</h3>
     </div>
     <span class="read-status">{{ item.readAt ? '已读' : '未读' }}</span>
    </header>
    <p class="notice-body">{{ item.body }}</p>
    <footer class="notice-foot">
     <span class="notice-meta">{{ item.instrumentId }} · <time :datetime="item.createdAt">{{ formatTime(item.createdAt) }}</time></span>
     <div class="notice-actions">
      <router-link data-testid="prediction-link" :to="{path:'/predictions',query:{predictionId:item.predictionId}}">查看原预测</router-link>
      <el-button data-testid="notice-read" :disabled="!!item.readAt||busy||loading" @click="markRead(item)">{{ item.readAt ? '已读' : '标为已读' }}</el-button>
     </div>
    </footer>
   </article>
  </div>
  <el-pagination v-if="total>PAGE_SIZE" class="notice-pagination" :current-page="page" :page-size="PAGE_SIZE" :total="total" :pager-count="5" layout="prev,pager,next" :disabled="busy||loading" @current-change="load"/>
 </section>
</template>

<style scoped>
.prediction-notices{margin:20px 0 28px;padding:20px;border:1px solid var(--border);border-radius:14px;background:var(--surface)}
.notice-head{display:flex;justify-content:space-between;align-items:flex-start;flex-wrap:wrap;gap:12px}
.notice-head h2{margin:0 0 6px;font-size:20px}
.notice-head .hint{margin:0;line-height:1.6}
.notice-tools{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.notice-tools .el-button{margin:0}
.unread-count{margin-inline-start:6px;padding:2px 7px;border:1px solid currentColor;border-radius:999px;font-variant-numeric:tabular-nums}
.notice-empty{margin:16px 0 0}
.notice-list{display:grid;gap:12px;margin-top:16px}
.notice-item{padding:14px 16px;border:1px solid var(--border);border-inline-start:4px solid transparent;border-radius:10px;min-width:0}
.notice-item.is-unread{border-inline-start-color:var(--accent)}
.notice-item-head{display:flex;justify-content:space-between;align-items:flex-start;gap:8px 12px}
.notice-title{display:flex;align-items:baseline;flex-wrap:wrap;gap:6px 10px;min-width:0}
.notice-title h3{margin:0;font-size:17px;overflow-wrap:anywhere}
.notice-kind{padding:2px 8px;border-radius:999px;background:var(--canvas);color:var(--muted);font-size:12px;white-space:nowrap}
.read-status{padding:3px 8px;border-radius:999px;background:var(--canvas);color:var(--muted);font-size:13px;white-space:nowrap}
.is-unread .read-status{background:light-dark(#eaf0ff,#22334b);color:var(--accent);font-weight:600}
.notice-body{margin:8px 0 0;line-height:1.7;overflow-wrap:anywhere}
.notice-foot{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px 12px;margin-top:10px;padding-top:8px;border-top:1px solid var(--border);font-size:13px;color:var(--muted)}
.notice-meta{font-variant-numeric:tabular-nums;overflow-wrap:anywhere}
.notice-actions{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
.notice-actions a{display:inline-flex;min-height:44px;align-items:center}
.notice-actions .el-button{margin:0}
.notice-pagination{margin-top:12px}
@media(max-width:600px){.prediction-notices{padding:14px 12px}.notice-item{padding:12px}}
</style>
