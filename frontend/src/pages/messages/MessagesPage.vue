<script setup lang="ts">
import ClosingDigest from './ClosingDigest.vue'
import AnnouncementNoticeBar from './AnnouncementNoticeBar.vue'
import PredictionNotices from './PredictionNotices.vue'
import StrategyNotices from './StrategyNotices.vue'
import RecentPredictions from '../../components/market/RecentPredictions.vue'
import ServerSignals from '../../components/ServerSignals.vue'
import PageState from '../../components/PageState.vue'
import {ref,watch,onUnmounted} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {useInboxStore} from '../../stores/inbox'
import {listMessages,markRead,markBatchRead,type Message} from '../../api/messages'
import {fetchStockNames} from '../../components/stockNames'
import MessageEvidence from './MessageEvidence.vue'
const auth=useAuthStore(),inbox=useInboxStore()
const rows=ref<Message[]>([]),page=ref(1),total=ref(0),unread=ref(0),unreadOnly=ref(false),loading=ref(false),busy=ref(false),error=ref(''),selected=ref<string[]>([])
const stockNames=ref(new Map<string,string>())
let epoch=0,sequence=0,nameSeq=0
async function hydrateNames(items:Message[],generation:number){
 const ids=[...new Set(items.map(row=>row.instrumentId))].filter(id=>!stockNames.value.has(id))
 if(!ids.length)return
 const seq=++nameSeq
 const loaded=await fetchStockNames(ids)
 if(generation!==epoch||seq!==nameSeq||!loaded.size)return
 const next=new Map(stockNames.value)
 for(const [id,name] of loaded)next.set(id,name)
 stockNames.value=next
}
async function load(target=page.value){if(!auth.profile)return;const generation=epoch,turn=++sequence;loading.value=true;error.value='';try{const result=await listMessages(target,20,unreadOnly.value);if(generation!==epoch||turn!==sequence)return;rows.value=result.items;page.value=result.page;total.value=result.total;unread.value=result.unreadCount;selected.value=[];void hydrateNames(result.items,generation);void inbox.refresh()}catch(e){if(generation===epoch&&turn===sequence)error.value=(e as Error).message}finally{if(generation===epoch&&turn===sequence)loading.value=false}}
function filter(value:boolean){if(busy.value)return;unreadOnly.value=value;selected.value=[];void load(1)}
function select(id:string,event:Event){const checked=(event.target as HTMLInputElement).checked;if(checked&&!selected.value.includes(id)&&selected.value.length<50)selected.value.push(id);else if(!checked)selected.value=selected.value.filter(x=>x!==id);else (event.target as HTMLInputElement).checked=false}
async function read(ids:string[],batch=false){if(busy.value||loading.value||!auth.profile||!ids.length)return;const generation=epoch;busy.value=true;error.value='';sequence++;try{const changed=batch?(await markBatchRead(ids)).items:[await markRead(ids[0]!)];if(generation!==epoch)return;const updates=new Map(changed.map(x=>[x.id,x]));let newly=0;rows.value=rows.value.map(x=>{const update=updates.get(x.id);if(update&&!x.readAt&&update.readAt)newly++;return update||x});unread.value=Math.max(0,unread.value-newly);selected.value=[];if(unreadOnly.value){rows.value=rows.value.filter(x=>!x.readAt);total.value=Math.max(0,total.value-newly);await load(total.value>0?Math.min(page.value,Math.ceil(total.value/20)):1)}void inbox.refresh()}catch(e){if(generation===epoch)error.value=(e as Error).message}finally{if(generation===epoch)busy.value=false}}
watch(()=>auth.profile?.userId,owner=>{epoch++;sequence++;nameSeq++;rows.value=[];selected.value=[];page.value=1;total.value=0;unread.value=0;unreadOnly.value=false;stockNames.value=new Map();loading.value=false;busy.value=false;error.value='';if(owner)void load(1)},{immediate:true,flush:'sync'})
onUnmounted(()=>{epoch++;sequence++;nameSeq++})
const messageTimeFormatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})
function formatMessageTime(value: string) {
  const timestamp = Date.parse(value)
  return Number.isFinite(timestamp) ? messageTimeFormatter.format(timestamp) : '时间暂缺'
}
</script>
<template>
  <main class="account-wrap">
    <section class="account-card wide inbox-shell" aria-labelledby="inbox-title">
      <header class="inbox-header">
        <div>
          <h1 id="inbox-title">消息中心</h1>
          <p class="hint">预测完成、核验更新与价格预警统一在这里查看。</p>
        </div>
        <nav class="inbox-jump" aria-label="消息分区">
          <router-link to="/announcements">系统公告</router-link>
          <a href="#prediction-notices-section">预测通知</a>
          <a href="#strategy-notices-section">策略通知</a>
          <a href="#alert-messages-section">预警消息<span v-if="unread" class="jump-badge">{{ unread }}</span></a>
        </nav>
      </header>
      <AnnouncementNoticeBar v-if="auth.profile" :key="'ann-' + auth.profile.userId"/>
      <PredictionNotices v-if="auth.profile" :key="auth.profile.userId"/>
      <StrategyNotices v-if="auth.profile" :key="'strat-' + auth.profile.userId"/>
      <ClosingDigest v-if="auth.profile" :key="auth.profile.userId"/>
      <ServerSignals v-if="auth.profile" :key="auth.profile.userId" inbox/><RecentPredictions inbox-mode/>

      <h2 id="alert-messages-section" class="section-title">预警消息</h2>
      <PageState v-if="error" kind="error" :message="error" />
      <div class="message-tools">
        <div class="message-filters" role="group" aria-label="消息筛选">
          <el-button size="small" :aria-pressed="!unreadOnly" :type="!unreadOnly ? 'primary' : 'default'" :disabled="busy" @click="filter(false)">
            全部预警
          </el-button>
          <el-button data-testid="unread-filter" size="small" :aria-pressed="unreadOnly" :type="unreadOnly ? 'primary' : 'default'" :disabled="busy" @click="filter(true)">
            未读预警 <span class="unread-count">{{ unread }}</span>
          </el-button>
          <el-button data-testid="refresh" size="small" :disabled="busy || loading" @click="load()">刷新预警</el-button>
        </div>
        <el-button data-testid="batch-read" size="small" :disabled="!selected.length || busy || loading" :loading="busy" @click="read([...selected], true)">
          选中标为已读（{{ selected.length }} / 50）
        </el-button>
      </div>

      <PageState v-if="loading" kind="loading" message="正在读取消息…" />
      <section v-else-if="!error && !rows.length" class="empty-inbox">
        <h2>{{ unreadOnly ? '没有未读预警' : '暂无预警消息' }}</h2>
        <p>{{ unreadOnly ? '切换到全部预警，可查看已有提醒。' : '预警满足触发条件后，提醒会出现在这里。' }}</p>
        <button v-if="unreadOnly" type="button" class="empty-action" @click="filter(false)">查看全部预警</button>
        <router-link v-else data-testid="empty-alerts" class="empty-action" to="/alerts">查看预警规则</router-link>
      </section>

      <div v-if="rows.length" :aria-busy="loading" class="message-list">
        <article v-for="item in rows" :key="item.id" class="message-item" :class="{ 'is-unread': !item.readAt }">
          <header class="message-header">
            <input
              type="checkbox"
              class="message-checkbox"
              :aria-label="'选择消息 ' + item.instrumentId + ' ' + item.tradeDate + ' ' + formatMessageTime(item.createdAt)"
              :checked="selected.includes(item.id)"
              :disabled="busy || loading || (!selected.includes(item.id) && selected.length >= 50)"
              @change="select(item.id, $event)"
            />
            <div class="message-identity">
              <span v-if="!item.readAt" class="unread-dot" aria-hidden="true"></span>
              <h2>{{ item.instrumentId }}</h2>
              <span v-if="stockNames.has(item.instrumentId)" class="stock-name-pill">{{ stockNames.get(item.instrumentId) }}</span>
              <span class="read-status">{{ item.readAt ? '已读' : '未读' }}</span>
            </div>
            <p class="message-date">消息时间 <time class="message-time" :datetime="item.createdAt">{{ formatMessageTime(item.createdAt) }}</time></p>
          </header>

          <MessageEvidence :message="item" />

          <footer class="message-actions">
            <router-link data-testid="history-link" :to="{ path: '/alerts', query: { ruleId: item.ruleId } }">查看规则触发历史</router-link>
            <router-link :to="'/market/' + item.instrumentId">查看股票</router-link>
            <el-button data-testid="single-read" :disabled="!!item.readAt || busy || loading" @click="read([item.id])">
              {{ item.readAt ? '已读' : '标为已读' }}
            </el-button>
          </footer>
        </article>
      </div>

      <el-pagination v-if="total > 20" :current-page="page" :page-size="20" :total="total" :pager-count="5" layout="prev,pager,next" :disabled="busy || loading" @current-change="load" />
    </section>
  </main>
</template>

<style scoped>
.inbox-shell { max-width: 980px }
.inbox-header, .message-tools, .message-filters, .message-identity, .message-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.inbox-header, .message-tools { justify-content: space-between }
.inbox-header .hint { margin: 0; line-height: 1.6 }
.inbox-jump { display: flex; align-items: center; gap: 8px; flex-wrap: wrap }
.inbox-jump a { display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px; border: 1px solid var(--border); border-radius: 999px; font-size: 13px; color: var(--ink); background: var(--surface) }
.inbox-jump a:hover { border-color: var(--accent); color: var(--accent) }
.jump-badge { padding: 0 6px; border-radius: 999px; background: light-dark(#eaf0ff,#22334b); color: var(--accent); font-size: 12px; font-weight: 600; font-variant-numeric: tabular-nums }
.section-title { margin: 26px 0 0; font-size: 20px; scroll-margin-top: 84px }
.message-tools {
  margin: 14px 0 16px;
  padding-block: 10px;
  border-block: 1px solid var(--border);
}
.message-tools .el-button { margin: 0 }
.unread-count { margin-inline-start: 4px; font-variant-numeric: tabular-nums; font-weight: 600 }
.message-list { display: grid; gap: 12px }
.message-item {
  padding: 14px 16px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--surface);
  min-width: 0;
}
.message-item.is-unread { background: light-dark(#f6f9ff,#1a2639) }
.unread-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--accent); flex: none }
.stock-name-pill { padding: 1px 8px; border-radius: 6px; font-size: 13px; font-weight: 500; background: var(--canvas); color: var(--ink) }
.message-header {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 12px;
  min-height: 44px;
  margin-bottom: 12px;
}
.message-checkbox { width: 22px; height: 22px; margin: 0; accent-color: var(--accent) }
.message-identity { gap: 8px }
.message-identity h2 { margin: 0; overflow-wrap: anywhere }
.read-status {
  padding: 3px 8px;
  border-radius: 999px;
  background: var(--canvas);
  color: var(--muted);
  font-size: 13px;
  white-space: nowrap;
}
.is-unread .read-status { background:light-dark(#eaf0ff,#22334b); color: var(--accent); font-weight: 600 }
.message-date { margin: 0; color: var(--muted); font-size: 13px }
.message-time { font-variant-numeric: tabular-nums }
.message-actions { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--border) }
.message-actions a, .empty-action { display: inline-flex; align-items: center; min-height: 44px }
.message-actions .el-button { margin-inline-start: auto }
.empty-inbox { padding: 32px 16px; border-radius: 10px; background: var(--canvas); text-align: center }
.empty-inbox h2 { margin-bottom: 8px }
.empty-inbox p { margin: 0 0 8px; color: var(--muted); line-height: 1.6 }
.empty-action {
  padding-inline: 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface);
  color: var(--accent);
  font: inherit;
  cursor: pointer;
}
.message-checkbox:focus-visible, .empty-action:focus-visible, .message-actions a:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 3px;
}
@media (max-width: 600px) {
  .message-header { grid-template-columns: auto minmax(0, 1fr) }
  .message-date { grid-column: 2 }
  .message-item { padding: 14px 12px }
  .message-actions .el-button { margin-inline-start: 0 }
}
</style>
